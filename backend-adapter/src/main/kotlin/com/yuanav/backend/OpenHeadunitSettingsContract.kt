/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.backend

import org.json.JSONObject

/**
 * Strongly-typed, strictly allowlisted contract for Open Headunit's official public
 * `AutomationReceiver` configuration & live control surface (`dedd4b1eda79`, GNU AGPL-3.0).
 *
 * Security & Honesty Guarantees:
 * - Zero credential keys (`hotspot-password`, `hotspot-ssid`, `auto-start-bt-macs`, `static-bssid`, etc.)
 * - Zero privilege/unsafe keys (`navigation-update-share-packages`, `insecure-aa-rfcomm-listener`,
 *   `auto-kill-oem-apps`, `debug-*`).
 * - Strictly validates value ranges before constructing `open-headunit-settings` v1 JSON.
 * - Explicitly distinguishes AA Logical DPI Scaling (which scales Google Maps road names AND
 *   AA UI chrome together while reducing dp viewport) from independent road-label-only scaling.
 */
object OpenHeadunitSettingsContract {
    const val SETTINGS_FORMAT = "open-headunit-settings"
    const val SETTINGS_VERSION = 1

    // Control actions (no external-config switch needed)
    const val ACTION_SET_NIGHT_MODE = "${OpenHeadunitNavContract.ACTION_PREFIX}.ACTION_SET_NIGHT_MODE"
    const val ACTION_RESTART_AUDIO = "${OpenHeadunitNavContract.ACTION_PREFIX}.ACTION_RESTART_AUDIO"
    const val ACTION_REFRESH_SENSORS = "${OpenHeadunitNavContract.ACTION_PREFIX}.ACTION_REFRESH_SENSORS"

    // Configuration actions (require user opt-in "Allow external configuration" in Open Headunit)
    const val ACTION_GET_SETTINGS = "${OpenHeadunitNavContract.ACTION_PREFIX}.ACTION_GET_SETTINGS"
    const val ACTION_SET_SETTINGS = "${OpenHeadunitNavContract.ACTION_PREFIX}.ACTION_SET_SETTINGS"
    const val ACTION_RESET_SETTINGS = "${OpenHeadunitNavContract.ACTION_PREFIX}.ACTION_RESET_SETTINGS"

    const val EXTRA_JSON = "json"
    const val EXTRA_STATE = "state"

    // Exact verified Open Headunit SettingsBackupManager keys (safe driving subset ONLY)
    const val KEY_RESOLUTION_ID = "resolutionId"
    const val KEY_DPI_PIXEL_DENSITY = "dpi-pixel-density"
    const val KEY_DPI_FLOOR_OVERRIDE = "dpi-floor-override"
    const val KEY_VIDEO_FIT_MODE = "video-fit-mode"
    const val KEY_FULLSCREEN_MODE = "fullscreen-mode"
    const val KEY_HIDE_CLOCK = "hide-clock"
    const val KEY_HIDE_BATTERY_LEVEL = "hide-battery-level"
    const val KEY_HIDE_PHONE_SIGNAL = "hide-phone-signal"
    const val KEY_FPS_LIMIT = "fps-limit"
    const val KEY_VIDEO_CODEC = "video-codec"
    const val KEY_FORCE_SOFTWARE_DECODING = "force-software-decoding"
    const val KEY_SHOW_FPS_COUNTER = "show-fps-counter"
    const val KEY_AUTO_START_SELF_MODE = "auto-start-self-mode"
    const val KEY_REOPEN_ON_RECONNECTION = "reopen-on-reconnection"
    const val KEY_ENABLE_AUDIO_SINK = "enable-audio-sink"
    const val KEY_MAPS_AUDIO_ONLY = "maps-audio-only"
    const val KEY_USE_HEAD_UNIT_MIC = "use-head-unit-microphone"
    const val KEY_STATIC_AUDIO_FOCUS = "static-audio-focus"
    const val KEY_USE_AAC_AUDIO = "use-aac-audio"
    const val KEY_NIGHT_MODE = "night-mode"
    const val KEY_RIGHT_HAND_DRIVE = "right-hand-drive"

    // Verified upstream HUIG landscape floor (AnnouncedDensityPolicy.kt)
    const val HUIG_MIN_WIDTH_DP = 748
    const val HUIG_MIN_HEIGHT_DP = 450
    const val MIN_SAFE_DPI = 80
    const val MAX_SAFE_DPI = 480

