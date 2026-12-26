/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GeoMathAndResilienceTest {

    @Test
    fun haversineAndLocalMetersMatchExpectedTaipeiDistances() {
        val taipeiMain = GeoPoint(25.0478, 121.5170)
        val taipei101 = GeoPoint(25.033964, 121.564472)
        val dist = GeoMath.distanceMeters(taipeiMain, taipei101)
        // Roughly 5.03 km
        assertTrue("Expected ~5030m, got $dist", dist in 4800.0..5300.0)

        val (east, north) = GeoMath.toLocalMeters(taipeiMain, taipei101)
        assertTrue("Taipei 101 is east of Taipei Main", east > 4000.0)
        assertTrue("Taipei 101 is south of Taipei Main", north < -1000.0)
    }

    @Test
    fun staleOutOfOrderGpsFixIsIgnoredSafely() {
        var now = 20_000L
        val engine = NavigationSessionEngine(clockMs = { now })
        val fresh = LocationFix(GeoPoint(25.0480, 121.5220), 10.0, 90.0, 5f, 20_000L, false)
        val snap1 = engine.onLocationUpdate(fresh)
        assertEquals(fresh.position, snap1.vehiclePosition)

        // Stale older timestamp (10 seconds earlier) must be ignored
        val stale = LocationFix(GeoPoint(25.0100, 121.5000), 10.0, 90.0, 5f, 10_000L, false)
        val snap2 = engine.onLocationUpdate(stale)
        assertEquals("Stale GPS fix must NOT overwrite newer position", fresh.position, snap2.vehiclePosition)
    }
}
