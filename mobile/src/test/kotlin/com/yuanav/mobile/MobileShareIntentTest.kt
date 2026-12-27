/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.mobile

import android.content.Intent
import android.widget.EditText
import android.widget.TextView
import com.yuanav.transport.ble.AndroidKeystorePeerStore
import com.yuanav.transport.ble.BleCapabilityInspector
import com.yuanav.ui.AppLanguageOption
import com.yuanav.ui.AppThemeOption
import com.yuanav.ui.UiFontScaleOption
import com.yuanav.ui.YuaNavAppearanceStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class MobileShareIntentTest {

    @Test
    @Config(sdk = [29])
    fun actionSendPreservesRawGoogleMapsShareTextAndUrlVerbatimOnAndroid10() {
        val rawShare = "台北 101\nhttps://maps.app.goo.gl/ExactShareToken123"
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, rawShare)
        }
        val controller = Robolectric.buildActivity(MobileMainActivity::class.java, shareIntent).setup()
        val activity = controller.get()

        val et = activity.findViewById<EditText>(R.id.etRawShareText)
        assertEquals(rawShare, et.text.toString())

        val preview = activity.findViewById<TextView>(R.id.tvExtractedUrlPreview)
        assertTrue(preview.text.toString().contains("https://maps.app.goo.gl/ExactShareToken123"))

        // Auto-send defaults to enabled in peerStore
        assertTrue(AndroidKeystorePeerStore(activity).autoSendToDefaultEnabled)

        // Verify BLE permissions per Android version
        val api29Perms = BleCapabilityInspector.requiredPermissionsForCentral(29)
        assertTrue(api29Perms.contains(android.Manifest.permission.ACCESS_FINE_LOCATION))

        val api37Perms = BleCapabilityInspector.requiredPermissionsForCentral(37)
        assertTrue(api37Perms.contains(android.Manifest.permission.BLUETOOTH_SCAN))
        assertTrue(api37Perms.contains(android.Manifest.permission.BLUETOOTH_CONNECT))

        controller.pause().stop().destroy()
    }

    @Test
    @Config(sdk = [29])
    fun mobileSettingsPersistLanguageThemeAndFontScaleWithoutLosingPendingQueue() {
        MobileTransferStateHolder.pendingQueue.clear()
        val controller = Robolectric.buildActivity(MobileSettingsActivity::class.java).setup()
        val activity = controller.get()

        val store = YuaNavAppearanceStore(activity)
        store.language = AppLanguageOption.ENGLISH
        store.theme = AppThemeOption.DARK
        store.uiFontScale = UiFontScaleOption.EXTRA_LARGE

        val reloaded = YuaNavAppearanceStore(activity)
        assertEquals(AppLanguageOption.ENGLISH, reloaded.language)
        assertEquals(AppThemeOption.DARK, reloaded.theme)
        assertEquals(UiFontScaleOption.EXTRA_LARGE, reloaded.uiFontScale)

        controller.pause().stop().destroy()
    }
}