    val SAFE_ALLOWED_KEYS: Set<String> = setOf(
        KEY_RESOLUTION_ID,
        KEY_DPI_PIXEL_DENSITY,
        KEY_DPI_FLOOR_OVERRIDE,
        KEY_VIDEO_FIT_MODE,
        KEY_FULLSCREEN_MODE,
        KEY_HIDE_CLOCK,
        KEY_HIDE_BATTERY_LEVEL,
        KEY_HIDE_PHONE_SIGNAL,
        KEY_FPS_LIMIT,
        KEY_VIDEO_CODEC,
        KEY_FORCE_SOFTWARE_DECODING,
        KEY_SHOW_FPS_COUNTER,
        KEY_AUTO_START_SELF_MODE,
        KEY_REOPEN_ON_RECONNECTION,
        KEY_ENABLE_AUDIO_SINK,
        KEY_MAPS_AUDIO_ONLY,
        KEY_USE_HEAD_UNIT_MIC,
        KEY_STATIC_AUDIO_FOCUS,
        KEY_USE_AAC_AUDIO,
        KEY_NIGHT_MODE,
        KEY_RIGHT_HAND_DRIVE
    )

    val RESTART_REQUIRED_KEYS: Set<String> = setOf(
        KEY_RESOLUTION_ID,
        KEY_DPI_PIXEL_DENSITY,
        KEY_DPI_FLOOR_OVERRIDE,
        KEY_VIDEO_FIT_MODE,
        KEY_HIDE_CLOCK,
        KEY_HIDE_BATTERY_LEVEL,
        KEY_HIDE_PHONE_SIGNAL,
        KEY_FPS_LIMIT,
        KEY_VIDEO_CODEC,
        KEY_FORCE_SOFTWARE_DECODING,
        KEY_ENABLE_AUDIO_SINK,
        KEY_MAPS_AUDIO_ONLY,
        KEY_USE_HEAD_UNIT_MIC,
        KEY_STATIC_AUDIO_FOCUS,
        KEY_USE_AAC_AUDIO
    )

    enum class AaResolution(val id: Int, val label: String, val widthPx: Int, val heightPx: Int) {
        AUTO(0, "Auto", 1280, 720),
        P480(1, "480p (800×480)", 800, 480),
        P720(2, "720p (1280×720)", 1280, 720),
        P1080(3, "1080p (1920×1080)", 1920, 1080),
        P1440(4, "1440p (2560×1440)", 2560, 1440);

        companion object {
            fun fromId(id: Int): AaResolution = entries.firstOrNull { it.id == id } ?: AUTO
        }
    }

    enum class AaVideoFitMode(val value: Int, val label: String) {
        FILL(0, "Fill"),
        CONTAIN(1, "Contain"),
        COVER(2, "Cover");

        companion object {
            fun fromValue(v: Int): AaVideoFitMode = entries.firstOrNull { it.value == v } ?: FILL
        }
    }

    enum class AaFullscreenMode(val value: Int, val label: String) {
        NONE(0, "Windowed / Split-Friendly"),
        IMMERSIVE(1, "Immersive Fullscreen"),
        STATUS_ONLY(2, "Status Bar Only"),
        IMMERSIVE_WITH_NOTCH(3, "Immersive + Cutout");

        companion object {
            fun fromValue(v: Int): AaFullscreenMode = entries.firstOrNull { it.value == v } ?: IMMERSIVE
        }
    }

    enum class AaVideoCodec(val settingsValue: String, val label: String) {
        AUTO("Auto", "Auto"),
        H264("H.264", "H.264 / AVC"),
        H265("H.265", "H.265 / HEVC");

        companion object {
            fun fromValue(v: String?): AaVideoCodec =
                entries.firstOrNull { it.settingsValue.equals(v, ignoreCase = true) } ?: AUTO
        }
    }

    enum class AaNightMode(val value: Int, val liveStateString: String, val label: String) {
        AUTO(0, "auto", "Auto"),
        DAY(1, "day", "Day"),
        NIGHT(2, "night", "Night"),
        SYSTEM(8, "auto", "Follow System");

        companion object {
            fun fromValue(v: Int): AaNightMode = entries.firstOrNull { it.value == v } ?: AUTO
        }
    }

