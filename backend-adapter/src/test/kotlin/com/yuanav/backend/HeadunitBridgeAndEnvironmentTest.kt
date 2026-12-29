/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.backend

import com.yuanav.navigation.DataMode
import com.yuanav.navigation.ManeuverType
import com.yuanav.navigation.RoutingState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests covering P0 Device Capability Matrix (T07) and Route D Structured AA Channel 10
 * Telemetry Parsing & Expiry (T09).
 */
class HeadunitBridgeAndEnvironmentTest {

    @Test
    fun environmentMatrixClassifiesApi29ThreeStatesAndAndroid17Accurately() {
        // 1. API 29 AOSP (No GMS, No Maps, No AA, Chromium 74 WebView)
        val aosp29 = HeadunitEnvironmentPolicy.evaluate(
            HeadunitEnvironmentPolicy.EnvironmentSnapshot(
                androidSdkInt = 29,
                abiList = listOf("arm64-v8a", "armeabi-v7a"),
                gmsInstalled = false,
                gmsVersion = null,
                mapsInstalled = false,
                mapsVersion = null,
                androidAutoInstalled = false,
                androidAutoVersion = null,
                openHeadunitInstalled = false,
                openHeadunitVersion = null,
                webViewPackage = "com.android.webview",
                webViewVersion = "74.0.3729.185",
                hardwareH264Decoders = listOf("OMX.qcom.video.decoder.avc"),
                hardwareHevcDecoders = emptyList(),
                multiWindowSupported = true,
                overlayPermissionGranted = false
            )
        )
        assertEquals(HeadunitEnvironmentPolicy.EnvironmentTier.NO_GMS_NO_MAPS, aosp29.tier)
        assertEquals(HeadunitEnvironmentPolicy.AaSelfModeLaunchPath.UNAVAILABLE, aosp29.aaLaunchPath)
        assertEquals(HeadunitEnvironmentPolicy.WebViewCompatibility.LEGACY_UNSUPPORTED, aosp29.webViewCompatibility)
        assertEquals(HeadunitEnvironmentPolicy.RecommendedNavRoute.SETUP_GUIDANCE_ONLY, aosp29.recommendedRoute)
        assertTrue(aosp29.hardwareVideoDecodeReady)

        // 2. API 29 with GMS + Maps, NO AA
        val gmsNoAa = HeadunitEnvironmentPolicy.evaluate(
            HeadunitEnvironmentPolicy.EnvironmentSnapshot(
                androidSdkInt = 29,
                abiList = listOf("arm64-v8a"),
                gmsInstalled = true,
                gmsVersion = "24.10.15",
                mapsInstalled = true,
                mapsVersion = "10.16.7",
                androidAutoInstalled = false,
                androidAutoVersion = null,
                openHeadunitInstalled = false,
                openHeadunitVersion = null,
                webViewPackage = "com.google.android.webview",
                webViewVersion = "74.0.3729.185",
                hardwareH264Decoders = emptyList(),
                hardwareHevcDecoders = emptyList(),
                multiWindowSupported = true,
                overlayPermissionGranted = false
            )
        )
        assertEquals(HeadunitEnvironmentPolicy.EnvironmentTier.GMS_MAPS_NO_AA, gmsNoAa.tier)
        assertEquals(HeadunitEnvironmentPolicy.RecommendedNavRoute.ROUTE_F1_SPLIT_SCREEN_MAPS, gmsNoAa.recommendedRoute)
        assertFalse(gmsNoAa.hardwareVideoDecodeReady)

        // 3. API 29 with GMS + Maps + AA 16.4+ + Open Headunit -> requires manual Headunit Server 5277
        val api29Aa164 = HeadunitEnvironmentPolicy.evaluate(
            HeadunitEnvironmentPolicy.EnvironmentSnapshot(
                androidSdkInt = 29,
                abiList = listOf("arm64-v8a"),
                gmsInstalled = true,
                gmsVersion = "26.1.0",
                mapsInstalled = true,
                mapsVersion = "25.4.0",
                androidAutoInstalled = true,
                androidAutoVersion = "16.4.661204-release",
                openHeadunitInstalled = true,
                openHeadunitVersion = "4.2.2",
                webViewPackage = "com.google.android.webview",
                webViewVersion = "128.0.6613.88",
                hardwareH264Decoders = listOf("c2.qti.avc.decoder"),
                hardwareHevcDecoders = listOf("c2.qti.hevc.decoder"),
                multiWindowSupported = true,
                overlayPermissionGranted = true
            )
        )
        assertEquals(HeadunitEnvironmentPolicy.EnvironmentTier.GMS_MAPS_AA_SELF_MODE_READY, api29Aa164.tier)
        assertEquals(HeadunitEnvironmentPolicy.AaSelfModeLaunchPath.HEADUNIT_SERVER_LOOPBACK_5277, api29Aa164.aaLaunchPath)
        assertTrue(api29Aa164.requiresManualHeadunitServerAfterReboot)
        assertEquals(HeadunitEnvironmentPolicy.WebViewCompatibility.MODERN_SUPPORTED, api29Aa164.webViewCompatibility)
        // v0.1.0-alpha.6 Maps-First: Primary recommendation is native Google Maps split-screen (NOT AA), while AA experimental availability is tracked honestly!
        assertEquals(HeadunitEnvironmentPolicy.RecommendedNavRoute.ROUTE_F1_SPLIT_SCREEN_MAPS, api29Aa164.recommendedRoute)
        assertTrue(api29Aa164.aaExperimentalAvailable)

        // 4. Android 17 (Tab S9) with AA 17.3 vs AA 17.4+
        assertEquals(
            HeadunitEnvironmentPolicy.AaSelfModeLaunchPath.LEGACY_LOOPBACK_5288,
            HeadunitEnvironmentPolicy.evaluateAaSelfModePath(37, true, "17.3.661234-release")
        )
        assertEquals(
            HeadunitEnvironmentPolicy.AaSelfModeLaunchPath.HEADUNIT_SERVER_LOOPBACK_5277,
            HeadunitEnvironmentPolicy.evaluateAaSelfModePath(37, true, "17.4.662000-release")
        )
        assertTrue(HeadunitEnvironmentPolicy.isSoftwareCodecName("OMX.google.h264.decoder"))
        assertTrue(HeadunitEnvironmentPolicy.isSoftwareCodecName("c2.android.avc.decoder"))
        assertFalse(HeadunitEnvironmentPolicy.isSoftwareCodecName("c2.qti.avc.decoder"))
    }

