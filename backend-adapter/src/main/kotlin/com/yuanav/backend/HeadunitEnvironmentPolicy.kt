/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.backend

/**
 * Pure policy & capability classification for YuaNav Headunit navigation environments (P0 Section 5).
 *
 * Strictly distinguishes:
 * - API 29 AOSP (No GMS, No Maps, No AA)
 * - GMS + Maps without AA
 * - GMS + Maps + AA without an external AA Self-Mode receiver (Open Headunit)
 * - GMS + Maps + AA + Open Headunit (Route D Local Self-Mode ready, with honest AA version caveats)
 * - WebView compatibility (e.g. Android 10 factory Chromium 74 incompatibility)
 * - Hardware H.264/HEVC MediaCodec availability
 */
object HeadunitEnvironmentPolicy {

    const val PKG_GMS = "com.google.android.gms"
    const val PKG_GOOGLE_MAPS = "com.google.android.apps.maps"
    const val PKG_ANDROID_AUTO = "com.google.android.projection.gearhead"
    const val PKG_OPEN_HEADUNIT = "com.andrerinas.headunitrevived"

    const val MIN_MODERN_WEBVIEW_MAJOR = 100

    enum class EnvironmentTier {
        NO_GMS_NO_MAPS,
        GMS_MAPS_NO_AA,
        GMS_MAPS_AA_NO_RECEIVER,
        GMS_MAPS_AA_SELF_MODE_READY
    }

    enum class AaSelfModeLaunchPath {
        UNAVAILABLE,
        /** Android 11+ with AA < 17.4: Open Headunit legacy loopback trigger (127.0.0.1:5288). */
        LEGACY_LOOPBACK_5288,
        /** Android 10 with AA < 16.4: legacy loopback trigger (127.0.0.1:5288). */
        LEGACY_API29_PRE_16_4,
        /**
         * Android 10 with AA >= 16.4 OR any Android with AA >= 17.4:
         * Google blocks automatic loopback wireless startup; user must manually start
         * Android Auto Headunit Server (127.0.0.1:5277) in AA Developer Settings.
         */
        HEADUNIT_SERVER_LOOPBACK_5277
    }

    enum class WebViewCompatibility {
        MODERN_SUPPORTED,
        LEGACY_UNSUPPORTED,
        UNKNOWN
    }

    enum class RecommendedNavRoute {
        /** Route D: Local on-device AA Self-Mode via external Open Headunit + local Google Maps GPS. */
        ROUTE_D_LOCAL_AA_SELF_MODE,
        /** Route F1: Original Google Maps split-screen / adjacent companion. */
        ROUTE_F1_SPLIT_SCREEN_MAPS,
        /** Direct official Google Maps Intent handoff fallback. */
        NATIVE_MAPS_HANDOFF,
        /** No Google Maps / GMS present; show honest setup diagnostics. */
        SETUP_GUIDANCE_ONLY
    }

    data class EnvironmentSnapshot(
        val androidSdkInt: Int,
        val abiList: List<String>,
        val gmsInstalled: Boolean,
        val gmsVersion: String?,
        val mapsInstalled: Boolean,
        val mapsVersion: String?,
        val androidAutoInstalled: Boolean,
        val androidAutoVersion: String?,
        val openHeadunitInstalled: Boolean,
        val openHeadunitVersion: String?,
        val webViewPackage: String?,
        val webViewVersion: String?,
        val hardwareH264Decoders: List<String>,
        val hardwareHevcDecoders: List<String>,
        val multiWindowSupported: Boolean,
        val overlayPermissionGranted: Boolean
    )

    data class EnvironmentEvaluation(
        val tier: EnvironmentTier,
        val aaLaunchPath: AaSelfModeLaunchPath,
        val webViewCompatibility: WebViewCompatibility,
        val recommendedRoute: RecommendedNavRoute,
        val requiresManualHeadunitServerAfterReboot: Boolean,
        val hardwareVideoDecodeReady: Boolean,
        val diagnosticNotes: List<String>,
        val aaExperimentalAvailable: Boolean = false
    )

    fun parseMajorMinor(versionName: String?): Pair<Int, Int>? {
        if (versionName.isNullOrBlank()) return null
        val m = Regex("""(\d+)\.(\d+)""").find(versionName.trim()) ?: return null
        val major = m.groupValues[1].toIntOrNull() ?: return null
        val minor = m.groupValues[2].toIntOrNull() ?: return null
        return major to minor
    }

    fun parseWebViewMajor(versionName: String?): Int? {
        if (versionName.isNullOrBlank()) return null
        return Regex("""^(\d+)""").find(versionName.trim())?.groupValues?.getOrNull(1)?.toIntOrNull()
    }

    fun evaluateAaSelfModePath(sdkInt: Int, aaInstalled: Boolean, aaVersion: String?): AaSelfModeLaunchPath {
        if (!aaInstalled) return AaSelfModeLaunchPath.UNAVAILABLE
        val ver = parseMajorMinor(aaVersion) ?: return AaSelfModeLaunchPath.HEADUNIT_SERVER_LOOPBACK_5277
        val (major, minor) = ver
        if (major > 17 || (major == 17 && minor >= 4)) {
            return AaSelfModeLaunchPath.HEADUNIT_SERVER_LOOPBACK_5277
        }
        if (sdkInt <= 29) {
            return if (major > 16 || (major == 16 && minor >= 4)) {
                AaSelfModeLaunchPath.HEADUNIT_SERVER_LOOPBACK_5277
            } else {
                AaSelfModeLaunchPath.LEGACY_API29_PRE_16_4
            }
        }
        return AaSelfModeLaunchPath.LEGACY_LOOPBACK_5288
    }

