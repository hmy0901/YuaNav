/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.ui

import android.content.Context
import android.content.res.Configuration
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import java.util.Locale

enum class AppLanguageOption(val tag: String) {
    FOLLOW_SYSTEM(""),
    ZH_TW("zh-TW"),
    ZH_CN("zh-CN"),
    ENGLISH("en");

    companion object {
        fun fromTag(tag: String?): AppLanguageOption = when (tag?.trim()?.lowercase()) {
            "zh-tw", "zh-hant", "zh-hant-tw" -> ZH_TW
            "zh-cn", "zh-hans", "zh-hans-cn" -> ZH_CN
            "en", "en-us", "en-gb" -> ENGLISH
            else -> FOLLOW_SYSTEM
        }
    }
}

enum class AppThemeOption(val nightMode: Int) {
    FOLLOW_SYSTEM(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM),
    LIGHT(AppCompatDelegate.MODE_NIGHT_NO),
    DARK(AppCompatDelegate.MODE_NIGHT_YES);

    companion object {
        fun fromName(name: String?): AppThemeOption =
            entries.firstOrNull { it.name == name } ?: FOLLOW_SYSTEM
    }
}

enum class UiFontScaleOption(val multiplier: Float, val percent: Int) {
    STANDARD(1.0f, 100),
    LARGE(1.25f, 125),
    EXTRA_LARGE(1.50f, 150),
    SUPER_LARGE(2.00f, 200);

    companion object {
        fun fromName(name: String?): UiFontScaleOption =
            entries.firstOrNull { it.name == name } ?: STANDARD
    }
}

enum class HeadunitLayoutOption(val mapWeightPercent: Float, val label: String) {
    SPLIT_50_50(0.50f, "50 / 50"),
    SPLIT_60_40(0.60f, "60 / 40"),
    SPLIT_65_35(0.65f, "65 / 35"),
    SPLIT_70_30(0.70f, "70 / 30"),
    FULLSCREEN_MAP(1.00f, "100%");

    companion object {
        fun fromName(name: String?): HeadunitLayoutOption =
            entries.firstOrNull { it.name == name } ?: SPLIT_65_35
    }
}

/**
 * Maximum upcoming maneuvers displayed in the right-side adaptive guidance panel (T03).
 * - [AUTO]: dynamically adapts up to 3 maneuvers based on authentic data and window budget.
 * - [ONE]: strictly shows 1st maneuver only (2nd & 3rd hidden).
 * - [TWO]: caps display at up to 2 maneuvers (3rd hidden).
 * - [THREE]: caps display at up to 3 maneuvers while still honoring data authenticity & height budget.
 */
enum class FollowTurnDisplayLimit(val maxManeuvers: Int) {
    AUTO(3),
    ONE(1),
    TWO(2),
    THREE(3);

    companion object {
        fun fromName(name: String?): FollowTurnDisplayLimit =
            entries.firstOrNull { it.name == name } ?: AUTO
    }
}

data class Alpha6MigrationResult(
    val ranMigration: Boolean,
    val migratedFromAaDefaultToMaps: Boolean,
    val previousSchemaVersion: Int,
    val currentSchemaVersion: Int
)

/**
 * Persists per-app independent Language, Theme, UI Font Scale, Headunit Panel Font Scale,
 * Maps-first default navigation preferences, and one-time upgrade
 * migration synchronously via commit().
 *
 * Works seamlessly across Android 10 (API 29) through Android 17 (API 37).
 */
