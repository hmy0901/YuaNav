/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.updater

enum class UpdateChannel {
    /** Stable releases only (excludes alpha, beta, rc, and GitHub prereleases). */
    STABLE,
    /** Beta channel: includes beta, rc, and stable releases (excludes alpha). */
    BETA,
    /** Alpha / Preview channel: includes alpha, beta, rc, and stable releases (labeled clearly as preview). */
    ALPHA
}

enum class AppVariantTarget(val assetPrefix: String, val expectedPackageId: String) {
    HEADUNIT("yuanav-headunit-", "com.yuanav.headunit"),
    MOBILE("yuanav-mobile-", "com.yuanav.mobile")
}

data class GitHubReleaseAsset(
    val id: Long,
    val name: String,
    val apiUrl: String,
    val sizeBytes: Long,
    val browserDownloadUrl: String? = null
)

data class GitHubReleaseMetadata(
    val tagName: String,
    val name: String,
    val body: String,
    val isDraft: Boolean,
    val isPrerelease: Boolean,
    val htmlUrl: String,
    val assets: List<GitHubReleaseAsset>
)

data class AvailableUpdate(
    val version: SemVer,
    val tagName: String,
    val title: String,
    val releaseNotes: String,
    val isPreview: Boolean,
    val htmlUrl: String,
    val apkAsset: GitHubReleaseAsset,
    val checksumAsset: GitHubReleaseAsset?
)

sealed class UpdateCheckResult {
    data class UpdateAvailable(val update: AvailableUpdate) : UpdateCheckResult()
    data class UpToDate(val currentVersion: String) : UpdateCheckResult()
    data class AuthRequired(val manualReleaseUrl: String, val reason: String) : UpdateCheckResult()
    data class RateLimited(val reason: String, val resetEpochSeconds: Long? = null) : UpdateCheckResult()
    data class Offline(val reason: String) : UpdateCheckResult()
    data class Error(val reason: String) : UpdateCheckResult()
}

sealed class ApkVerificationResult {
    data class Valid(
        val packageName: String,
        val versionCode: Long,
        val versionName: String,
        val sha256Hex: String,
        val signerSha256Hex: String
    ) : ApkVerificationResult()

    data class Rejected(val reason: String, val isSigningMismatch: Boolean = false) : ApkVerificationResult()
}

sealed class UpdateDownloadResult {
    data class ReadyToInstall(
        val apkPath: String,
        val verification: ApkVerificationResult.Valid
    ) : UpdateDownloadResult()

    data class Cancelled(val reason: String = "使用者已取消下載") : UpdateDownloadResult()
    data class Failed(val reason: String, val isSigningMismatch: Boolean = false) : UpdateDownloadResult()
}