    fun evaluateWebView(versionName: String?): WebViewCompatibility {
        val major = parseWebViewMajor(versionName) ?: return WebViewCompatibility.UNKNOWN
        return if (major >= MIN_MODERN_WEBVIEW_MAJOR) {
            WebViewCompatibility.MODERN_SUPPORTED
        } else {
            WebViewCompatibility.LEGACY_UNSUPPORTED
        }
    }

    fun isSoftwareCodecName(codecName: String): Boolean {
        val lower = codecName.lowercase()
        return lower.startsWith("omx.google.") ||
            lower.startsWith("c2.android.") ||
            lower.contains(".sw.") ||
            lower.contains("ffmpeg")
    }

    fun evaluate(snapshot: EnvironmentSnapshot): EnvironmentEvaluation {
        val notes = mutableListOf<String>()

        val tier = when {
            !snapshot.gmsInstalled || !snapshot.mapsInstalled -> EnvironmentTier.NO_GMS_NO_MAPS
            !snapshot.androidAutoInstalled -> EnvironmentTier.GMS_MAPS_NO_AA
            !snapshot.openHeadunitInstalled -> EnvironmentTier.GMS_MAPS_AA_NO_RECEIVER
            else -> EnvironmentTier.GMS_MAPS_AA_SELF_MODE_READY
        }

        val aaPath = evaluateAaSelfModePath(
            sdkInt = snapshot.androidSdkInt,
            aaInstalled = snapshot.androidAutoInstalled,
            aaVersion = snapshot.androidAutoVersion
        )
        val webCompat = evaluateWebView(snapshot.webViewVersion)
        val hwDecodeReady = snapshot.hardwareH264Decoders.isNotEmpty() || snapshot.hardwareHevcDecoders.isNotEmpty()
        val requiresManualServer = aaPath == AaSelfModeLaunchPath.HEADUNIT_SERVER_LOOPBACK_5277

        val aaExperimentalAvailable = tier == EnvironmentTier.GMS_MAPS_AA_SELF_MODE_READY

        // v0.1.0-alpha.6 Maps-First: Primary recommendation NEVER depends on AA or Open Headunit!
        // As long as native Google Maps (and GMS) is installed, recommend Split-Screen Maps first.
        val route = when (tier) {
            EnvironmentTier.GMS_MAPS_AA_SELF_MODE_READY,
            EnvironmentTier.GMS_MAPS_AA_NO_RECEIVER,
            EnvironmentTier.GMS_MAPS_NO_AA ->
                if (snapshot.multiWindowSupported) RecommendedNavRoute.ROUTE_F1_SPLIT_SCREEN_MAPS
                else RecommendedNavRoute.NATIVE_MAPS_HANDOFF
            EnvironmentTier.NO_GMS_NO_MAPS -> RecommendedNavRoute.SETUP_GUIDANCE_ONLY
        }

        if (!snapshot.gmsInstalled) {
            notes += "未偵測到 GMS (com.google.android.gms)：無法啟動原版 Google Maps。"
        }
        if (!snapshot.mapsInstalled) {
            notes += "未偵測到原版 Google Maps：請由合法官方來源安裝，YuaNav 不靜默安裝或打包專有 APK。"
        }
        if (snapshot.gmsInstalled && snapshot.mapsInstalled) {
            notes += if (snapshot.multiWindowSupported) {
                "主線就緒：原版 Google Maps 分割畫面導航可用（無須 AA、Open Headunit 或開發娛樂主機）。"
            } else {
                "此裝置不支援系統多視窗分割：將安全降級為原版 Google Maps 全螢幕導航 + 選用備援懸浮卡。"
            }
        }
        if (aaExperimentalAvailable && requiresManualServer) {
            notes += "選用實驗 AA 模式提醒：Android ${snapshot.androidSdkInt} / AA ${snapshot.androidAutoVersion ?: "unknown"} 需手動於 AA 開發人員設定開啟 Headunit Server (127.0.0.1:5277)。"
        }
        if (webCompat == WebViewCompatibility.LEGACY_UNSUPPORTED) {
            notes += "系統 WebView (${snapshot.webViewVersion}) 版本過舊（< Chromium $MIN_MODERN_WEBVIEW_MAJOR），僅影響選用網頁預覽，不影響原版 Google Maps。"
        }

        return EnvironmentEvaluation(
            tier = tier,
            aaLaunchPath = aaPath,
            webViewCompatibility = webCompat,
            recommendedRoute = route,
            requiresManualHeadunitServerAfterReboot = requiresManualServer,
            hardwareVideoDecodeReady = hwDecodeReady,
            diagnosticNotes = notes,
            aaExperimentalAvailable = aaExperimentalAvailable
        )
    }
}