class YuaNavAppearanceStore(
    private val context: Context,
    prefsName: String = "yuanav_appearance_prefs_v1"
) {
    private val prefs = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)

    var settingsSchemaVersion: Int
        get() = prefs.getInt(KEY_SETTINGS_SCHEMA_VERSION, 0)
        set(value) {
            prefs.edit().putInt(KEY_SETTINGS_SCHEMA_VERSION, value).commit()
        }

    var alpha6MigratedFromAaBannerPending: Boolean
        get() = prefs.getBoolean(KEY_ALPHA6_MIGRATED_AA_BANNER, false)
        set(value) {
            prefs.edit().putBoolean(KEY_ALPHA6_MIGRATED_AA_BANNER, value).commit()
        }

    /**
     * One-time upgrade migration for v0.1.0-alpha.6 (Section 7):
     * - Existing alpha.5 users who had the legacy `AA_SELF_MODE` default are migrated ONCE to
     *   `GOOGLE_MAPS_NATIVE` with a clear notice banner, preserving every other setting, AA config,
     *   BLE pairing, and manual ability to switch back to AA experimental mode.
     * - Fresh installs start directly at schema v6 (`GOOGLE_MAPS_NATIVE`, no migration banner).
     * - Once at schema >= 6, switching manually back to `AA_SELF_MODE` is NEVER overwritten.
     */
    fun runAlpha6UpgradeMigrationIfNeeded(): Alpha6MigrationResult {
        val prevSchema = settingsSchemaVersion
        if (prevSchema >= 6) {
            runAlpha8UpgradeMigrationIfNeeded()
            return Alpha6MigrationResult(
                ranMigration = false,
                migratedFromAaDefaultToMaps = false,
                previousSchemaVersion = prevSchema,
                currentSchemaVersion = settingsSchemaVersion
            )
        }
        val hadLegacyPrefs = prefs.all.isNotEmpty()
        val legacyStoredMode = prefs.getString(KEY_DEFAULT_NAV_MODE, null)
        // Legacy alpha.5 installations either stored "AA_SELF_MODE" explicitly OR had other prefs with implicit alpha.5 AA default
        val shouldMigrateFromAa = hadLegacyPrefs && (legacyStoredMode == null || legacyStoredMode == "AA_SELF_MODE")

        val editor = prefs.edit()
            .putInt(KEY_SETTINGS_SCHEMA_VERSION, maxOf(prevSchema, CURRENT_SCHEMA_VERSION))
            .remove(KEY_A11Y_SOURCE_CONSENTED)
            .remove(KEY_A11Y_SOURCE_ENABLED)

        if (shouldMigrateFromAa) {
            editor
                .putString(KEY_DEFAULT_NAV_MODE, "GOOGLE_MAPS_NATIVE")
                .putBoolean(KEY_ALPHA6_MIGRATED_AA_BANNER, true)
        } else if (!hadLegacyPrefs) {
            editor
                .putString(KEY_DEFAULT_NAV_MODE, "GOOGLE_MAPS_NATIVE")
                .putBoolean(KEY_ALPHA6_MIGRATED_AA_BANNER, false)
        }
        // Single atomic synchronous commit for v6 -> v8 migration (P2-9)
        editor.commit()

        return Alpha6MigrationResult(
            ranMigration = true,
            migratedFromAaDefaultToMaps = shouldMigrateFromAa,
            previousSchemaVersion = prevSchema,
            currentSchemaVersion = settingsSchemaVersion
        )
    }

    /**
     * Removes the retired Maps accessibility consent keys without changing any other preference.
     * Keys are removed even when a restored backup already claims schema v8.
     */
    fun runAlpha8UpgradeMigrationIfNeeded(): Boolean {
        val hadRetiredKeys = prefs.contains(KEY_A11Y_SOURCE_CONSENTED) ||
            prefs.contains(KEY_A11Y_SOURCE_ENABLED)
        val previousSchema = settingsSchemaVersion
        if (!hadRetiredKeys && previousSchema >= CURRENT_SCHEMA_VERSION) return false
        return prefs.edit()
            .remove(KEY_A11Y_SOURCE_CONSENTED)
            .remove(KEY_A11Y_SOURCE_ENABLED)
            .putInt(KEY_SETTINGS_SCHEMA_VERSION, maxOf(previousSchema, CURRENT_SCHEMA_VERSION))
            .commit()
    }

    var language: AppLanguageOption
        get() = AppLanguageOption.fromTag(prefs.getString(KEY_LANGUAGE, ""))
        set(value) {
            prefs.edit().putString(KEY_LANGUAGE, value.tag).commit()
        }

    var theme: AppThemeOption
        get() = AppThemeOption.fromName(prefs.getString(KEY_THEME, null))
        set(value) {
            prefs.edit().putString(KEY_THEME, value.name).commit()
        }

    var uiFontScale: UiFontScaleOption
        get() = UiFontScaleOption.fromName(prefs.getString(KEY_UI_FONT, null))
        set(value) {
            prefs.edit().putString(KEY_UI_FONT, value.name).commit()
        }

    var headunitPanelFontScale: UiFontScaleOption
        get() = UiFontScaleOption.fromName(prefs.getString(KEY_PANEL_FONT, UiFontScaleOption.LARGE.name))
        set(value) {
            prefs.edit().putString(KEY_PANEL_FONT, value.name).commit()
        }

    var webViewTextZoomPercent: Int
        get() = prefs.getInt(KEY_WEB_TEXT_ZOOM, 125)
        set(value) {
            val clamped = when {
                value >= 140 -> 150
                value >= 115 -> 125
                else -> 100
            }
            prefs.edit().putInt(KEY_WEB_TEXT_ZOOM, clamped).commit()
        }

    var headunitLayout: HeadunitLayoutOption
        get() = HeadunitLayoutOption.fromName(prefs.getString(KEY_HEADUNIT_LAYOUT, null))
        set(value) {
            prefs.edit().putString(KEY_HEADUNIT_LAYOUT, value.name).commit()
        }

    var webDesktopLayoutEnabled: Boolean
        get() = prefs.getBoolean(KEY_WEB_DESKTOP_LAYOUT, false)
        set(value) {
            prefs.edit().putBoolean(KEY_WEB_DESKTOP_LAYOUT, value).commit()
        }

    // --- v0.1.0-alpha.6 Maps-First Default Navigation Mode & Lifecycle Preferences ---

    var defaultNavigationModeName: String
        get() = prefs.getString(KEY_DEFAULT_NAV_MODE, "GOOGLE_MAPS_NATIVE") ?: "GOOGLE_MAPS_NATIVE"
        set(value) {
            prefs.edit().putString(KEY_DEFAULT_NAV_MODE, value).commit()
        }

    var nativeMapsPresentationName: String
        get() = prefs.getString(KEY_NATIVE_MAPS_PRESENTATION, "SPLIT_SCREEN_ADJACENT") ?: "SPLIT_SCREEN_ADJACENT"
        set(value) {
            prefs.edit().putString(KEY_NATIVE_MAPS_PRESENTATION, value).commit()
        }

    var autoStartOnBleReceive: Boolean
        get() = prefs.getBoolean(KEY_AUTO_START_ON_BLE, true)
        set(value) {
            prefs.edit().putBoolean(KEY_AUTO_START_ON_BLE, value).commit()
        }

    var confirmReplaceWhileNavigating: Boolean
        get() = prefs.getBoolean(KEY_CONFIRM_REPLACE_NAV, true)
        set(value) {
            prefs.edit().putBoolean(KEY_CONFIRM_REPLACE_NAV, value).commit()
        }

    var fallbackToNativeMapsOnAaFailure: Boolean
        get() = prefs.getBoolean(KEY_FALLBACK_MAPS_ON_AA_FAIL, false)
        set(value) {
            prefs.edit().putBoolean(KEY_FALLBACK_MAPS_ON_AA_FAIL, value).commit()
        }

    var aaLaunchPresentationName: String
        get() = prefs.getString(KEY_AA_LAUNCH_PRESENTATION, "SPLIT_SCREEN_ADJACENT") ?: "SPLIT_SCREEN_ADJACENT"
        set(value) {
            prefs.edit().putString(KEY_AA_LAUNCH_PRESENTATION, value).commit()
        }

    var autoReturnHomeOnArrival: Boolean
        get() = prefs.getBoolean(KEY_AUTO_RETURN_ON_ARRIVAL, true)
        set(value) {
            prefs.edit().putBoolean(KEY_AUTO_RETURN_ON_ARRIVAL, value).commit()
        }

    var arrivalReturnDelaySeconds: Int
        get() = prefs.getInt(KEY_ARRIVAL_RETURN_DELAY_SEC, 3).let {
            if (it in setOf(0, 3, 5, 10)) it else 3
        }
        set(value) {
            val safe = if (value in setOf(0, 3, 5, 10)) value else 3
            prefs.edit().putInt(KEY_ARRIVAL_RETURN_DELAY_SEC, safe).commit()
        }

    var autoReturnHomeOnManualCancel: Boolean
        get() = prefs.getBoolean(KEY_AUTO_RETURN_ON_CANCEL, true)
        set(value) {
            prefs.edit().putBoolean(KEY_AUTO_RETURN_ON_CANCEL, value).commit()
        }

    var aaDisplayScalePresetName: String
        get() = prefs.getString(KEY_AA_DISPLAY_SCALE_PRESET, "LARGE_150") ?: "LARGE_150"
        set(value) {
            prefs.edit().putString(KEY_AA_DISPLAY_SCALE_PRESET, value).commit()
        }

    // --- v0.1.0-alpha.6 Guidance Data Source & Multi-Turn Panel Preferences ---

    var localOcrExperimentalEnabled: Boolean
        get() = prefs.getBoolean(KEY_LOCAL_OCR_EXPERIMENTAL, false)
        set(value) {
            prefs.edit().putBoolean(KEY_LOCAL_OCR_EXPERIMENTAL, value).commit()
        }

    var followTurnDisplayLimit: FollowTurnDisplayLimit
        get() {
            if (prefs.contains(KEY_FOLLOW_TURN_DISPLAY_LIMIT)) {
                return FollowTurnDisplayLimit.fromName(prefs.getString(KEY_FOLLOW_TURN_DISPLAY_LIMIT, null))
            }
            // Seamless migration from legacy boolean `showUpToThreeManeuvers`: false -> ONE, true/missing -> AUTO
            val legacyEnabled = prefs.getBoolean(KEY_SHOW_MULTI_MANEUVERS, true)
            return if (!legacyEnabled) FollowTurnDisplayLimit.ONE else FollowTurnDisplayLimit.AUTO
        }
        set(value) {
            prefs.edit()
                .putString(KEY_FOLLOW_TURN_DISPLAY_LIMIT, value.name)
                .putBoolean(KEY_SHOW_MULTI_MANEUVERS, value != FollowTurnDisplayLimit.ONE)
                .commit()
        }

    var showUpToThreeManeuvers: Boolean
        get() = followTurnDisplayLimit != FollowTurnDisplayLimit.ONE
        set(value) {
            followTurnDisplayLimit = if (value) FollowTurnDisplayLimit.AUTO else FollowTurnDisplayLimit.ONE
        }

    fun applyThemeAndLocale(applyLocaleNow: Boolean = true) {
        if (AppCompatDelegate.getDefaultNightMode() != theme.nightMode) {
            AppCompatDelegate.setDefaultNightMode(theme.nightMode)
        }
        if (applyLocaleNow) {
            val desired = if (language == AppLanguageOption.FOLLOW_SYSTEM) {
                LocaleListCompat.getEmptyLocaleList()
            } else {
                LocaleListCompat.forLanguageTags(language.tag)
            }
            if (AppCompatDelegate.getApplicationLocales() != desired) {
                AppCompatDelegate.setApplicationLocales(desired)
            }
        }
    }

    fun setAndApplyLanguage(option: AppLanguageOption) {
        language = option
        val locales = if (option == AppLanguageOption.FOLLOW_SYSTEM) {
            LocaleListCompat.getEmptyLocaleList()
        } else {
            LocaleListCompat.forLanguageTags(option.tag)
        }
        AppCompatDelegate.setApplicationLocales(locales)
    }

    fun setAndApplyTheme(option: AppThemeOption) {
        theme = option
        AppCompatDelegate.setDefaultNightMode(option.nightMode)
    }

    fun resetToDefaults() {
        prefs.edit()
            .putInt(KEY_SETTINGS_SCHEMA_VERSION, CURRENT_SCHEMA_VERSION)
            .putBoolean(KEY_ALPHA6_MIGRATED_AA_BANNER, false)
            .putString(KEY_LANGUAGE, AppLanguageOption.FOLLOW_SYSTEM.tag)
            .putString(KEY_THEME, AppThemeOption.FOLLOW_SYSTEM.name)
            .putString(KEY_UI_FONT, UiFontScaleOption.STANDARD.name)
            .putString(KEY_PANEL_FONT, UiFontScaleOption.LARGE.name)
            .putInt(KEY_WEB_TEXT_ZOOM, 125)
            .putString(KEY_HEADUNIT_LAYOUT, HeadunitLayoutOption.SPLIT_65_35.name)
            .putBoolean(KEY_WEB_DESKTOP_LAYOUT, false)
            .putString(KEY_DEFAULT_NAV_MODE, "GOOGLE_MAPS_NATIVE")
            .putString(KEY_NATIVE_MAPS_PRESENTATION, "SPLIT_SCREEN_ADJACENT")
            .putBoolean(KEY_AUTO_START_ON_BLE, true)
            .putBoolean(KEY_CONFIRM_REPLACE_NAV, true)
            .putBoolean(KEY_FALLBACK_MAPS_ON_AA_FAIL, false)
            .putString(KEY_AA_LAUNCH_PRESENTATION, "SPLIT_SCREEN_ADJACENT")
            .putBoolean(KEY_AUTO_RETURN_ON_ARRIVAL, true)
            .putInt(KEY_ARRIVAL_RETURN_DELAY_SEC, 3)
            .putBoolean(KEY_AUTO_RETURN_ON_CANCEL, true)
            .putString(KEY_AA_DISPLAY_SCALE_PRESET, "LARGE_150")
            .remove(KEY_A11Y_SOURCE_CONSENTED)
            .remove(KEY_A11Y_SOURCE_ENABLED)
            .putBoolean(KEY_LOCAL_OCR_EXPERIMENTAL, false)
            .putString(KEY_FOLLOW_TURN_DISPLAY_LIMIT, FollowTurnDisplayLimit.AUTO.name)
            .putBoolean(KEY_SHOW_MULTI_MANEUVERS, true)
            .commit()
        applyThemeAndLocale(applyLocaleNow = true)
    }

    fun effectiveLanguageTag(): String? = language.tag.ifBlank { null }

    fun localizedContext(base: Context): Context {
        val tag = language.tag
        if (tag.isBlank()) return base
        val locale = Locale.forLanguageTag(tag)
        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)
        return base.createConfigurationContext(config)
    }

    companion object {
        const val CURRENT_SCHEMA_VERSION = 8

        private const val KEY_SETTINGS_SCHEMA_VERSION = "pref_settings_schema_version"
        private const val KEY_ALPHA6_MIGRATED_AA_BANNER = "pref_alpha6_migrated_aa_banner"
        private const val KEY_LANGUAGE = "pref_language_tag"
        private const val KEY_THEME = "pref_theme_mode"
        private const val KEY_UI_FONT = "pref_ui_font_scale"
        private const val KEY_PANEL_FONT = "pref_headunit_panel_font_scale"
        private const val KEY_WEB_TEXT_ZOOM = "pref_web_text_zoom"
        private const val KEY_HEADUNIT_LAYOUT = "pref_headunit_layout"
        private const val KEY_WEB_DESKTOP_LAYOUT = "pref_web_desktop_layout"
        private const val KEY_DEFAULT_NAV_MODE = "pref_default_nav_mode"
        private const val KEY_NATIVE_MAPS_PRESENTATION = "pref_native_maps_presentation"
        private const val KEY_AUTO_START_ON_BLE = "pref_auto_start_on_ble"
        private const val KEY_CONFIRM_REPLACE_NAV = "pref_confirm_replace_nav"
        private const val KEY_FALLBACK_MAPS_ON_AA_FAIL = "pref_fallback_maps_on_aa_fail"
        private const val KEY_AA_LAUNCH_PRESENTATION = "pref_aa_launch_presentation"
        private const val KEY_AUTO_RETURN_ON_ARRIVAL = "pref_auto_return_on_arrival"
        private const val KEY_ARRIVAL_RETURN_DELAY_SEC = "pref_arrival_return_delay_sec"
        private const val KEY_AUTO_RETURN_ON_CANCEL = "pref_auto_return_on_cancel"
        private const val KEY_AA_DISPLAY_SCALE_PRESET = "pref_aa_display_scale_preset"
        private const val KEY_A11Y_SOURCE_CONSENTED = "pref_a11y_source_consented"
        private const val KEY_A11Y_SOURCE_ENABLED = "pref_a11y_source_enabled"
        private const val KEY_LOCAL_OCR_EXPERIMENTAL = "pref_local_ocr_experimental"
        private const val KEY_FOLLOW_TURN_DISPLAY_LIMIT = "pref_follow_turn_display_limit"
        private const val KEY_SHOW_MULTI_MANEUVERS = "pref_show_multi_maneuvers"
    }
}