    /**
     * Target AA Logical Display Scale presets (P0-B).
     * NOTE: Scales ALL AA rendering together (Google Maps road labels + AA UI cards), reducing
     * visible dp canvas proportionally. NOT independent road-label-only scaling!
     */
    enum class AaDisplayScalePreset(val targetPercent: Int, val label: String) {
        STANDARD_100(100, "100% (Standard)"),
        LARGE_150(150, "150% (Larger Labels & AA UI)"),
        EXTRA_LARGE_200(200, "200% (Max Zoomed AA UI — Floor Override)");

        companion object {
            fun fromName(name: String?): AaDisplayScalePreset =
                entries.firstOrNull { it.name == name } ?: LARGE_150
        }
    }

    data class DpiScalePlan(
        val resolution: AaResolution,
        val requestedDpi: Int,
        val requiresFloorOverride: Boolean,
        val estimatedCanvasWidthDp: Int,
        val estimatedCanvasHeightDp: Int,
        val huigMaxDpi: Int
    )

    data class OpenHeadunitConfig(
        val resolution: AaResolution = AaResolution.P720,
        val dpiPixelDensity: Int = 240,
        val dpiFloorOverride: Boolean = false,
        val videoFitMode: AaVideoFitMode = AaVideoFitMode.CONTAIN,
        val fullscreenMode: AaFullscreenMode = AaFullscreenMode.NONE,
        val hideChromeStatusIcons: Boolean = true,
        val fpsLimit: Int = 30,
        val videoCodec: AaVideoCodec = AaVideoCodec.H264,
        val forceSoftwareDecoding: Boolean = false,
        val showFpsCounter: Boolean = false,
        val autoStartSelfMode: Boolean = false,
        val reopenOnReconnection: Boolean = true,
        val mapsAudioOnly: Boolean = true,
        val enableAudioSink: Boolean = true,
        val useHeadUnitMic: Boolean = true,
        val staticAudioFocus: Boolean = false,
        val useAacAudio: Boolean = false,
        val nightMode: AaNightMode = AaNightMode.AUTO,
        val rightHandDrive: Boolean = false
    )

    data class QueryStateReply(
        val ok: Boolean,
        val versionName: String?,
        val versionCode: Int?,
        val commit: String?,
        val flavor: String?,
        val connected: Boolean,
        val state: String?,
        val error: String?
    )

    data class GetSettingsReply(
        val ok: Boolean,
        val externalConfigEnabled: Boolean,
        val config: OpenHeadunitConfig?,
        val error: String?
    )

    data class SetSettingsReply(
        val ok: Boolean,
        val externalConfigEnabled: Boolean,
        val importedKeys: Int,
        val skippedKeys: Int,
        val restartNeeded: Boolean,
        val error: String?
    )

    /**
     * Computes exact AAP negotiated `dpi-pixel-density` and HUIG floor status for a target
     * display scale preset (100% / 150% / 200%) at a given AA resolution.
     */
    fun computeDpiScalePlan(
        resolution: AaResolution,
        preset: AaDisplayScalePreset
    ): DpiScalePlan {
        val w = resolution.widthPx
        val h = resolution.heightPx
        val huigMax = minOf(w * 160 / HUIG_MIN_WIDTH_DP, h * 160 / HUIG_MIN_HEIGHT_DP)
        // Baseline 100% logical density (~1280x720 dp baseline on 720p/1080p)
        val base100Dpi = when (resolution) {
            AaResolution.P480 -> 160
            AaResolution.AUTO, AaResolution.P720 -> 160
            AaResolution.P1080 -> 240
            AaResolution.P1440 -> 320
        }
        val targetDpi = when (preset) {
            AaDisplayScalePreset.STANDARD_100 -> if (resolution == AaResolution.AUTO) 0 else base100Dpi
            AaDisplayScalePreset.LARGE_150 -> ((base100Dpi * 150) / 100).coerceIn(MIN_SAFE_DPI, MAX_SAFE_DPI)
            AaDisplayScalePreset.EXTRA_LARGE_200 -> ((base100Dpi * 200) / 100).coerceIn(MIN_SAFE_DPI, MAX_SAFE_DPI)
        }
        val effectiveDpi = if (targetDpi == 0) base100Dpi else targetDpi
        val requiresOverride = targetDpi > huigMax
        val canvasW = (w * (160f / effectiveDpi)).toInt()
        val canvasH = (h * (160f / effectiveDpi)).toInt()
        return DpiScalePlan(
            resolution = resolution,
            requestedDpi = targetDpi,
            requiresFloorOverride = requiresOverride,
            estimatedCanvasWidthDp = canvasW,
            estimatedCanvasHeightDp = canvasH,
            huigMaxDpi = huigMax
        )
    }

