/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.updater

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.io.File
import java.io.IOException
import java.net.URI
import java.util.concurrent.TimeUnit

interface UpdaterHttpTransport {
    suspend fun getJson(url: String, bearerToken: String): HttpJsonResponse
    suspend fun downloadAssetToFile(
        assetApiUrl: String,
        bearerToken: String,
        destFile: File,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit
    ): Boolean
}

data class HttpJsonResponse(
    val statusCode: Int,
    val body: String,
    val rateLimitRemaining: Int? = null
)

/**
 * TLS-only OkHttp transport for GitHub Private Repository Release API.
 * Strips Authorization header on cross-host 302 redirects (e.g. api.github.com -> objects.githubusercontent.com)
 * to prevent token leakage and comply with S3 pre-signed URLs.
 */
class OkHttpGitHubUpdaterTransport(
    timeoutSeconds: Long = 20L
) : UpdaterHttpTransport {
    private val client = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(timeoutSeconds, TimeUnit.SECONDS)
        .readTimeout(timeoutSeconds, TimeUnit.SECONDS)
        .build()

    override suspend fun getJson(url: String, bearerToken: String): HttpJsonResponse = withContext(Dispatchers.IO) {
        requireHttps(url)
        val req = Request.Builder()
            .url(url)
            .header("Accept", "application/vnd.github+json")
            .header("Authorization", "Bearer $bearerToken")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .header("User-Agent", "YuaNav-Updater/0.1")
            .build()
        client.newCall(req).execute().use { resp ->
            val remaining = resp.header("X-RateLimit-Remaining")?.toIntOrNull()
            HttpJsonResponse(resp.code, resp.body?.string().orEmpty(), remaining)
        }
    }

    override suspend fun downloadAssetToFile(
        assetApiUrl: String,
        bearerToken: String,
        destFile: File,
        onProgress: (Long, Long) -> Unit
    ): Boolean = withContext(Dispatchers.IO) {
        requireHttps(assetApiUrl)
        var currentUrl = assetApiUrl
        var includeAuth = true
        var hops = 0

        while (hops <= 5) {
            val builder = Request.Builder()
                .url(currentUrl)
                .header("Accept", "application/octet-stream")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .header("User-Agent", "YuaNav-Updater/0.1")
            if (includeAuth) {
                builder.header("Authorization", "Bearer $bearerToken")
            }

            client.newCall(builder.build()).execute().use { resp ->
                if (resp.code in 300..399) {
                    val loc = resp.header("Location") ?: return@withContext false
                    val nextUri = URI(currentUrl).resolve(loc)
                    requireHttps(nextUri.toString())
                    // Strip Bearer token when leaving api.github.com!
                    includeAuth = nextUri.host.equals("api.github.com", ignoreCase = true)
                    currentUrl = nextUri.toString()
                    hops++
                } else if (resp.isSuccessful) {
                    val body = resp.body ?: return@withContext false
                    val total = body.contentLength()
                    destFile.parentFile?.mkdirs()
                    body.byteStream().use { input ->
                        destFile.outputStream().buffered().use { output ->
                            val buf = ByteArray(16_384)
                            var downloaded = 0L
                            while (true) {
                                if (!isActive) throw CancellationException("Download cancelled")
                                val n = input.read(buf)
                                if (n <= 0) break
                                output.write(buf, 0, n)
                                downloaded += n
                                onProgress(downloaded, total)
                            }
                        }
                    }
                    return@withContext true
                } else {
                    return@withContext false
                }
            }
        }
        false
    }

    private fun requireHttps(url: String) {
        val scheme = URI(url).scheme?.lowercase()
        if (scheme != "https") throw IOException("Insecure non-HTTPS URL blocked: $url")
    }
}

/**
 * Shared Private GitHub Release updater for both `mobile` and `headunit`.
 * Never auto-installs; never makes the repo public; never stores plaintext PAT.
 */
