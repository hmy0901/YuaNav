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
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.io.File
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.URI
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

interface UpdaterHttpTransport {
    suspend fun getJson(url: String, bearerToken: String? = null): HttpJsonResponse
    suspend fun downloadAssetToFile(
        downloadUrl: String,
        bearerToken: String? = null,
        destFile: File,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit
    ): Boolean
}

data class HttpJsonResponse(
    val statusCode: Int,
    val body: String,
    val rateLimitRemaining: Int? = null,
    val rateLimitResetEpochSec: Long? = null
)

/**
 * TLS-only OkHttp transport for GitHub Release API (supports anonymous public Releases by default
 * and optional Bearer auth ONLY on `api.github.com`).
 *
 * Security invariants:
 * - Enforces HTTPS-only and strict GitHub host allowlist across all redirect hops.
 * - NEVER sends `Authorization` to any host other than `api.github.com`.
 * - NEVER logs any token value.
 *
 * The `User-Agent` version is parameterizable ([userAgentVersion], default
 * [DEFAULT_USER_AGENT_VERSION]) so it stays in sync with the app release line; this does NOT
 * weaken any security invariant above.
 */
class OkHttpGitHubUpdaterTransport(
    timeoutSeconds: Long = 20L,
    private val userAgentVersion: String = DEFAULT_USER_AGENT_VERSION
) : UpdaterHttpTransport {
    companion object {
        /** Default `YuaNav-Updater/<version>` identifier; kept aligned with the app release line. */
        const val DEFAULT_USER_AGENT_VERSION = "0.1.0-alpha.8"

        private val ALLOWED_HOSTS = setOf(
            "api.github.com",
            "github.com",
            "objects.githubusercontent.com",
            "release-assets.githubusercontent.com",
            "github-releases.githubusercontent.com"
        )

        fun isAllowedDownloadHost(host: String?): Boolean {
            if (host.isNullOrBlank()) return false
            val h = host.lowercase()
            return h in ALLOWED_HOSTS || h.endsWith(".githubusercontent.com")
        }

        fun shouldAttachAuthHeader(url: String, bearerToken: String?): Boolean {
            if (bearerToken.isNullOrBlank()) return false
            val uri = try {
                URI(url)
            } catch (_: Exception) {
                return false
            }
            return uri.scheme.equals("https", ignoreCase = true) &&
                uri.host.equals("api.github.com", ignoreCase = true)
        }
    }

    private val client = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(timeoutSeconds, TimeUnit.SECONDS)
        .readTimeout(timeoutSeconds, TimeUnit.SECONDS)
        .build()

    /**
     * Builds the `User-Agent` header from the (parameterizable) version. Internal so unit tests can
     * verify the default and custom versions without any network access.
     */
    internal fun buildUserAgentHeader(): String = "YuaNav-Updater/$userAgentVersion"

    override suspend fun getJson(url: String, bearerToken: String?): HttpJsonResponse = withContext(Dispatchers.IO) {
        requireTrustedHttps(url)
        val builder = Request.Builder()
            .url(url)
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .header("User-Agent", buildUserAgentHeader())
        if (shouldAttachAuthHeader(url, bearerToken)) {
            builder.header("Authorization", "Bearer ${bearerToken!!.trim()}")
        }
        client.newCall(builder.build()).execute().use { resp ->
            val remaining = resp.header("X-RateLimit-Remaining")?.toIntOrNull()
            val reset = resp.header("X-RateLimit-Reset")?.toLongOrNull()
            HttpJsonResponse(resp.code, resp.body?.string().orEmpty(), remaining, reset)
        }
    }

    override suspend fun downloadAssetToFile(
        downloadUrl: String,
        bearerToken: String?,
        destFile: File,
        onProgress: (Long, Long) -> Unit
    ): Boolean = withContext(Dispatchers.IO) {
        requireTrustedHttps(downloadUrl)
        var currentUrl = downloadUrl
        var hops = 0

        while (hops <= 5) {
            requireTrustedHttps(currentUrl)
            val attachAuth = shouldAttachAuthHeader(currentUrl, bearerToken)
            val builder = Request.Builder()
                .url(currentUrl)
                .header("Accept", "application/octet-stream")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .header("User-Agent", buildUserAgentHeader())
            if (attachAuth) {
                builder.header("Authorization", "Bearer ${bearerToken!!.trim()}")
            }

            client.newCall(builder.build()).execute().use { resp ->
                if (resp.code in 300..399) {
                    val loc = resp.header("Location") ?: return@withContext false
                    val nextUri = URI(currentUrl).resolve(loc)
                    requireTrustedHttps(nextUri.toString())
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

    private fun requireTrustedHttps(url: String) {
        val uri = URI(url)
        val scheme = uri.scheme?.lowercase()
        if (scheme != "https") throw IOException("Insecure non-HTTPS URL blocked")
        if (!isAllowedDownloadHost(uri.host)) throw IOException("Untrusted redirect host blocked: ${uri.host}")
    }
}

/**
 * Shared GitHub Release updater for `mobile` and `headunit` (v0.1.0-alpha.8).
 *
 * - Supports anonymous public GitHub Releases without requiring any PAT (`allowAnonymousPublic = true`).
 * - Queries `/repos/{owner}/{repo}/releases?per_page=20` (NEVER `/releases/latest`, which omits prereleases).
 * - Explicitly separates `ALPHA` (alpha/beta/rc/stable), `BETA` (beta/rc/stable), and `STABLE` (stable only).
 * - Verifies `SHA256SUMS.txt`, APK `packageName`, monotonic `versionCode`, `minSdk`, and signing cert match.
 * - Never auto-installs silently; always uses Android's official user-confirmed installer via FileProvider.
 *
 * [userAgentVersion] is forwarded to the default [OkHttpGitHubUpdaterTransport] so the outgoing
 * `User-Agent` stays aligned with the release line; an explicitly injected [transport] is used as-is.
 */
class GitHubPrivateUpdater(
    private val owner: String = DEFAULT_OWNER,
    private val repo: String = DEFAULT_REPO,
    userAgentVersion: String = OkHttpGitHubUpdaterTransport.DEFAULT_USER_AGENT_VERSION,
    internal val transport: UpdaterHttpTransport = OkHttpGitHubUpdaterTransport(userAgentVersion = userAgentVersion),
    private val allowAnonymousPublic: Boolean = true,
    private val retryDelayMs: Long = 600L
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
                            sizeBytes = a.optLong("size", 0L),
                            browserDownloadUrl = a.optString("browser_download_url", "").ifBlank { null }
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

        fun matchesChannel(version: SemVer, isGitHubPrerelease: Boolean, channel: UpdateChannel): Boolean {
            val isPreview = isGitHubPrerelease || version.isPrerelease
            val preTag = version.prerelease.firstOrNull()?.lowercase().orEmpty()
            return when (channel) {
                UpdateChannel.STABLE -> !isPreview
                UpdateChannel.BETA -> !isPreview || (preTag != "alpha" && !preTag.startsWith("alpha"))
                UpdateChannel.ALPHA -> true
            }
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
                    if (!matchesChannel(ver, rel.isPrerelease, channel)) return@mapNotNull null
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
        bearerToken: String? = null,
        currentVersionName: String,
        channel: UpdateChannel,
        target: AppVariantTarget,
        preferDebugTransition: Boolean = false
    ): UpdateCheckResult {
        val token = bearerToken?.trim()?.ifBlank { null }
        if (token == null && !allowAnonymousPublic) {
            return UpdateCheckResult.AuthRequired(
                manualReleaseUrl = MANUAL_RELEASES_URL,
                reason = "倉庫為 Private，請設定唯讀 GitHub PAT（以 Android Keystore 加密保存），或手動前往 GitHub Releases 下載。"
            )
        }

        val url = "https://api.github.com/repos/$owner/$repo/releases?per_page=20"
        // Public-first strategy: try anonymous HTTPS first when allowAnonymousPublic=true;
        // ONLY fall back to an optional local PAT on api.github.com if repo returns 404 (still Private)
        // or anonymous rate-limit (403/429).
        val firstToken = if (allowAnonymousPublic) null else token
        var respOrErr = fetchJsonWithRetry(url, firstToken)
        if (allowAnonymousPublic && token != null && respOrErr.first != null) {
            val r = respOrErr.first!!
            val shouldFallbackWithPat = r.statusCode == 404 ||
                (r.statusCode == 403 && r.rateLimitRemaining == 0) ||
                r.statusCode == 429
            if (shouldFallbackWithPat) {
                respOrErr = fetchJsonWithRetry(url, token)
            }
        }

        val resp = respOrErr.first
        if (resp == null) {
            val ex = respOrErr.second
            return if (ex is UnknownHostException || ex is ConnectException) {
                UpdateCheckResult.Offline("目前無網路或無法解析 GitHub（請確認連線後重試）")
            } else {
                UpdateCheckResult.Error("無法連線至 GitHub API：${ex?.message ?: "unknown error"}")
            }
        }

        return when {
            resp.statusCode == 401 -> UpdateCheckResult.AuthRequired(
                manualReleaseUrl = MANUAL_RELEASES_URL,
                reason = "GitHub Token 無效或已過期 (HTTP 401)；公開倉庫可清除舊 PAT 後改用免登入更新。"
            )
            resp.statusCode == 404 -> UpdateCheckResult.AuthRequired(
                manualReleaseUrl = MANUAL_RELEASES_URL,
                reason = "找不到倉庫或倉庫目前仍為 Private (HTTP 404)；請手動下載或設定唯讀 PAT。"
            )
            (resp.statusCode == 403 && resp.rateLimitRemaining == 0) || resp.statusCode == 429 ->
                UpdateCheckResult.RateLimited(
                    reason = "已達 GitHub API 匿名速率限制，請稍後再試或改用手動下載。",
                    resetEpochSeconds = resp.rateLimitResetEpochSec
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
        bearerToken: String? = null,
        update: AvailableUpdate,
        target: AppVariantTarget,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit
    ): UpdateDownloadResult {
        val token = bearerToken?.trim()?.ifBlank { null }
        val updatesDir = File(context.cacheDir, "yuanav_updates").apply { mkdirs() }
        val apkFile = File(updatesDir, update.apkAsset.name)
        val sumsFile = File(updatesDir, "SHA256SUMS_${update.tagName}.txt")

        try {
            // 1. Download SHA256SUMS.txt first (mandatory integrity anchor)
            val checksumAsset = update.checksumAsset
                ?: return UpdateDownloadResult.Failed("此 Release 缺少 SHA256SUMS.txt，拒絕不經校驗的安裝")
            val sumsOk = downloadAssetPublicFirst(checksumAsset, token, sumsFile) { _, _ -> }
            if (!sumsOk || !sumsFile.exists()) {
                return UpdateDownloadResult.Failed("下載 SHA256SUMS.txt 失敗")
            }
            val expectedHash = ApkIntegrityVerifier.parseSha256Sums(sumsFile.readText())[update.apkAsset.name]
                ?: return UpdateDownloadResult.Failed("SHA256SUMS.txt 中找不到 ${update.apkAsset.name} 的校驗值")

            // 2. Download APK binary with cancellation & progress
            val apkOk = downloadAssetPublicFirst(update.apkAsset, token, apkFile, onProgress)
            if (!apkOk) {
                apkFile.delete()
                return UpdateDownloadResult.Failed("APK 下載失敗或連線中斷")
            }

            // 3. Verify SHA-256 + applicationId + monotonic versionCode + minSdk + signing certificate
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

    private suspend fun fetchJsonWithRetry(url: String, token: String?): Pair<HttpJsonResponse?, Exception?> {
        var lastException: Exception? = null
        for (attempt in 0 until 2) {
            try {
                val candidate = transport.getJson(url, token)
                if (candidate.statusCode in 500..599 && attempt == 0) {
                    if (retryDelayMs > 0L) delay(retryDelayMs)
                    continue
                }
                return candidate to null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastException = e
                if (attempt == 0 && e is SocketTimeoutException) {
                    if (retryDelayMs > 0L) delay(retryDelayMs)
                    continue
                }
                return null to lastException
            }
        }
        return null to lastException
    }

    private suspend fun downloadAssetPublicFirst(
        asset: GitHubReleaseAsset,
        token: String?,
        destFile: File,
        onProgress: (Long, Long) -> Unit
    ): Boolean {
        if (allowAnonymousPublic && !asset.browserDownloadUrl.isNullOrBlank()) {
            if (downloadWithSingleRetry(asset.browserDownloadUrl, null, destFile, onProgress)) {
                return true
            }
            destFile.delete()
        }
        if (token != null || asset.browserDownloadUrl.isNullOrBlank()) {
            return downloadWithSingleRetry(asset.apiUrl, token, destFile, onProgress)
        }
        return false
    }

    private suspend fun downloadWithSingleRetry(
        url: String,
        token: String?,
        destFile: File,
        onProgress: (Long, Long) -> Unit
    ): Boolean {
        for (attempt in 0 until 2) {
            try {
                if (transport.downloadAssetToFile(url, token, destFile, onProgress)) return true
            } catch (e: CancellationException) {
                throw e
            } catch (_: IOException) {
                destFile.delete()
            }
            if (attempt == 0 && retryDelayMs > 0L) delay(retryDelayMs)
        }
        return false
    }
}