    /**
     * Builds an Open Headunit v1 settings JSON payload strictly constrained to [SAFE_ALLOWED_KEYS]
     * with range validation.
     */
    fun buildSetSettingsJson(config: OpenHeadunitConfig): String {
        val safeDpi = if (config.dpiPixelDensity == 0) 0 else config.dpiPixelDensity.coerceIn(MIN_SAFE_DPI, MAX_SAFE_DPI)
        val safeFps = if (config.fpsLimit <= 30) 30 else 60
        val settingsObj = JSONObject()
            .put(KEY_RESOLUTION_ID, config.resolution.id)
            .put(KEY_DPI_PIXEL_DENSITY, safeDpi)
            .put(KEY_DPI_FLOOR_OVERRIDE, config.dpiFloorOverride)
            .put(KEY_VIDEO_FIT_MODE, config.videoFitMode.value)
            .put(KEY_FULLSCREEN_MODE, config.fullscreenMode.value)
            .put(KEY_HIDE_CLOCK, config.hideChromeStatusIcons)
            .put(KEY_HIDE_BATTERY_LEVEL, config.hideChromeStatusIcons)
            .put(KEY_HIDE_PHONE_SIGNAL, config.hideChromeStatusIcons)
            .put(KEY_FPS_LIMIT, safeFps)
            .put(KEY_VIDEO_CODEC, config.videoCodec.settingsValue)
            .put(KEY_FORCE_SOFTWARE_DECODING, config.forceSoftwareDecoding)
            .put(KEY_SHOW_FPS_COUNTER, config.showFpsCounter)
            .put(KEY_AUTO_START_SELF_MODE, config.autoStartSelfMode)
            .put(KEY_REOPEN_ON_RECONNECTION, config.reopenOnReconnection)
            .put(KEY_ENABLE_AUDIO_SINK, config.enableAudioSink)
            .put(KEY_MAPS_AUDIO_ONLY, config.mapsAudioOnly)
            .put(KEY_USE_HEAD_UNIT_MIC, config.useHeadUnitMic)
            .put(KEY_STATIC_AUDIO_FOCUS, config.staticAudioFocus)
            .put(KEY_USE_AAC_AUDIO, config.useAacAudio)
            .put(KEY_NIGHT_MODE, config.nightMode.value)
            .put(KEY_RIGHT_HAND_DRIVE, config.rightHandDrive)

        return JSONObject()
            .put("format", SETTINGS_FORMAT)
            .put("version", SETTINGS_VERSION)
            .put("settings", settingsObj)
            .toString()
    }

    /**
     * Validates that a JSON payload touches ONLY [SAFE_ALLOWED_KEYS] (never credentials or debug keys).
     */
    fun isPayloadStrictlyAllowlisted(json: String): Boolean {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return false
        if (root.optString("format") != SETTINGS_FORMAT) return false
        val settings = root.optJSONObject("settings") ?: return false
        val keys = settings.keys()
        while (keys.hasNext()) {
            if (keys.next() !in SAFE_ALLOWED_KEYS) return false
        }
        return true
    }

    fun parseQueryStateReply(rawJson: String?): QueryStateReply {
        if (rawJson.isNullOrBlank()) {
            return QueryStateReply(false, null, null, null, null, false, null, "No response from Open Headunit")
        }
        return runCatching {
            val obj = JSONObject(rawJson)
            QueryStateReply(
                ok = obj.optBoolean("ok", false),
                versionName = obj.optString("versionName", "").ifBlank { null },
                versionCode = if (obj.has("versionCode")) obj.optInt("versionCode") else null,
                commit = obj.optString("commit", "").ifBlank { null },
                flavor = obj.optString("flavor", "").ifBlank { null },
                connected = obj.optBoolean("connected", false),
                state = obj.optString("state", "").ifBlank { null },
                error = obj.optString("error", "").ifBlank { null }
            )
        }.getOrElse {
            QueryStateReply(false, null, null, null, null, false, null, "Invalid JSON reply")
        }
    }

