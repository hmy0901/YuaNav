/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.mobile

import android.content.Intent
import android.widget.EditText
import android.widget.TextView
import com.google.android.material.switchmaterial.SwitchMaterial
import com.yuanav.transport.ble.BleCapabilityInspector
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

        // Auto-send toggle exists and defaults to enabled
        val sw = activity.findViewById<SwitchMaterial>(R.id.swAutoSend)
        assertTrue(sw.isChecked)

        // Verify BLE permissions per Android version
        val api29Perms = BleCapabilityInspector.requiredPermissionsForCentral(29)
        assertTrue(api29Perms.contains(android.Manifest.permission.ACCESS_FINE_LOCATION))

        val api37Perms = BleCapabilityInspector.requiredPermissionsForCentral(37)
        assertTrue(api37Perms.contains(android.Manifest.permission.BLUETOOTH_SCAN))
        assertTrue(api37Perms.contains(android.Manifest.permission.BLUETOOTH_CONNECT))

        controller.pause().stop().destroy()
    }
}
