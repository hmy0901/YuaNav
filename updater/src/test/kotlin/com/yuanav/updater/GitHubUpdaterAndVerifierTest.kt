/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.updater

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.net.UnknownHostException

/**
 * Unit tests for Public Anonymous & Optional-PAT GitHub Release Updater + APK Integrity Verifier (T16).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class GitHubUpdaterAndVerifierTest {

    @Test
    fun semVerSortsPrereleaseAndStableAccurately() {
        val ordered = listOf(
            "v0.1.0-alpha.1",
            "v0.1.0-alpha.2",
            "v0.1.0-alpha.4",
            "v0.1.0-alpha.10",
            "v0.1.0-beta.1",
            "v0.1.0-rc.1",
            "v0.1.0",
            "v0.2.0-alpha.1",
            "v0.2.0"
        ).map { SemVer.parseOrNull(it)!! }

        for (i in 0 until ordered.lastIndex) {
            assertTrue("${ordered[i]} must be < ${ordered[i + 1]}", ordered[i] < ordered[i + 1])
        }
        assertTrue(ordered[0].isPrerelease)
        assertFalse(ordered[6].isPrerelease)
    }

    @Test
    fun channelFilteringSeparatesAlphaBetaStableAndMatchesVariantAsset() {
        val releases = listOf(
            GitHubReleaseMetadata(
                tagName = "v0.1.0-alpha.4",
                name = "Alpha 4",
                body = "alpha preview",
                isDraft = false,
                isPrerelease = true,
                htmlUrl = "https://github.com/hmy0901/YuaNav/releases/tag/v0.1.0-alpha.4",
                assets = listOf(
                    GitHubReleaseAsset(1, "yuanav-headunit-v0.1.0-alpha.4-release.apk", "https://api.github.com/a/1", 100, "https://github.com/hmy0901/YuaNav/releases/download/v0.1.0-alpha.4/yuanav-headunit-v0.1.0-alpha.4-release.apk"),
                    GitHubReleaseAsset(2, "yuanav-mobile-v0.1.0-alpha.4-release.apk", "https://api.github.com/a/2", 100, "https://github.com/hmy0901/YuaNav/releases/download/v0.1.0-alpha.4/yuanav-mobile-v0.1.0-alpha.4-release.apk"),
                    GitHubReleaseAsset(3, "SHA256SUMS.txt", "https://api.github.com/a/3", 10, "https://github.com/hmy0901/YuaNav/releases/download/v0.1.0-alpha.4/SHA256SUMS.txt")
                )
            ),
            GitHubReleaseMetadata(
                tagName = "v0.1.0-beta.1",
                name = "Beta 1",
                body = "beta preview",
                isDraft = false,
                isPrerelease = true,
                htmlUrl = "https://github.com/hmy0901/YuaNav/releases/tag/v0.1.0-beta.1",
                assets = listOf(
                    GitHubReleaseAsset(4, "yuanav-headunit-v0.1.0-beta.1-release.apk", "https://api.github.com/a/4", 100),
                    GitHubReleaseAsset(5, "SHA256SUMS.txt", "https://api.github.com/a/5", 10)
                )
            ),
            GitHubReleaseMetadata(
                tagName = "v0.1.0",
                name = "Stable 0.1.0",
                body = "stable",
                isDraft = false,
                isPrerelease = false,
                htmlUrl = "https://github.com/hmy0901/YuaNav/releases/tag/v0.1.0",
                assets = listOf(
                    GitHubReleaseAsset(6, "yuanav-headunit-v0.1.0-release.apk", "https://api.github.com/a/6", 100),
                    GitHubReleaseAsset(7, "SHA256SUMS.txt", "https://api.github.com/a/7", 10)
                )
            )
        )

        // Alpha-only list: ALPHA picks alpha.4, BETA & STABLE skip alpha.4
        val alphaOnly = listOf(releases[0])
        assertNull(GitHubPrivateUpdater.selectBestUpdate(alphaOnly, "0.1.0-alpha.3", UpdateChannel.STABLE, AppVariantTarget.HEADUNIT))
        assertNull(GitHubPrivateUpdater.selectBestUpdate(alphaOnly, "0.1.0-alpha.3", UpdateChannel.BETA, AppVariantTarget.HEADUNIT))
        val alphaPick = GitHubPrivateUpdater.selectBestUpdate(alphaOnly, "0.1.0-alpha.3", UpdateChannel.ALPHA, AppVariantTarget.MOBILE)
        assertNotNull(alphaPick)
        assertTrue(alphaPick!!.isPreview)
        assertEquals("yuanav-mobile-v0.1.0-alpha.4-release.apk", alphaPick.apkAsset.name)

        // Beta + Alpha list: BETA picks beta.1; STABLE skips both
        val preList = listOf(releases[0], releases[1])
        assertNull(GitHubPrivateUpdater.selectBestUpdate(preList, "0.1.0-alpha.3", UpdateChannel.STABLE, AppVariantTarget.HEADUNIT))
        assertEquals("v0.1.0-beta.1", GitHubPrivateUpdater.selectBestUpdate(preList, "0.1.0-alpha.3", UpdateChannel.BETA, AppVariantTarget.HEADUNIT)!!.tagName)

        // Full list: STABLE picks v0.1.0; from 0.1.0 all channels report up-to-date
        assertEquals("v0.1.0", GitHubPrivateUpdater.selectBestUpdate(releases, "0.1.0-alpha.3", UpdateChannel.STABLE, AppVariantTarget.HEADUNIT)!!.tagName)
        assertNull(GitHubPrivateUpdater.selectBestUpdate(releases, "0.1.0", UpdateChannel.ALPHA, AppVariantTarget.HEADUNIT))
    }

    @Test
    fun anonymousPublicUpdaterWorksWithoutPatHandlesOfflineRateLimitRetryAndPrivateFallback() = runTest {
        val sampleReleasesJson = """
            [
              {
                "tag_name": "v0.1.0-alpha.4",
                "name": "YuaNav v0.1.0-alpha.4",
                "body": "Public prerelease",
                "draft": false,
                "prerelease": true,
                "html_url": "https://github.com/hmy0901/YuaNav/releases/tag/v0.1.0-alpha.4",
                "assets": [
                  {
                    "id": 101,
                    "name": "yuanav-headunit-v0.1.0-alpha.4-release.apk",
                    "url": "https://api.github.com/repos/hmy0901/YuaNav/releases/assets/101",
                    "browser_download_url": "https://github.com/hmy0901/YuaNav/releases/download/v0.1.0-alpha.4/yuanav-headunit-v0.1.0-alpha.4-release.apk",
                    "size": 13000000
                  },
                  {
                    "id": 102,
                    "name": "SHA256SUMS.txt",
                    "url": "https://api.github.com/repos/hmy0901/YuaNav/releases/assets/102",
                    "browser_download_url": "https://github.com/hmy0901/YuaNav/releases/download/v0.1.0-alpha.4/SHA256SUMS.txt",
                    "size": 216
                  }
                ]
              }
            ]
        """.trimIndent()

        var seenToken: String? = "UNSET"
        var callCount = 0
        var nextAction: () -> HttpJsonResponse = { HttpJsonResponse(200, sampleReleasesJson, rateLimitRemaining = 59) }

        val mockTransport = object : UpdaterHttpTransport {
            override suspend fun getJson(url: String, bearerToken: String?): HttpJsonResponse {
                seenToken = bearerToken
                callCount++
                // Must NEVER use /releases/latest (which omits prereleases)
                assertFalse(url.contains("/releases/latest"))
                return nextAction()
            }

            override suspend fun downloadAssetToFile(
                downloadUrl: String,
                bearerToken: String?,
                destFile: File,
                onProgress: (Long, Long) -> Unit
            ) = false
        }

        val publicUpdater = GitHubPrivateUpdater(transport = mockTransport, allowAnonymousPublic = true, retryDelayMs = 0L)

        // 1. Anonymous public prerelease lookup (NO PAT!)
        val okRes = publicUpdater.checkForUpdates(null, "0.1.0-alpha.3", UpdateChannel.ALPHA, AppVariantTarget.HEADUNIT)
        assertNull("Anonymous check must not send PAT", seenToken)
        assertTrue(okRes is UpdateCheckResult.UpdateAvailable)
        val avail = (okRes as UpdateCheckResult.UpdateAvailable).update
        assertEquals("v0.1.0-alpha.4", avail.tagName)
        assertNotNull(avail.apkAsset.browserDownloadUrl)

        // 2. Transient 503 retries once and succeeds
        callCount = 0
        nextAction = {
            if (callCount == 1) HttpJsonResponse(503, "Service Unavailable")
            else HttpJsonResponse(200, sampleReleasesJson)
        }
        assertTrue(publicUpdater.checkForUpdates(null, "0.1.0-alpha.3", UpdateChannel.ALPHA, AppVariantTarget.HEADUNIT) is UpdateCheckResult.UpdateAvailable)
        assertEquals(2, callCount)

        // 3. Offline detection
        nextAction = { throw UnknownHostException("api.github.com") }
        assertTrue(publicUpdater.checkForUpdates(null, "0.1.0-alpha.3", UpdateChannel.ALPHA, AppVariantTarget.HEADUNIT) is UpdateCheckResult.Offline)

        // 4. Rate limited (403 remaining=0)
        nextAction = { HttpJsonResponse(403, """{"message":"API rate limit exceeded"}""", rateLimitRemaining = 0, rateLimitResetEpochSec = 1800000000L) }
        val rl = publicUpdater.checkForUpdates(null, "0.1.0-alpha.3", UpdateChannel.ALPHA, AppVariantTarget.HEADUNIT)
        assertTrue(rl is UpdateCheckResult.RateLimited && rl.resetEpochSeconds == 1800000000L)

        // 5. Public-first with stored legacy PAT: tries anonymous first; if 200, NEVER sends PAT!
        val tokensSent = mutableListOf<String?>()
        val spyTransport = object : UpdaterHttpTransport {
            var anonymousStatus = 200
            override suspend fun getJson(url: String, bearerToken: String?): HttpJsonResponse {
                tokensSent += bearerToken
                return if (bearerToken == null) HttpJsonResponse(anonymousStatus, if (anonymousStatus == 200) sampleReleasesJson else "{}")
                else HttpJsonResponse(200, sampleReleasesJson)
            }
            override suspend fun downloadAssetToFile(downloadUrl: String, bearerToken: String?, destFile: File, onProgress: (Long, Long) -> Unit) = false
        }
        val hybridUpdater = GitHubPrivateUpdater(transport = spyTransport, allowAnonymousPublic = true, retryDelayMs = 0L)
        assertTrue(hybridUpdater.checkForUpdates("legacy_pat", "0.1.0-alpha.3", UpdateChannel.ALPHA, AppVariantTarget.HEADUNIT) is UpdateCheckResult.UpdateAvailable)
        assertEquals(listOf<String?>(null), tokensSent)

        // 6. Still-Private repo (anonymous 404) falls back cleanly to legacy PAT on api.github.com
        tokensSent.clear()
        spyTransport.anonymousStatus = 404
        assertTrue(hybridUpdater.checkForUpdates("legacy_pat", "0.1.0-alpha.3", UpdateChannel.ALPHA, AppVariantTarget.HEADUNIT) is UpdateCheckResult.UpdateAvailable)
        assertEquals(listOf<String?>(null, "legacy_pat"), tokensSent)

        // 7. Private-only fallback mode rejects null token cleanly
        val privateOnly = GitHubPrivateUpdater(transport = mockTransport, allowAnonymousPublic = false, retryDelayMs = 0L)
        assertTrue(privateOnly.checkForUpdates(null, "0.1.0-alpha.3", UpdateChannel.ALPHA, AppVariantTarget.MOBILE) is UpdateCheckResult.AuthRequired)
    }

    @Test
    fun transportHostAllowlistAndAuthHeaderScopingPreventTokenLeakage() {
        assertTrue(OkHttpGitHubUpdaterTransport.isAllowedDownloadHost("api.github.com"))
        assertTrue(OkHttpGitHubUpdaterTransport.isAllowedDownloadHost("github.com"))
        assertTrue(OkHttpGitHubUpdaterTransport.isAllowedDownloadHost("objects.githubusercontent.com"))
        assertTrue(OkHttpGitHubUpdaterTransport.isAllowedDownloadHost("release-assets.githubusercontent.com"))
        assertFalse(OkHttpGitHubUpdaterTransport.isAllowedDownloadHost("evil.example.com"))
        assertFalse(OkHttpGitHubUpdaterTransport.isAllowedDownloadHost("github.com.evil.com"))

        // Optional PAT is ONLY ever attached to https://api.github.com
        assertTrue(OkHttpGitHubUpdaterTransport.shouldAttachAuthHeader("https://api.github.com/repos/hmy0901/YuaNav/releases", "tok"))
        assertFalse(OkHttpGitHubUpdaterTransport.shouldAttachAuthHeader("https://objects.githubusercontent.com/file", "tok"))
        assertFalse(OkHttpGitHubUpdaterTransport.shouldAttachAuthHeader("https://github.com/hmy0901/YuaNav/releases", "tok"))
        assertFalse(OkHttpGitHubUpdaterTransport.shouldAttachAuthHeader("http://api.github.com/repos/hmy0901/YuaNav/releases", "tok"))
        assertFalse(OkHttpGitHubUpdaterTransport.shouldAttachAuthHeader("https://api.github.com/repos/hmy0901/YuaNav/releases", null))
    }

    @Test
    fun userAgentHeaderDefaultsToAlpha7AndIsForwardedByGitHubPrivateUpdater() {
        // 預設 UA 版本常量必須與發布版本線對齊
        assertEquals("0.1.0-alpha.7", OkHttpGitHubUpdaterTransport.DEFAULT_USER_AGENT_VERSION)
        // Transport 層：預設與自訂 userAgentVersion 都正確反映在 User-Agent 標頭
        assertEquals("YuaNav-Updater/0.1.0-alpha.7", OkHttpGitHubUpdaterTransport().buildUserAgentHeader())
        assertEquals(
            "YuaNav-Updater/9.9.9-rc.1",
            OkHttpGitHubUpdaterTransport(userAgentVersion = "9.9.9-rc.1").buildUserAgentHeader()
        )
        // GitHubPrivateUpdater 預設建構的 transport 必須繼承相同預設 UA
        val defaultUpdater = GitHubPrivateUpdater()
        assertTrue(defaultUpdater.transport is OkHttpGitHubUpdaterTransport)
        assertEquals(
            "YuaNav-Updater/0.1.0-alpha.7",
            (defaultUpdater.transport as OkHttpGitHubUpdaterTransport).buildUserAgentHeader()
        )
        // 自訂 userAgentVersion 必須正確傳遞至預設 transport（純單元驗證，無網路存取）
        val customUpdater = GitHubPrivateUpdater(userAgentVersion = "7.7.7-test")
        assertEquals(
            "YuaNav-Updater/7.7.7-test",
            (customUpdater.transport as OkHttpGitHubUpdaterTransport).buildUserAgentHeader()
        )
        // 顯式注入 transport 時必須原封不動使用注入實例（不被預設 transport 覆蓋）
        val injectedTransport = object : UpdaterHttpTransport {
            override suspend fun getJson(url: String, bearerToken: String?): HttpJsonResponse =
                HttpJsonResponse(200, "[]")
            override suspend fun downloadAssetToFile(
                downloadUrl: String,
                bearerToken: String?,
                destFile: File,
                onProgress: (Long, Long) -> Unit
            ) = false
        }
        val injectedUpdater = GitHubPrivateUpdater(transport = injectedTransport)
        assertTrue(injectedUpdater.transport === injectedTransport)
    }

    @Test
    fun keystorePatStorePurePrefsBoundaryDefaultsV2ChannelPrecedenceAndBlankTokenRejection() {
        val ctx = RuntimeEnvironment.getApplication()
        val prefsName = "yuanav_updater_pat_boundary_test"
        val store = KeystorePatStore(ctx, prefsName = prefsName)

        // 公開匿名模式預設值：不自動啟用 PAT、無週期檢查、無已存 token（純 SharedPreferences 邊界，不觸碰 Android Keystore）
        assertFalse("Public mode must default to anonymous (no auto PAT)", store.useOptionalPatForApi)
        assertFalse(store.periodicCheckEnabled)
        assertEquals(0L, store.lastCheckedEpochMs)
        assertFalse(store.hasToken())

        // 空白／純空白 token 必須在本機拒絕（走 clearToken 路徑），不進入 Keystore 加解密
        assertTrue(store.saveToken("   "))
        assertFalse(store.hasToken())

        // V2 channel key 優先於 legacy key；移除 V2 後回落 legacy（遷移語義的純 prefs 邊界）
        store.channel = UpdateChannel.BETA
        assertEquals(UpdateChannel.BETA, store.channel)
        val prefs = ctx.getSharedPreferences(prefsName, android.content.Context.MODE_PRIVATE)
        prefs.edit().putString("update_channel", "STABLE").commit()
        assertEquals("V2 channel key must win over the legacy key", UpdateChannel.BETA, store.channel)
        prefs.edit().remove("update_channel_v2").commit()
        assertEquals(UpdateChannel.STABLE, store.channel)
    }

    @Test
    fun apkIntegrityVerifierBlocksCorruptWrongPackageDowngradeAndSigningMismatch() {
        val releaseCert = setOf("E6:D5:86:E1:0A:6D:AE:95")
        val debugCert = setOf("5B:37:74:9F:E8:2B:9B:36")
        val goodHash = "a".repeat(64)

        val ok = ApkIntegrityVerifier.verifyPureMetadata(
            expectedPackageName = "com.yuanav.headunit",
            installedVersionCode = 3,
            installedSignerFingerprints = releaseCert,
            deviceSdkInt = 29,
            apkPackageName = "com.yuanav.headunit",
            apkVersionCode = 4,
            apkVersionName = "0.1.0-alpha.4",
            apkMinSdk = 29,
            apkSignerFingerprints = releaseCert,
            expectedSha256 = goodHash,
            actualSha256 = goodHash
        )
        assertTrue(ok is ApkVerificationResult.Valid)

        val badHash = ApkIntegrityVerifier.verifyPureMetadata(
            "com.yuanav.headunit", 3, releaseCert, 29,
            "com.yuanav.headunit", 4, "0.1.0-alpha.4", 29, releaseCert, goodHash, "b".repeat(64)
        )
        assertTrue(badHash is ApkVerificationResult.Rejected)

        val wrongPkg = ApkIntegrityVerifier.verifyPureMetadata(
            "com.yuanav.headunit", 3, releaseCert, 29,
            "com.yuanav.mobile", 4, "0.1.0-alpha.4", 29, releaseCert, goodHash, goodHash
        )
        assertTrue(wrongPkg is ApkVerificationResult.Rejected)

        val downgrade = ApkIntegrityVerifier.verifyPureMetadata(
            "com.yuanav.headunit", 4, releaseCert, 29,
            "com.yuanav.headunit", 3, "0.1.0-alpha.3", 29, releaseCert, goodHash, goodHash
        )
        assertTrue(downgrade is ApkVerificationResult.Rejected)

        val sigMismatch = ApkIntegrityVerifier.verifyPureMetadata(
            "com.yuanav.headunit", 1, debugCert, 29,
            "com.yuanav.headunit", 4, "0.1.0-alpha.4", 29, releaseCert, goodHash, goodHash
        )
        assertTrue(sigMismatch is ApkVerificationResult.Rejected && sigMismatch.isSigningMismatch)

        val parsed = ApkIntegrityVerifier.parseSha256Sums(
            "$goodHash  yuanav-headunit-v0.1.0-alpha.4-release.apk\n"
        )
        assertEquals(goodHash, parsed["yuanav-headunit-v0.1.0-alpha.4-release.apk"])
    }

    @Test
    fun legacyChannelAndPatPrefsMigrateSafelyToAnonymousPublicMode() {
        val ctx = RuntimeEnvironment.getApplication()
        val prefsName = "yuanav_updater_migration_test"
        val rawPrefs = ctx.getSharedPreferences(prefsName, android.content.Context.MODE_PRIVATE)
        rawPrefs.edit().clear()
            .putString("update_channel", "BETA")
            .putString("enc_pat_v1", "legacy_encrypted_blob_placeholder")
            .commit()

        val store = KeystorePatStore(ctx, prefsName = prefsName)
        // Legacy BETA migrates to ALPHA so alpha prereleases are not missed
        assertEquals(UpdateChannel.ALPHA, store.channel)
        // Legacy encrypted PAT stays detectable for cleanup, but is NOT sent by default in public mode
        assertTrue(store.hasToken())
        assertNull("Public mode must not auto-send legacy PAT", store.loadActiveTokenOrNull())

        // Clearing legacy PAT removes local blob cleanly
        assertTrue(store.clearToken())
        assertFalse(store.hasToken())
        assertNull(store.loadActiveTokenOrNull())
    }
}
