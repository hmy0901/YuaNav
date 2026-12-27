/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.headunit

import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaCodecList
import android.os.Build
import android.provider.Settings
import android.webkit.WebView
import com.yuanav.backend.HeadunitEnvironmentPolicy

/**
 * Runtime Android environment capability inspector for YuaNav Headunit.
 * Uses ONLY public Android SDK APIs — ZERO hidden APIs, ZERO Root, ZERO ADB.
 */
object HeadunitEnvironmentInspector {

    fun inspect(context: Context): Pair<HeadunitEnvironmentPolicy.EnvironmentSnapshot, HeadunitEnvironmentPolicy.EnvironmentEvaluation> {
        val pm = context.packageManager

        val gmsVer = queryPackageVersion(pm, HeadunitEnvironmentPolicy.PKG_GMS)
        val mapsVer = queryPackageVersion(pm, HeadunitEnvironmentPolicy.PKG_GOOGLE_MAPS)
        val aaVer = queryPackageVersion(pm, HeadunitEnvironmentPolicy.PKG_ANDROID_AUTO)
        val ohuVer = queryPackageVersion(pm, HeadunitEnvironmentPolicy.PKG_OPEN_HEADUNIT)

        val webPkgInfo = try {
            WebView.getCurrentWebViewPackage()
        } catch (_: Throwable) {
            null
        }

        val (hwH264, hwHevc) = queryHardwareVideoDecoders()
        val multiWindowSupported = try {
            pm.hasSystemFeature(PackageManager.FEATURE_ACTIVITIES_ON_SECONDARY_DISPLAYS) ||
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.N
        } catch (_: Throwable) {
            true
        }

        val snapshot = HeadunitEnvironmentPolicy.EnvironmentSnapshot(
            androidSdkInt = Build.VERSION.SDK_INT,
            abiList = Build.SUPPORTED_ABIS?.toList().orEmpty(),
            gmsInstalled = gmsVer != null,
            gmsVersion = gmsVer,
            mapsInstalled = mapsVer != null,
            mapsVersion = mapsVer,
            androidAutoInstalled = aaVer != null,
            androidAutoVersion = aaVer,
            openHeadunitInstalled = ohuVer != null,
            openHeadunitVersion = ohuVer,
            webViewPackage = webPkgInfo?.packageName,
            webViewVersion = webPkgInfo?.versionName,
            hardwareH264Decoders = hwH264,
            hardwareHevcDecoders = hwHevc,
            multiWindowSupported = multiWindowSupported,
            overlayPermissionGranted = try {
                Settings.canDrawOverlays(context)
            } catch (_: Throwable) {
                false
            }
        )
        return snapshot to HeadunitEnvironmentPolicy.evaluate(snapshot)
    }

    private fun queryPackageVersion(pm: PackageManager, pkg: String): String? {
        return try {
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(pkg, 0)
            }
            info.versionName ?: info.longVersionCode.toString()
        } catch (_: Throwable) {
            null
        }
    }

    private fun queryHardwareVideoDecoders(): Pair<List<String>, List<String>> {
        val h264 = mutableListOf<String>()
        val hevc = mutableListOf<String>()
        try {
            val list = MediaCodecList(MediaCodecList.REGULAR_CODECS)
            for (info in list.codecInfos) {
                if (info.isEncoder) continue
                val isHw = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    info.isHardwareAccelerated
                } else {
                    !HeadunitEnvironmentPolicy.isSoftwareCodecName(info.name)
                }
                if (!isHw || HeadunitEnvironmentPolicy.isSoftwareCodecName(info.name)) continue
                for (type in info.supportedTypes) {
                    when (type.lowercase()) {
                        "video/avc" -> h264 += info.name
                        "video/hevc" -> hevc += info.name
                    }
                }
            }
        } catch (_: Throwable) {
            // Robolectric or headless environments without MediaCodecList implementation
        }
        return h264.distinct() to hevc.distinct()
    }
}
