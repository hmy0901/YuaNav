/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.backend

import com.yuanav.linkresolver.GeoCoordinate
import com.yuanav.linkresolver.ResolvedDestination
import com.yuanav.linkresolver.TravelMode
import com.yuanav.navigation.ManeuverType
import com.yuanav.navigation.RoutingState
import com.yuanav.navigation.SecondTurnDistanceBasis
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackendAdaptersTest {

    @Test
    fun googleMapsIntentHandoffBuildsOfficialNavigationUri() = runTest {
        val provider = GoogleMapsIntentHandoffProvider()
        assertFalse(provider.capabilities.isSimulated)
        assertFalse(provider.capabilities.requiresApiKey)
        assertTrue(provider.capabilities.requiresOriginalGoogleMaps)

        val pinDest = ResolvedDestination(
            label = "台北 101",
            pinCoordinate = GeoCoordinate(25.033964, 121.564472),
            viewportHint = null,
            placeId = null,
            query = "台北 101",
            origin = null
        )
        val out = provider.requestRoute(null, pinDest)
        assertTrue(out is BackendRouteOutcome.HandoffRequired)
        assertEquals("google.navigation:q=25.033964,121.564472&mode=d", (out as BackendRouteOutcome.HandoffRequired).intentUri)

        val routeDest = pinDest.copy(isRouteShare = true, waypoints = listOf("SOGO"), travelMode = TravelMode.DRIVING)
        val routeUri = GoogleMapsIntentHandoffProvider.buildNavigationUri(routeDest)
        assertTrue(routeUri.startsWith("https://www.google.com/maps/dir/?api=1"))
        assertTrue(routeUri.contains("waypoints=SOGO"))
    }

    @Test
    fun googleRoutesApiBlocksWhenApiKeyMissingOrNoCompliantGoogleMapHost() = runTest {
        val noKeyAdapter = GoogleRoutesApiAdapter()
        val dest = ResolvedDestination("台北 101", GeoCoordinate(25.0339, 121.5644), null, null, null, null)
        assertTrue(noKeyAdapter.requestRoute(null, dest) is BackendRouteOutcome.BlockedByLicensingOrConfig)

        val withKeyNoGoogleMap = GoogleRoutesApiAdapter(
            userApiKeyProvider = { "DUMMY_USER_KEY" },
            hasCompliantGoogleMapHost = { false }
        )
        val res = withKeyNoGoogleMap.requestRoute(null, dest)
        assertTrue(res is BackendRouteOutcome.BlockedByLicensingOrConfig)
        assertTrue((res as BackendRouteOutcome.BlockedByLicensingOrConfig).reason.contains("3.2.3"))

        val decoded = GoogleRoutesApiAdapter.decodeEncodedPolyline("_p~iF~ps|U_ulLnnqC_mqNvxq`@")
        assertEquals(3, decoded.size)
        assertEquals(38.5, decoded[0].lat, 1e-4)
        assertEquals(-120.2, decoded[0].lng, 1e-4)
    }

    @Test
    fun notificationCompanionHandlesZhTwEnAmbiguousTextAndStalenessExpiry() {
        val t0 = 1_000_000L
        // 1. Anonymized Traditional Chinese (Taiwan) fixture
        val zhParsed = GoogleMapsNotificationParser.parse(
            title = "前方 350 公尺左轉",
            text = "忠孝東路四段",
            subText = "12 分鐘 · 4.2 公里",
            receivedAtEpochMs = t0
        )
        assertEquals(350, zhParsed.distanceMeters)
        assertEquals(ManeuverType.LEFT, zhParsed.maneuver)
        assertEquals("忠孝東路四段", zhParsed.nextRoadOrTitle)
        assertEquals(720, zhParsed.remainingDurationSeconds)
        assertEquals(4200, zhParsed.remainingDistanceMeters)

        val zhSnap = GoogleMapsNotificationParser.toSnapshot(zhParsed, nowEpochMs = t0 + 5_000L)
        assertNull("Current road must stay null (never fabricated)", zhSnap.currentRoadName)
        assertNull("Following turn must stay null (never fabricated)", zhSnap.followingTurn)
        assertFalse(zhSnap.isSimulated)
        assertTrue(zhSnap.providerDisplayName.contains("輔助模式"))

        // 2. Anonymized English fixture
        val enParsed = GoogleMapsNotificationParser.parse(
            title = "In 200 m, turn right",
            text = "Xinyi Rd Sec 5",
            subText = "1 hr 5 min · 18.4 km",
            receivedAtEpochMs = t0
        )
        assertEquals(200, enParsed.distanceMeters)
        assertEquals(ManeuverType.RIGHT, enParsed.maneuver)
        assertEquals(3900, enParsed.remainingDurationSeconds)
        assertEquals(18400, enParsed.remainingDistanceMeters)

        // 3. Ambiguous text must NOT guess maneuver direction
        val ambig = GoogleMapsNotificationParser.parse("忠孝東路", "往信義區", null, t0)
        assertEquals(ManeuverType.UNKNOWN, ambig.maneuver)

        // 4. Staleness expiry (>45s) clears outdated instructions
        val expired = GoogleMapsNotificationParser.toSnapshot(zhParsed, nowEpochMs = t0 + 50_000L)
        assertEquals(RoutingState.DEGRADED_NO_DATA, expired.routingState)
        assertNull("Stale nextTurn must be cleared", expired.nextTurn)
    }

    @Test
    fun r1NavigationSdkContractMapsOfficialNavInfoAndBlocksWithoutCommercialLicense() = runTest {
        val provider = GoogleNavigationSdkPrototypeProvider()
        val dest = ResolvedDestination("台北 101", GeoCoordinate(25.0339, 121.5644), null, null, null, null)
        assertTrue(provider.requestRoute(null, dest) is BackendRouteOutcome.BlockedByLicensingOrConfig)

        val navInfo = OfficialNavSdkNavInfoModel(
            navStateCode = GoogleNavigationSdkMapper.NAV_STATE_ENROUTE,
            currentRoadName = "市民大道高架橋",
            currentStep = OfficialNavSdkStepModel(
                maneuverCode = GoogleNavigationSdkMapper.MANEUVER_OFF_RAMP_RIGHT,
                roadName = "建國南路出口匝道",
                fullInstruction = "靠右下建國南路出口匝道",
                distanceFromPrevStepMeters = 600
            ),
            remainingSteps = listOf(
                OfficialNavSdkStepModel(
                    maneuverCode = GoogleNavigationSdkMapper.MANEUVER_TURN_LEFT,
                    roadName = "忠孝東路三段",
                    fullInstruction = "左轉進入忠孝東路三段",
                    distanceFromPrevStepMeters = 450
                )
            ),
            distanceToCurrentStepMeters = 320,
            distanceToFinalDestinationMeters = 4800,
            timeToFinalDestinationSeconds = 660
        )

        val snap = GoogleNavigationSdkMapper.toSnapshot(navInfo, nowEpochMs = 10_000L)
        assertEquals(RoutingState.ACTIVE, snap.routingState)
        assertEquals("市民大道高架橋", snap.currentRoadName)
        assertEquals(ManeuverType.RAMP_RIGHT, snap.nextTurn!!.maneuver)
        assertEquals(320, snap.nextTurn!!.distanceMeters)
        assertNotNull(snap.followingTurn)
        assertEquals(ManeuverType.LEFT, snap.followingTurn!!.maneuver)
        assertEquals(450, snap.followingTurn!!.distanceMeters)
        assertEquals(SecondTurnDistanceBasis.FROM_NEXT_TURN, snap.followingTurn!!.distanceBasis)
        assertEquals(4800, snap.remainingDistanceMeters)
        assertEquals(660, snap.remainingDurationSeconds)
    }
}