class GitHubPrivateUpdater(
    private val owner: String = DEFAULT_OWNER,
    private val repo: String = DEFAULT_REPO,
    private val transport: UpdaterHttpTransport = OkHttpGitHubUpdaterTransport()
) {
    companion object {
        const val DEFAULT_OWNER = "hmy0901"
        const val DEFAULT_REPO = "YuaNav"
        const val MANUAL_RELEASES_URL = "https://github.com/hmy0901/YuaNav/releases"

        fun parseReleasesJson(json: String): List<GitHubReleaseMetadata> {
            val arr = JSONArray(json)
            val list = ArrayList<GitHubReleaseMetadata>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val assetsArr = obj.optJSONArray("assets") ?: JSONArray()
                val assets = ArrayList<GitHubReleaseAsset>(assetsArr.length())
                for (j in 0 until assetsArr.length()) {
                    val a = assetsArr.getJSONObject(j)
                    assets.add(
                        GitHubReleaseAsset(
                            id = a.getLong("id"),
                            name = a.getString("name"),
                            apiUrl = a.getString("url"),
                            sizeBytes = a.optLong("size", 0L)
                        )
                    )
                }
                list.add(
                    GitHubReleaseMetadata(
                        tagName = obj.getString("tag_name"),
                        name = obj.optString("name", obj.getString("tag_name")),
                        body = obj.optString("body", ""),
                        isDraft = obj.optBoolean("draft", false),
                        isPrerelease = obj.optBoolean("prerelease", false),
                        htmlUrl = obj.optString("html_url", MANUAL_RELEASES_URL),
                        assets = assets
                    )
                )
            }
            return list
        }

        fun selectBestUpdate(
            releases: List<GitHubReleaseMetadata>,
            currentVersionRaw: String,
            channel: UpdateChannel,
            target: AppVariantTarget,
            preferDebugTransition: Boolean = false
        ): AvailableUpdate? {
            val currentVer = SemVer.parseOrNull(currentVersionRaw) ?: return null

            val candidates = releases
                .filter { !it.isDraft }
                .mapNotNull { rel ->
                    val ver = SemVer.parseOrNull(rel.tagName) ?: return@mapNotNull null
                    val isPreview = rel.isPrerelease || ver.isPrerelease
                    if (channel == UpdateChannel.STABLE && isPreview) return@mapNotNull null
                    if (ver <= currentVer) return@mapNotNull null

                    val apkAssets = rel.assets.filter {
                        it.name.startsWith(target.assetPrefix) && it.name.endsWith(".apk")
                    }
                    val chosenApk = if (preferDebugTransition) {
                        apkAssets.firstOrNull { it.name.contains("debug") } ?: apkAssets.firstOrNull()
                    } else {
                        apkAssets.firstOrNull { it.name.contains("release") } ?: apkAssets.firstOrNull()
                    } ?: return@mapNotNull null

                    val checksumAsset = rel.assets.firstOrNull { it.name.equals("SHA256SUMS.txt", ignoreCase = true) }
                    AvailableUpdate(
                        version = ver,
                        tagName = rel.tagName,
                        title = rel.name,
                        releaseNotes = rel.body,
                        isPreview = isPreview,
                        htmlUrl = rel.htmlUrl,
                        apkAsset = chosenApk,
                        checksumAsset = checksumAsset
                    )
                }
            return candidates.maxByOrNull { it.version }
        }

        /**
         * Launches Android's official user-confirmed package installer UI via FileProvider.
         * Never bypasses unknown-sources prompt, never uses Root or ADB.
         */
        fun buildOfficialInstallIntent(context: Context, authority: String, verifiedApkFile: File): Intent {
            val contentUri: Uri = FileProvider.getUriForFile(context, authority, verifiedApkFile)
            return Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(contentUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
    }

    suspend fun checkForUpdates(
        bearerToken: String?,
        currentVersionName: String,
        channel: UpdateChannel,
        target: AppVariantTarget,
        preferDebugTransition: Boolean = false
    ): UpdateCheckResult {
        val token = bearerToken?.trim()
        if (token.isNullOrEmpty()) {
            return UpdateCheckResult.AuthRequired(
                manualReleaseUrl = MANUAL_RELEASES_URL,
                reason = "倉庫為 Private，請設定唯讀 GitHub PAT（以 Android Keystore 加密保存），或手動前往 GitHub Private Releases 下載。"
            )
        }

        val url = "https://api.github.com/repos/$owner/$repo/releases?per_page=20"
        val resp = try {
            transport.getJson(url, token)
        } catch (e: Exception) {
            return UpdateCheckResult.Error("無法連線至 GitHub API：${e.message}")
        }

        return when {
            resp.statusCode == 401 || resp.statusCode == 404 -> UpdateCheckResult.AuthRequired(
                manualReleaseUrl = MANUAL_RELEASES_URL,
                reason = "GitHub Token 無效、過期或無 Private 倉庫讀取權限 (HTTP ${resp.statusCode})"
            )
            resp.statusCode == 403 && resp.rateLimitRemaining == 0 || resp.statusCode == 429 -> UpdateCheckResult.RateLimited(
                reason = "已達 GitHub API 速率限制，請稍後再試"
            )
            resp.statusCode !in 200..299 -> UpdateCheckResult.Error("GitHub API 錯誤 (HTTP ${resp.statusCode})")
            else -> {
                val releases = try {
                    parseReleasesJson(resp.body)
                } catch (e: Exception) {
                    return UpdateCheckResult.Error("解析 Release JSON 失敗：${e.message}")
                }
                val best = selectBestUpdate(releases, currentVersionName, channel, target, preferDebugTransition)
                if (best != null) UpdateCheckResult.UpdateAvailable(best)
                else UpdateCheckResult.UpToDate(currentVersionName)
            }
        }
    }

    suspend fun downloadAndVerifyUpdate(
        context: Context,
        bearerToken: String,
        update: AvailableUpdate,
        target: AppVariantTarget,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit
    ): UpdateDownloadResult {
        val updatesDir = File(context.cacheDir, "yuanav_updates").apply { mkdirs() }
        val apkFile = File(updatesDir, update.apkAsset.name)
        val sumsFile = File(updatesDir, "SHA256SUMS_${update.tagName}.txt")

        try {
            // 1. Download SHA256SUMS.txt first (mandatory integrity anchor)
            val checksumAsset = update.checksumAsset
                ?: return UpdateDownloadResult.Failed("此 Release 缺少 SHA256SUMS.txt，拒絕不經校驗的安裝")
            val sumsOk = transport.downloadAssetToFile(checksumAsset.apiUrl, bearerToken, sumsFile) { _, _ -> }
            if (!sumsOk || !sumsFile.exists()) {
                return UpdateDownloadResult.Failed("下載 SHA256SUMS.txt 失敗")
            }
            val expectedHash = ApkIntegrityVerifier.parseSha256Sums(sumsFile.readText())[update.apkAsset.name]
                ?: return UpdateDownloadResult.Failed("SHA256SUMS.txt 中找不到 ${update.apkAsset.name} 的校驗值")

            // 2. Download APK binary with cancellation & progress
            val apkOk = transport.downloadAssetToFile(update.apkAsset.apiUrl, bearerToken, apkFile, onProgress)
            if (!apkOk) {
                apkFile.delete()
                return UpdateDownloadResult.Failed("APK 下載失敗或連線中斷")
            }

            // 3. Verify SHA-256 + applicationId + monotonic versionCode + signing certificate compatibility
            return when (
                val v = ApkIntegrityVerifier.verifyDownloadedApk(
                    context = context,
                    apkFile = apkFile,
                    expectedPackageName = target.expectedPackageId,
                    expectedSha256 = expectedHash
                )
            ) {
                is ApkVerificationResult.Valid -> UpdateDownloadResult.ReadyToInstall(apkFile.absolutePath, v)
                is ApkVerificationResult.Rejected -> {
                    apkFile.delete()
                    UpdateDownloadResult.Failed(v.reason, isSigningMismatch = v.isSigningMismatch)
                }
            }
        } catch (_: CancellationException) {
            apkFile.delete()
            return UpdateDownloadResult.Cancelled()
        } catch (e: Exception) {
            apkFile.delete()
            return UpdateDownloadResult.Failed("下載或驗證失敗：${e.message}")
        }
    }
}