    fun parseGetSettingsReply(rawJson: String?): GetSettingsReply {
        if (rawJson.isNullOrBlank()) {
            return GetSettingsReply(false, false, null, "No response from Open Headunit")
        }
        return runCatching {
            val root = JSONObject(rawJson)
            val ok = root.optBoolean("ok", false)
            val err = root.optString("error", "").ifBlank { null }
            if (!ok) {
                val blocked = err?.contains("external configuration", ignoreCase = true) == true ||
                    err?.contains("refused", ignoreCase = true) == true ||
                    err?.contains("disabled", ignoreCase = true) == true
                return GetSettingsReply(false, !blocked, null, err ?: "Refused by Open Headunit")
            }
            val exported = root.optJSONObject("settings")
            val s = exported?.optJSONObject("settings") ?: JSONObject()
            val cfg = OpenHeadunitConfig(
                resolution = AaResolution.fromId(s.optInt(KEY_RESOLUTION_ID, 0)),
                dpiPixelDensity = s.optInt(KEY_DPI_PIXEL_DENSITY, 0),
                dpiFloorOverride = s.optBoolean(KEY_DPI_FLOOR_OVERRIDE, false),
                videoFitMode = AaVideoFitMode.fromValue(s.optInt(KEY_VIDEO_FIT_MODE, 0)),
                fullscreenMode = AaFullscreenMode.fromValue(s.optInt(KEY_FULLSCREEN_MODE, 1)),
                hideChromeStatusIcons = s.optBoolean(KEY_HIDE_CLOCK, false) ||
                    s.optBoolean(KEY_HIDE_BATTERY_LEVEL, false),
                fpsLimit = if (s.optInt(KEY_FPS_LIMIT, 60) <= 30) 30 else 60,
                videoCodec = AaVideoCodec.fromValue(s.optString(KEY_VIDEO_CODEC, "Auto")),
                forceSoftwareDecoding = s.optBoolean(KEY_FORCE_SOFTWARE_DECODING, false),
                showFpsCounter = s.optBoolean(KEY_SHOW_FPS_COUNTER, false),
                autoStartSelfMode = s.optBoolean(KEY_AUTO_START_SELF_MODE, false),
                reopenOnReconnection = s.optBoolean(KEY_REOPEN_ON_RECONNECTION, true),
                mapsAudioOnly = s.optBoolean(KEY_MAPS_AUDIO_ONLY, false),
                enableAudioSink = s.optBoolean(KEY_ENABLE_AUDIO_SINK, true),
                useHeadUnitMic = s.optBoolean(KEY_USE_HEAD_UNIT_MIC, true),
                staticAudioFocus = s.optBoolean(KEY_STATIC_AUDIO_FOCUS, false),
                useAacAudio = s.optBoolean(KEY_USE_AAC_AUDIO, false),
                nightMode = AaNightMode.fromValue(s.optInt(KEY_NIGHT_MODE, 0)),
                rightHandDrive = s.optBoolean(KEY_RIGHT_HAND_DRIVE, false)
            )
            GetSettingsReply(true, true, cfg, null)
        }.getOrElse {
            GetSettingsReply(false, false, null, "Failed to parse settings reply")
        }
    }

    fun parseSetSettingsReply(rawJson: String?): SetSettingsReply {
        if (rawJson.isNullOrBlank()) {
            return SetSettingsReply(false, false, 0, 0, false, "No response from Open Headunit")
        }
        return runCatching {
            val root = JSONObject(rawJson)
            val ok = root.optBoolean("ok", false)
            val err = root.optString("error", "").ifBlank { null }
            val blocked = !ok && (err?.contains("external configuration", ignoreCase = true) == true ||
                err?.contains("refused", ignoreCase = true) == true)
            SetSettingsReply(
                ok = ok,
                externalConfigEnabled = !blocked,
                importedKeys = root.optInt("imported", 0),
                skippedKeys = root.optInt("skipped", 0),
                restartNeeded = root.optBoolean("restartNeeded", false),
                error = err
            )
        }.getOrElse {
            SetSettingsReply(false, false, 0, 0, false, "Failed to parse set-settings reply")
        }
    }
}
