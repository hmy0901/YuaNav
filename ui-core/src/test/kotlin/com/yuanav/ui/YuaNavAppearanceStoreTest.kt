/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.ui

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class YuaNavAppearanceStoreTest {

    @Test
    fun persistsLanguageThemeFontScaleLayoutAndResetsCleanlyOnApi29() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val store = YuaNavAppearanceStore(ctx, "test_appearance_store_1")

        // v0.1.0-alpha.6 Fresh install defaults (Maps-first!)
        val freshMig = store.runAlpha6UpgradeMigrationIfNeeded()
        assertTrue(freshMig.ranMigration)
        assertFalse(freshMig.migratedFromAaDefaultToMaps)
        assertEquals("GOOGLE_MAPS_NATIVE", store.defaultNavigationModeName)
        assertEquals("SPLIT_SCREEN_ADJACENT", store.nativeMapsPresentationName)
        assertFalse(store.alpha6MigratedFromAaBannerPending)
        assertFalse(store.localOcrExperimentalEnabled)
        assertTrue(store.showUpToThreeManeuvers)
        assertEquals(FollowTurnDisplayLimit.AUTO, store.followTurnDisplayLimit)

        assertEquals(AppLanguageOption.FOLLOW_SYSTEM, store.language)
        assertEquals(AppThemeOption.FOLLOW_SYSTEM, store.theme)
        assertEquals(UiFontScaleOption.STANDARD, store.uiFontScale)
        assertEquals(UiFontScaleOption.LARGE, store.headunitPanelFontScale)
        assertEquals(125, store.webViewTextZoomPercent)
        assertEquals(HeadunitLayoutOption.SPLIT_65_35, store.headunitLayout)
        assertNull(store.effectiveLanguageTag())

        // Mutate every setting & verify persistence via fresh store instance (simulating restart/upgrade)
        store.language = AppLanguageOption.ZH_CN
        store.theme = AppThemeOption.DARK
        store.uiFontScale = UiFontScaleOption.EXTRA_LARGE
        store.headunitPanelFontScale = UiFontScaleOption.SUPER_LARGE
        store.webViewTextZoomPercent = 150
        store.headunitLayout = HeadunitLayoutOption.SPLIT_50_50
        store.webDesktopLayoutEnabled = true
        store.defaultNavigationModeName = "AA_SELF_MODE"
        store.nativeMapsPresentationName = "FULLSCREEN_WITH_OVERLAY"
        store.autoStartOnBleReceive = false
        store.confirmReplaceWhileNavigating = false
        store.fallbackToNativeMapsOnAaFailure = true
        store.aaLaunchPresentationName = "FULLSCREEN_WITH_OVERLAY"
        store.autoReturnHomeOnArrival = false
        store.arrivalReturnDelaySeconds = 10
        store.autoReturnHomeOnManualCancel = false
        store.aaDisplayScalePresetName = "EXTRA_LARGE_200"
        store.showUpToThreeManeuvers = false

        val reloaded = YuaNavAppearanceStore(ctx, "test_appearance_store_1")
        assertEquals(AppLanguageOption.ZH_CN, reloaded.language)
        assertEquals("zh-CN", reloaded.effectiveLanguageTag())
        assertEquals(AppThemeOption.DARK, reloaded.theme)
        assertEquals(UiFontScaleOption.EXTRA_LARGE, reloaded.uiFontScale)
        assertEquals(UiFontScaleOption.SUPER_LARGE, reloaded.headunitPanelFontScale)
        assertEquals(200, reloaded.headunitPanelFontScale.percent)
        assertEquals(150, reloaded.webViewTextZoomPercent)
        assertEquals(HeadunitLayoutOption.SPLIT_50_50, reloaded.headunitLayout)
        assertTrue(reloaded.webDesktopLayoutEnabled)
        assertEquals("AA_SELF_MODE", reloaded.defaultNavigationModeName)
        assertEquals("FULLSCREEN_WITH_OVERLAY", reloaded.nativeMapsPresentationName)
        assertFalse(reloaded.autoStartOnBleReceive)
        assertFalse(reloaded.confirmReplaceWhileNavigating)
        assertTrue(reloaded.fallbackToNativeMapsOnAaFailure)
        assertEquals("FULLSCREEN_WITH_OVERLAY", reloaded.aaLaunchPresentationName)
        assertFalse(reloaded.autoReturnHomeOnArrival)
        assertEquals(10, reloaded.arrivalReturnDelaySeconds)
        assertFalse(reloaded.autoReturnHomeOnManualCancel)
        assertEquals("EXTRA_LARGE_200", reloaded.aaDisplayScalePresetName)
        assertFalse(reloaded.showUpToThreeManeuvers)

        val zhCnCtx = reloaded.localizedContext(ctx)
        assertEquals("zh", zhCnCtx.resources.configuration.locales[0].language)
        assertEquals("CN", zhCnCtx.resources.configuration.locales[0].country)

        // Reset restores alpha.6 Maps-first defaults
        reloaded.resetToDefaults()
        assertEquals(AppLanguageOption.FOLLOW_SYSTEM, reloaded.language)
        assertEquals(AppThemeOption.FOLLOW_SYSTEM, reloaded.theme)
        assertEquals(UiFontScaleOption.STANDARD, reloaded.uiFontScale)
        assertEquals(HeadunitLayoutOption.SPLIT_65_35, reloaded.headunitLayout)
        assertFalse(reloaded.webDesktopLayoutEnabled)
        assertEquals("GOOGLE_MAPS_NATIVE", reloaded.defaultNavigationModeName)
        assertEquals("SPLIT_SCREEN_ADJACENT", reloaded.nativeMapsPresentationName)
        assertTrue(reloaded.autoStartOnBleReceive)
        assertEquals(3, reloaded.arrivalReturnDelaySeconds)
        assertTrue(reloaded.showUpToThreeManeuvers)
    }

    @Test
    fun alpha8MigrationRemovesOnlyRetiredKeysEvenFromRestoredSchema8Backup() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val prefsName = "test_alpha8_retired_keys"
        val prefs = ctx.getSharedPreferences(prefsName, android.content.Context.MODE_PRIVATE)
        prefs.edit()
            .putInt("pref_settings_schema_version", 8)
            .putBoolean("pref_a11y_source_consented", true)
            .putBoolean("pref_a11y_source_enabled", true)
            .putString("pref_default_nav_mode", "AA_SELF_MODE")
            .putString("pref_language_tag", "zh-TW")
            .putString("pref_theme_mode", "DARK")
            .putInt("pref_arrival_return_delay_sec", 10)
            .putString("pref_headunit_display_name", "YuaNav")
            .putString("pref_ble_peer", "paired")
            .commit()

        val store = YuaNavAppearanceStore(ctx, prefsName)
        assertTrue(store.runAlpha8UpgradeMigrationIfNeeded())
        assertFalse(prefs.contains("pref_a11y_source_consented"))
        assertFalse(prefs.contains("pref_a11y_source_enabled"))
        assertEquals(8, store.settingsSchemaVersion)
        assertEquals("AA_SELF_MODE", store.defaultNavigationModeName)
        assertEquals(AppLanguageOption.ZH_TW, store.language)
        assertEquals(AppThemeOption.DARK, store.theme)
        assertEquals(10, store.arrivalReturnDelaySeconds)
        assertEquals("YuaNav", prefs.getString("pref_headunit_display_name", null))
        assertEquals("paired", prefs.getString("pref_ble_peer", null))
        assertFalse(store.runAlpha8UpgradeMigrationIfNeeded())
    }

    @Test
    fun alpha6EntryPointChainsAlpha8KeyRemovalWithoutChangingOtherSettings() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val prefsName = "test_alpha6_to_alpha8_chain"
        val prefs = ctx.getSharedPreferences(prefsName, android.content.Context.MODE_PRIVATE)
        prefs.edit()
            .putInt("pref_settings_schema_version", 6)
            .putBoolean("pref_a11y_source_consented", true)
            .putBoolean("pref_a11y_source_enabled", true)
            .putString("pref_default_nav_mode", "AA_SELF_MODE")
            .putString("pref_language_tag", "en")
            .putString("pref_theme_mode", "LIGHT")
            .commit()

        val store = YuaNavAppearanceStore(ctx, prefsName)
        val result = store.runAlpha6UpgradeMigrationIfNeeded()
        assertFalse(result.ranMigration)
        assertEquals(8, result.currentSchemaVersion)
        assertEquals("AA_SELF_MODE", store.defaultNavigationModeName)
        assertEquals(AppLanguageOption.ENGLISH, store.language)
        assertEquals(AppThemeOption.LIGHT, store.theme)
        assertFalse(prefs.contains("pref_a11y_source_consented"))
        assertFalse(prefs.contains("pref_a11y_source_enabled"))
    }

    @Test
    fun oneTimeAlpha5ToAlpha6MigrationSwitchesLegacyAaDefaultToMapsAndRespectsManualSwitchBack() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val prefsName = "test_alpha5_upgrade_migration"
        // Simulate an alpha.5 installation (no schema version, legacy AA_SELF_MODE default + user customizations)
        ctx.getSharedPreferences(prefsName, android.content.Context.MODE_PRIVATE).edit()
            .putString("pref_language_tag", "zh-TW")
            .putString("pref_theme_mode", "DARK")
            .putString("pref_headunit_panel_font_scale", "SUPER_LARGE")
            .putString("pref_default_nav_mode", "AA_SELF_MODE")
            .putInt("pref_arrival_return_delay_sec", 5)
            .commit()

        val store = YuaNavAppearanceStore(ctx, prefsName)
        val res = store.runAlpha6UpgradeMigrationIfNeeded()
        assertTrue(res.ranMigration)
        assertTrue(res.migratedFromAaDefaultToMaps)
        assertEquals(0, res.previousSchemaVersion)
        assertEquals(YuaNavAppearanceStore.CURRENT_SCHEMA_VERSION, res.currentSchemaVersion)

        // Default switched to GOOGLE_MAPS_NATIVE with one-time notice, ALL other user prefs preserved!
        assertEquals("GOOGLE_MAPS_NATIVE", store.defaultNavigationModeName)
        assertTrue(store.alpha6MigratedFromAaBannerPending)
        assertEquals(AppLanguageOption.ZH_TW, store.language)
        assertEquals(AppThemeOption.DARK, store.theme)
        assertEquals(UiFontScaleOption.SUPER_LARGE, store.headunitPanelFontScale)
        assertEquals(5, store.arrivalReturnDelaySeconds)

        // User manually switches back to AA experimental mode -> future launches MUST NOT re-migrate!
        store.defaultNavigationModeName = "AA_SELF_MODE"
        store.alpha6MigratedFromAaBannerPending = false
        val secondRun = YuaNavAppearanceStore(ctx, prefsName).runAlpha6UpgradeMigrationIfNeeded()
        assertFalse(secondRun.ranMigration)
        assertFalse(secondRun.migratedFromAaDefaultToMaps)
        assertEquals("AA_SELF_MODE", YuaNavAppearanceStore(ctx, prefsName).defaultNavigationModeName)
    }

    @Test
    fun followTurnDisplayLimitMigratesLegacyBooleanHandlesCorruptionAndResetsToAuto() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()

        // 1. Legacy showUpToThreeManeuvers=false migrates seamlessly to ONE
        val legacyFalsePrefs = "test_turn_limit_legacy_false"
        ctx.getSharedPreferences(legacyFalsePrefs, android.content.Context.MODE_PRIVATE).edit()
            .putBoolean("pref_show_multi_maneuvers", false)
            .commit()
        val storeFalse = YuaNavAppearanceStore(ctx, legacyFalsePrefs)
        assertEquals(FollowTurnDisplayLimit.ONE, storeFalse.followTurnDisplayLimit)
        assertFalse(storeFalse.showUpToThreeManeuvers)

        // 2. Legacy showUpToThreeManeuvers=true migrates seamlessly to AUTO
        val legacyTruePrefs = "test_turn_limit_legacy_true"
        ctx.getSharedPreferences(legacyTruePrefs, android.content.Context.MODE_PRIVATE).edit()
            .putBoolean("pref_show_multi_maneuvers", true)
            .commit()
        val storeTrue = YuaNavAppearanceStore(ctx, legacyTruePrefs)
        assertEquals(FollowTurnDisplayLimit.AUTO, storeTrue.followTurnDisplayLimit)
        assertTrue(storeTrue.showUpToThreeManeuvers)

        // 3. Persist TWO and THREE explicitly and reload
        storeTrue.followTurnDisplayLimit = FollowTurnDisplayLimit.TWO
        assertEquals(FollowTurnDisplayLimit.TWO, YuaNavAppearanceStore(ctx, legacyTruePrefs).followTurnDisplayLimit)
        storeTrue.followTurnDisplayLimit = FollowTurnDisplayLimit.THREE
        assertEquals(FollowTurnDisplayLimit.THREE, YuaNavAppearanceStore(ctx, legacyTruePrefs).followTurnDisplayLimit)

        // 4. Corrupted preference value safely falls back to AUTO
        ctx.getSharedPreferences(legacyTruePrefs, android.content.Context.MODE_PRIVATE).edit()
            .putString("pref_follow_turn_display_limit", "CORRUPTED_VALUE_99")
            .commit()
        assertEquals(FollowTurnDisplayLimit.AUTO, YuaNavAppearanceStore(ctx, legacyTruePrefs).followTurnDisplayLimit)

        // 5. Reset restores AUTO explicitly
        storeTrue.followTurnDisplayLimit = FollowTurnDisplayLimit.ONE
        storeTrue.resetToDefaults()
        assertEquals(FollowTurnDisplayLimit.AUTO, YuaNavAppearanceStore(ctx, legacyTruePrefs).followTurnDisplayLimit)
    }
}