    @Test
    fun openHeadunitTelemetryParsesRealFieldsClearsStopAndExpiresStale() {
        val t0 = 1_700_000_000_000L
        val parsed = OpenHeadunitNavContract.parsePayload(
            distanceMetersRaw = 350,
            timeSecondsRaw = 25,
            roadRaw = "建國南路一段",
            currentRoadRaw = "忠孝東路四段",
            destinationRaw = "台北 101",
            nextEventTypeRaw = OpenHeadunitNavContract.EVENT_TURN,
            actionTextRaw = "右轉",
            turnSideRaw = OpenHeadunitNavContract.TURN_SIDE_RIGHT,
            turnNumberRaw = -1,
            turnAngleRaw = -1,
            totalDistanceMetersRaw = 5400,
            totalTimeSecondsRaw = 600L,
            estimatedArrivalRaw = "14:37",
            receivedAtEpochMs = t0
        )
        assertFalse(parsed.isStopSignal)
        assertEquals(ManeuverType.RIGHT, parsed.maneuver)
        assertEquals(350, parsed.distanceMeters)
        assertEquals("建國南路一段", parsed.nextRoad)
        assertEquals("忠孝東路四段", parsed.currentRoad)
        assertEquals("14:37", parsed.estimatedArrivalText)

        val snap = OpenHeadunitNavContract.toSnapshot(parsed, nowEpochMs = t0 + 5_000L)
        assertNotNull(snap)
        assertEquals(DataMode.ANDROID_AUTO_SELF_MODE_BRIDGE, snap!!.dataMode)
        assertFalse(snap.isSimulated)
        assertEquals(RoutingState.ACTIVE, snap.routingState)
        assertEquals("忠孝東路四段", snap.currentRoadName)
        assertEquals("建國南路一段", snap.nextTurn!!.roadName)
        assertEquals(350, snap.nextTurn!!.distanceMeters)
        assertEquals(5400, snap.remainingDistanceMeters)
        assertEquals(600, snap.remainingDurationSeconds)
        // Missing fields MUST remain null (never fabricated)
        assertNull(snap.followingTurn)

        // Stale after 30s -> returns null so stale guidance is cleared immediately
        assertTrue(OpenHeadunitNavContract.isStale(parsed, nowEpochMs = t0 + 35_000L))
        assertNull(OpenHeadunitNavContract.toSnapshot(parsed, nowEpochMs = t0 + 35_000L))

        // STOP payload (empty fields + UNKNOWN event) -> clears immediately even at t0
        val stopPayload = OpenHeadunitNavContract.parsePayload(
            distanceMetersRaw = -1,
            timeSecondsRaw = -1,
            roadRaw = "",
            currentRoadRaw = "",
            destinationRaw = "",
            nextEventTypeRaw = OpenHeadunitNavContract.EVENT_UNKNOWN,
            actionTextRaw = "",
            turnSideRaw = OpenHeadunitNavContract.TURN_SIDE_UNSPECIFIED,
            turnNumberRaw = -1,
            turnAngleRaw = -1,
            totalDistanceMetersRaw = -1,
            totalTimeSecondsRaw = -1L,
            estimatedArrivalRaw = "",
            receivedAtEpochMs = t0
        )
        assertTrue(stopPayload.isStopSignal)
        assertNull(OpenHeadunitNavContract.toSnapshot(stopPayload, nowEpochMs = t0))
    }

    @Test
    fun openHeadunitTelemetryHandlesRoundaboutAndPartialMissingFieldsHonestly() {
        val t0 = 1_700_000_000_000L
        val partial = OpenHeadunitNavContract.parsePayload(
            distanceMetersRaw = 120,
            timeSecondsRaw = -1,
            roadRaw = "仁愛圓環",
            currentRoadRaw = "",
            destinationRaw = "",
            nextEventTypeRaw = OpenHeadunitNavContract.EVENT_ROUNDABOUT_EXIT,
            actionTextRaw = "圓環出口",
            turnSideRaw = OpenHeadunitNavContract.TURN_SIDE_RIGHT,
            turnNumberRaw = 2,
            turnAngleRaw = 90,
            totalDistanceMetersRaw = -1,
            totalTimeSecondsRaw = -1L,
            estimatedArrivalRaw = "",
            receivedAtEpochMs = t0
        )
        val snap = OpenHeadunitNavContract.toSnapshot(partial, nowEpochMs = t0)!!
        assertEquals(ManeuverType.ROUNDABOUT, snap.nextTurn!!.maneuver)
        assertTrue(snap.nextTurn!!.instructionText!!.contains("#2"))
        assertNull("Missing current road must stay null", snap.currentRoadName)
        assertNull("Missing remaining distance must stay null", snap.remainingDistanceMeters)
        assertNull("Missing ETA must stay null", snap.etaEpochMs)
    }
}
