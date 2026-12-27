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

        // Defaults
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
        store.headunitLayout = HeadunitLayoutOption.SPLIT_70_30
        store.webDesktopLayoutEnabled = true
        store.defaultNavigationModeName = "GOOGLE_MAPS_NATIVE"
        store.autoStartOnBleReceive = false
        store.confirmReplaceWhileNavigating = false
        store.fallbackToNativeMapsOnAaFailure = true
        store.aaLaunchPresentationName = "FULLSCREEN_WITH_OVERLAY"
        store.autoReturnHomeOnArrival = false
        store.arrivalReturnDelaySeconds = 10
        store.autoReturnHomeOnManualCancel = false
        store.aaDisplayScalePresetName = "EXTRA_LARGE_200"

        val reloaded = YuaNavAppearanceStore(ctx, "test_appearance_store_1")
        assertEquals(AppLanguageOption.ZH_CN, reloaded.language)
        assertEquals("zh-CN", reloaded.effectiveLanguageTag())
        assertEquals(AppThemeOption.DARK, reloaded.theme)
        assertEquals(UiFontScaleOption.EXTRA_LARGE, reloaded.uiFontScale)
        assertEquals(UiFontScaleOption.SUPER_LARGE, reloaded.headunitPanelFontScale)
        assertEquals(200, reloaded.headunitPanelFontScale.percent)
        assertEquals(150, reloaded.webViewTextZoomPercent)
        assertEquals(HeadunitLayoutOption.SPLIT_70_30, reloaded.headunitLayout)
        assertTrue(reloaded.webDesktopLayoutEnabled)
        assertEquals("GOOGLE_MAPS_NATIVE", reloaded.defaultNavigationModeName)
        assertFalse(reloaded.autoStartOnBleReceive)
        assertFalse(reloaded.confirmReplaceWhileNavigating)
        assertTrue(reloaded.fallbackToNativeMapsOnAaFailure)
        assertEquals("FULLSCREEN_WITH_OVERLAY", reloaded.aaLaunchPresentationName)
        assertFalse(reloaded.autoReturnHomeOnArrival)
        assertEquals(10, reloaded.arrivalReturnDelaySeconds)
        assertFalse(reloaded.autoReturnHomeOnManualCancel)
        assertEquals("EXTRA_LARGE_200", reloaded.aaDisplayScalePresetName)

        // Verify localizedContext applies chosen locale cleanly on Android 10 (API 29)
        val zhCnCtx = reloaded.localizedContext(ctx)
        assertEquals("zh", zhCnCtx.resources.configuration.locales[0].language)
        assertEquals("CN", zhCnCtx.resources.configuration.locales[0].country)

        // Reset restores defaults
        reloaded.resetToDefaults()
        assertEquals(AppLanguageOption.FOLLOW_SYSTEM, reloaded.language)
        assertEquals(AppThemeOption.FOLLOW_SYSTEM, reloaded.theme)
        assertEquals(UiFontScaleOption.STANDARD, reloaded.uiFontScale)
        assertEquals(HeadunitLayoutOption.SPLIT_65_35, reloaded.headunitLayout)
        assertFalse(reloaded.webDesktopLayoutEnabled)
        assertEquals("AA_SELF_MODE", reloaded.defaultNavigationModeName)
        assertTrue(reloaded.autoStartOnBleReceive)
        assertEquals(3, reloaded.arrivalReturnDelaySeconds)
        assertEquals("LARGE_150", reloaded.aaDisplayScalePresetName)
    }
}
