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
import java.io.File

/**
 * Unit tests for P1 Private GitHub Updater & APK Integrity/Signature Verifier (Covers T13, T14).
 */
class GitHubUpdaterAndVerifierTest {

    @Test
    fun semVerSortsPrereleaseAndStableAccurately() {
        val ordered = listOf(
            "v0.1.0-alpha.1",
            "v0.1.0-alpha.2",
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
        assertFalse(ordered[5].isPrerelease)
    }

    @Test
    fun channelFilteringSeparatesStableAndBetaAndMatchesVariantAsset() {
        val releases = listOf(
            GitHubReleaseMetadata(
                tagName = "v0.1.0-alpha.2",
                name = "Alpha 2",
                body = "preview",
                isDraft = false,
                isPrerelease = true,
                htmlUrl = "https://github.com/hmy0901/YuaNav/releases/tag/v0.1.0-alpha.2",
                assets = listOf(
                    GitHubReleaseAsset(1, "yuanav-headunit-v0.1.0-alpha.2-release.apk", "https://api.github.com/a/1", 100),
                    GitHubReleaseAsset(2, "yuanav-mobile-v0.1.0-alpha.2-release.apk", "https://api.github.com/a/2", 100),
                    GitHubReleaseAsset(3, "SHA256SUMS.txt", "https://api.github.com/a/3", 10)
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
                    GitHubReleaseAsset(4, "yuanav-headunit-v0.1.0-release.apk", "https://api.github.com/a/4", 100),
                    GitHubReleaseAsset(5, "SHA256SUMS.txt", "https://api.github.com/a/5", 10)
                )
            )
        )

        // From 0.1.0-alpha.1 on BETA -> selects 0.1.0 (higher than alpha.2)
        val betaPick = GitHubPrivateUpdater.selectBestUpdate(releases, "0.1.0-alpha.1", UpdateChannel.BETA, AppVariantTarget.HEADUNIT)
        assertEquals("v0.1.0", betaPick!!.tagName)

        // From 0.1.0 on STABLE -> skips 0.1.0-alpha.2 prerelease -> null (up to date)
        val stablePick = GitHubPrivateUpdater.selectBestUpdate(releases, "0.1.0", UpdateChannel.STABLE, AppVariantTarget.HEADUNIT)
        assertNull(stablePick)

        // Only prerelease available on STABLE channel -> ignored!
        val prereleaseOnly = listOf(releases[0])
        assertNull(GitHubPrivateUpdater.selectBestUpdate(prereleaseOnly, "0.1.0-alpha.1", UpdateChannel.STABLE, AppVariantTarget.HEADUNIT))
        val previewPick = GitHubPrivateUpdater.selectBestUpdate(prereleaseOnly, "0.1.0-alpha.1", UpdateChannel.BETA, AppVariantTarget.MOBILE)
        assertNotNull(previewPick)
        assertTrue(previewPick!!.isPreview)
        assertEquals("yuanav-mobile-v0.1.0-alpha.2-release.apk", previewPick.apkAsset.name)
    }

    @Test
    fun updaterHandlesMissingTokenAuthExpiryAndRateLimitCleanly() = runTest {
        val mockTransport = object : UpdaterHttpTransport {
            var nextResp = HttpJsonResponse(401, "{}")
            override suspend fun getJson(url: String, bearerToken: String) = nextResp
            override suspend fun downloadAssetToFile(assetApiUrl: String, bearerToken: String, destFile: File, onProgress: (Long, Long) -> Unit) = false
        }
        val updater = GitHubPrivateUpdater(transport = mockTransport)

        // No PAT -> manual fallback guidance (never tries anonymous download on private repo)
        val noPat = updater.checkForUpdates(null, "0.1.0-alpha.2", UpdateChannel.BETA, AppVariantTarget.MOBILE)
        assertTrue(noPat is UpdateCheckResult.AuthRequired)

        // Expired token (401)
        mockTransport.nextResp = HttpJsonResponse(401, """{"message":"Bad credentials"}""")
        assertTrue(updater.checkForUpdates("bad_token", "0.1.0-alpha.2", UpdateChannel.BETA, AppVariantTarget.MOBILE) is UpdateCheckResult.AuthRequired)

        // Rate limited (403 with remaining=0)
        mockTransport.nextResp = HttpJsonResponse(403, """{"message":"API rate limit exceeded"}""", rateLimitRemaining = 0)
        assertTrue(updater.checkForUpdates("valid_token", "0.1.0-alpha.2", UpdateChannel.BETA, AppVariantTarget.MOBILE) is UpdateCheckResult.RateLimited)
    }

    @Test
    fun apkIntegrityVerifierBlocksCorruptWrongPackageDowngradeAndSigningMismatch() {
        val releaseCert = setOf("E6:D5:86:E1:0A:6D:AE:95")
        val debugCert = setOf("5B:37:74:9F:E8:2B:9B:36")
        val goodHash = "a".repeat(64)

        // 1. Valid upgrade (same signer, higher versionCode, matching package & SHA-256)
        val ok = ApkIntegrityVerifier.verifyPureMetadata(
            expectedPackageName = "com.yuanav.headunit",
            installedVersionCode = 2,
            installedSignerFingerprints = releaseCert,
            deviceSdkInt = 29,
            apkPackageName = "com.yuanav.headunit",
            apkVersionCode = 3,
            apkVersionName = "0.1.0-alpha.3",
            apkMinSdk = 29,
            apkSignerFingerprints = releaseCert,
            expectedSha256 = goodHash,
            actualSha256 = goodHash
        )
        assertTrue(ok is ApkVerificationResult.Valid)

        // 2. Corrupted SHA-256 -> Rejected
        val badHash = ApkIntegrityVerifier.verifyPureMetadata(
            "com.yuanav.headunit", 2, releaseCert, 29,
            "com.yuanav.headunit", 3, "0.1.0-alpha.3", 29, releaseCert, goodHash, "b".repeat(64)
        )
        assertTrue(badHash is ApkVerificationResult.Rejected)

        // 3. Wrong package (mobile APK fed to headunit) -> Rejected
        val wrongPkg = ApkIntegrityVerifier.verifyPureMetadata(
            "com.yuanav.headunit", 2, releaseCert, 29,
            "com.yuanav.mobile", 3, "0.1.0-alpha.3", 29, releaseCert, goodHash, goodHash
        )
        assertTrue(wrongPkg is ApkVerificationResult.Rejected)

        // 4. Downgrade blocked (versionCode 2 <= 2)
        val downgrade = ApkIntegrityVerifier.verifyPureMetadata(
            "com.yuanav.headunit", 2, releaseCert, 29,
            "com.yuanav.headunit", 2, "0.1.0-alpha.2", 29, releaseCert, goodHash, goodHash
        )
        assertTrue(downgrade is ApkVerificationResult.Rejected)

        // 5. Debug vs Release signing certificate mismatch -> Rejected with isSigningMismatch=true
        val sigMismatch = ApkIntegrityVerifier.verifyPureMetadata(
            "com.yuanav.headunit", 1, debugCert, 29,
            "com.yuanav.headunit", 2, "0.1.0-alpha.2", 29, releaseCert, goodHash, goodHash
        )
        assertTrue(sigMismatch is ApkVerificationResult.Rejected && sigMismatch.isSigningMismatch)

        // 6. SHA256SUMS.txt parsing
        val parsed = ApkIntegrityVerifier.parseSha256Sums(
            "$goodHash  yuanav-headunit-v0.1.0-alpha.2-release.apk\n"
        )
        assertEquals(goodHash, parsed["yuanav-headunit-v0.1.0-alpha.2-release.apk"])
    }
}
