/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.backend

import com.yuanav.linkresolver.GeoCoordinate
import com.yuanav.linkresolver.ResolvedDestination
import com.yuanav.linkresolver.TravelMode
import com.yuanav.navigation.ManeuverType
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

        // Standard Google Encoded Polyline test vector from official specification
        val decoded = GoogleRoutesApiAdapter.decodeEncodedPolyline("_p~iF~ps|U_ulLnnqC_mqNvxq`@")
        assertEquals(3, decoded.size)
        assertEquals(38.5, decoded[0].lat, 1e-4)
        assertEquals(-120.2, decoded[0].lng, 1e-4)
    }

    @Test
    fun notificationParserExtractsTextWithoutFabricatingMissingFields() {
        val parsed = GoogleMapsNotificationParser.parse(
            title = "前方 350 公尺左轉",
            text = "忠孝東路四段",
            subText = "12 分鐘 · 4.2 公里"
        )
        assertEquals(350, parsed.distanceMeters)
        assertEquals(ManeuverType.LEFT, parsed.maneuver)
        assertEquals("忠孝東路四段", parsed.nextRoadOrTitle)
        assertEquals(720, parsed.remainingDurationSeconds)

        val snap = GoogleMapsNotificationParser.toSnapshot(parsed)
        assertNull("Current road is not reliably exposed in notification; must stay null", snap.currentRoadName)
        assertNull("Following turn is not exposed in notification; must stay null", snap.followingTurn)
        assertFalse(snap.isSimulated)
    }
}
