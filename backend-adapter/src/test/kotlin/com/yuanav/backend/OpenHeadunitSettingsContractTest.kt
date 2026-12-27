/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.backend

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class OpenHeadunitSettingsContractTest {

    @Test
    fun dpiScalePlanComputes100_150_200TargetsAndHuigFloorOverrideHonesty() {
        val p100 = OpenHeadunitSettingsContract.computeDpiScalePlan(
            OpenHeadunitSettingsContract.AaResolution.P720,
            OpenHeadunitSettingsContract.AaDisplayScalePreset.STANDARD_100
        )
        assertEquals(160, p100.requestedDpi)
        assertFalse(p100.requiresFloorOverride)
        assertEquals(1280, p100.estimatedCanvasWidthDp)
        assertEquals(720, p100.estimatedCanvasHeightDp)

        val p150 = OpenHeadunitSettingsContract.computeDpiScalePlan(
            OpenHeadunitSettingsContract.AaResolution.P720,
            OpenHeadunitSettingsContract.AaDisplayScalePreset.LARGE_150
        )
        assertEquals(240, p150.requestedDpi)
        assertFalse(p150.requiresFloorOverride) // 240 <= 256 HUIG ceiling on 720p
        assertEquals(853, p150.estimatedCanvasWidthDp)
        assertEquals(480, p150.estimatedCanvasHeightDp)

        val p200 = OpenHeadunitSettingsContract.computeDpiScalePlan(
            OpenHeadunitSettingsContract.AaResolution.P720,
            OpenHeadunitSettingsContract.AaDisplayScalePreset.EXTRA_LARGE_200
        )
        assertEquals(320, p200.requestedDpi)
        assertTrue(p200.requiresFloorOverride) // 320 > 256 HUIG ceiling on 720p
        assertEquals(640, p200.estimatedCanvasWidthDp)
        assertEquals(360, p200.estimatedCanvasHeightDp)
    }

    @Test
    fun settingsJsonPayloadStrictlyEnforcesSafeAllowlistAndRoundTrips() {
        val cfg = OpenHeadunitSettingsContract.OpenHeadunitConfig(
            resolution = OpenHeadunitSettingsContract.AaResolution.P720,
            dpiPixelDensity = 240,
            dpiFloorOverride = false,
            videoFitMode = OpenHeadunitSettingsContract.AaVideoFitMode.CONTAIN,
            fullscreenMode = OpenHeadunitSettingsContract.AaFullscreenMode.NONE,
            fpsLimit = 30,
            videoCodec = OpenHeadunitSettingsContract.AaVideoCodec.H264,
            mapsAudioOnly = true,
            nightMode = OpenHeadunitSettingsContract.AaNightMode.NIGHT
        )
        val json = OpenHeadunitSettingsContract.buildSetSettingsJson(cfg)
        assertTrue(OpenHeadunitSettingsContract.isPayloadStrictlyAllowlisted(json))
        assertTrue(json.contains("\"H.264\""))
        assertFalse(json.contains("hotspot-password"))
        assertFalse(json.contains("navigation-update-share-packages"))

        // Reject forbidden credential / unsafe key injection
        val unsafeJson = """{"format":"open-headunit-settings","version":1,"settings":{"hotspot-password":"secret","dpi-pixel-density":240}}"""
        assertFalse(OpenHeadunitSettingsContract.isPayloadStrictlyAllowlisted(unsafeJson))

        // Parse real Open Headunit ordered broadcast replies
        val refused = OpenHeadunitSettingsContract.parseGetSettingsReply(
            """{"action":"com.andrerinas.openheadunit.ACTION_GET_SETTINGS","ok":false,"error":"External configuration is disabled in Settings"}"""
        )
        assertFalse(refused.ok)
        assertFalse(refused.externalConfigEnabled)
        assertNull(refused.config)

        val getOk = OpenHeadunitSettingsContract.parseGetSettingsReply(
            """{"action":"com.andrerinas.openheadunit.ACTION_GET_SETTINGS","ok":true,"settings":$json}"""
        )
        assertTrue(getOk.ok)
        assertTrue(getOk.externalConfigEnabled)
        assertNotNull(getOk.config)
        assertEquals(240, getOk.config!!.dpiPixelDensity)
        assertEquals(OpenHeadunitSettingsContract.AaVideoCodec.H264, getOk.config!!.videoCodec)
        assertTrue(getOk.config!!.mapsAudioOnly)

        val setOk = OpenHeadunitSettingsContract.parseSetSettingsReply(
            """{"ok":true,"imported":21,"skipped":0,"restartNeeded":true}"""
        )
        assertTrue(setOk.ok)
        assertTrue(setOk.restartNeeded)
        assertEquals(21, setOk.importedKeys)
    }

    @Test
    fun googleMapsNotificationFiltersNonNavNotificationsAndStrictArrivalPhrases() {
        // Non-navigation Google Maps notifications MUST be ignored
        assertFalse(
            GoogleMapsNotificationParser.isLikelyNavigationNotification(
                title = "Offline maps updated",
                text = "Taipei area is up to date",
                subText = null,
                isOngoing = false,
                category = "status"
            )
        )

        // Real ongoing turn-by-turn notification accepted
        assertTrue(
            GoogleMapsNotificationParser.isLikelyNavigationNotification(
                title = "350 公尺 · 右轉進入市民大道",
                text = "市民大道四段",
                subText = "12 分鐘 · 4.2 公里",
                isOngoing = true,
                category = "navigation"
            )
        )

        // Proximity / approaching MUST NOT count as explicit final arrival
        assertFalse(GoogleMapsNotificationParser.isExplicitArrivalText("100 公尺後抵達", "即將抵達目的地", null))
        assertFalse(GoogleMapsNotificationParser.isExplicitArrivalText("Approaching destination", "50 m", null))

        // Explicit final arrival phrases recognized in zh-TW, zh-CN, en
        assertTrue(GoogleMapsNotificationParser.isExplicitArrivalText("您已抵達目的地", "台北 101", null))
        assertTrue(GoogleMapsNotificationParser.isExplicitArrivalText("已到达目的地", "台北 101", null))
        assertTrue(GoogleMapsNotificationParser.isExplicitArrivalText("You have arrived", "Taipei 101", null))
    }
}
