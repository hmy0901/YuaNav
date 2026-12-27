/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.updater

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import java.io.File
import java.security.MessageDigest
import java.util.Locale

/**
 * Verifies downloaded APK integrity, SHA-256 checksum, packageName (applicationId),
 * monotonic versionCode (blocks downgrades), minSdk compatibility, and signing certificate match.
 */
object ApkIntegrityVerifier {

    private val SHA256_LINE_REGEX = Regex("""^([0-9a-fA-F]{64})\s+\*?(.+)$""")

    fun computeSha256Hex(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buf = ByteArray(16_384)
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                md.update(buf, 0, read)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    fun parseSha256Sums(content: String): Map<String, String> {
        val map = LinkedHashMap<String, String>()
        for (line in content.lineSequence()) {
            val m = SHA256_LINE_REGEX.matchEntire(line.trim()) ?: continue
            val hash = m.groupValues[1].lowercase(Locale.ROOT)
            val fileName = m.groupValues[2].trim().substringAfterLast('/')
            map[fileName] = hash
        }
        return map
    }

    fun verifyPureMetadata(
        expectedPackageName: String,
        installedVersionCode: Long,
        installedSignerFingerprints: Set<String>,
        deviceSdkInt: Int,
        apkPackageName: String?,
        apkVersionCode: Long,
        apkVersionName: String?,
        apkMinSdk: Int,
        apkSignerFingerprints: Set<String>,
        expectedSha256: String?,
        actualSha256: String
    ): ApkVerificationResult {
        if (expectedSha256.isNullOrBlank()) {
            return ApkVerificationResult.Rejected("缺少官方 SHA256SUMS.txt 校驗值，為安全起見拒絕安裝")
        }
        if (!actualSha256.equals(expectedSha256.trim(), ignoreCase = true)) {
            return ApkVerificationResult.Rejected("SHA-256 雜湊校驗失敗（檔案可能已損毀或遭竄改）")
        }
        if (apkPackageName != expectedPackageName) {
            return ApkVerificationResult.Rejected(
                "套件名稱不符（預期 $expectedPackageName，下載檔為 $apkPackageName），拒絕安裝錯誤端點 APK"
            )
        }
        if (apkVersionCode <= installedVersionCode) {
            return ApkVerificationResult.Rejected(
                "禁止降級或重複安裝（下載 versionCode=$apkVersionCode <= 已安裝 $installedVersionCode）"
            )
        }
        if (apkMinSdk > deviceSdkInt) {
            return ApkVerificationResult.Rejected(
                "系統版本不相容（APK 需求 API $apkMinSdk，本機為 API $deviceSdkInt）"
            )
        }
        if (apkSignerFingerprints.isEmpty() || installedSignerFingerprints.isEmpty()) {
            return ApkVerificationResult.Rejected("無法讀取 APK 簽章憑證指紋", isSigningMismatch = true)
        }
        val overlap = apkSignerFingerprints.intersect(installedSignerFingerprints)
        if (overlap.isEmpty()) {
            return ApkVerificationResult.Rejected(
                "APK 簽章憑證與目前已安裝版本不相容（例如從開發簽章遷移至正式持久簽章）；Android 不允許直接覆蓋，請先備份並手動解除安裝舊版後再安裝新正式版",
                isSigningMismatch = true
            )
        }
        return ApkVerificationResult.Valid(
            packageName = apkPackageName,
            versionCode = apkVersionCode,
            versionName = apkVersionName ?: apkVersionCode.toString(),
            sha256Hex = actualSha256,
            signerSha256Hex = overlap.first()
        )
    }

    fun getInstalledSignerFingerprints(context: Context): Set<String> {
        val pm = context.packageManager
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(
                context.packageName,
                PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())
            )
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        }
        return extractSignerSha256Set(info)
    }

    fun getInstalledVersionCode(context: Context): Long {
        val pm = context.packageManager
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(context.packageName, 0)
        }
        return info.longVersionCode
    }

    fun verifyDownloadedApk(
        context: Context,
        apkFile: File,
        expectedPackageName: String,
        expectedSha256: String?
    ): ApkVerificationResult {
        if (!apkFile.exists() || apkFile.length() == 0L) {
            return ApkVerificationResult.Rejected("下載檔案不存在或為空")
        }
        val actualSha256 = computeSha256Hex(apkFile)
        val pm = context.packageManager
        val archiveInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageArchiveInfo(
                apkFile.absolutePath,
                PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())
            )
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageArchiveInfo(apkFile.absolutePath, PackageManager.GET_SIGNING_CERTIFICATES)
        } ?: return ApkVerificationResult.Rejected("下載檔不是有效的 Android APK")

        val installedVer = getInstalledVersionCode(context)
        val installedSigners = getInstalledSignerFingerprints(context)
        val apkSigners = extractSignerSha256Set(archiveInfo)
        val apkMinSdk = archiveInfo.applicationInfo?.minSdkVersion ?: 29

        return verifyPureMetadata(
            expectedPackageName = expectedPackageName,
            installedVersionCode = installedVer,
            installedSignerFingerprints = installedSigners,
            deviceSdkInt = Build.VERSION.SDK_INT,
            apkPackageName = archiveInfo.packageName,
            apkVersionCode = archiveInfo.longVersionCode,
            apkVersionName = archiveInfo.versionName,
            apkMinSdk = apkMinSdk,
            apkSignerFingerprints = apkSigners,
            expectedSha256 = expectedSha256,
            actualSha256 = actualSha256
        )
    }

    private fun extractSignerSha256Set(info: PackageInfo): Set<String> {
        val signingInfo = info.signingInfo ?: return emptySet()
        val sigs = if (signingInfo.hasMultipleSigners()) {
            signingInfo.apkContentsSigners
        } else {
            signingInfo.signingCertificateHistory
        } ?: return emptySet()

        val md = MessageDigest.getInstance("SHA-256")
        return sigs.map { sig ->
            md.reset()
            md.digest(sig.toByteArray()).joinToString(":") { "%02X".format(it) }
        }.toSet()
    }
}
