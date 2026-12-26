/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.routefilter

import com.yuanav.fixtures.TaipeiSimulationFixture
import com.yuanav.navigation.GeoPoint
import com.yuanav.navigation.GpsStatus
import com.yuanav.navigation.InfoDensity
import com.yuanav.navigation.LocationFix
import com.yuanav.navigation.NavigationSessionEngine
import com.yuanav.navigation.NetworkStatus
import com.yuanav.navigation.RoadGraph
import com.yuanav.navigation.RoutingState
import com.yuanav.navigation.SecondTurnDistanceBasis
import com.yuanav.navigation.TopologyQuality
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteFilterAndNavigationTest {

    @Test
    fun routeAwareFilterRespectsTopologyGradeSeparationAndHidesDistantRoadsAndPois() {
        val route = TaipeiSimulationFixture.createTaipei101Route()
        val filter = RouteAwareMapFilter()

        val result = filter.filter(
            graph = route.roadGraph,
            activeRouteSegmentIds = route.routeSegmentIds,
            currentRouteSegmentIndex = 0, // on 市民大道高架橋 (zLevel = +1)
            activeRoutePolyline = route.fullPolyline,
            pois = route.pois,
            infoDensity = InfoDensity.BALANCED
        )

        assertEquals(FilterMode.FULL_TOPOLOGY_AWARE, result.mode)

        val byId = result.roads.associateBy { it.segment.id }

        // 1. Active route segments visible with labels
        assertEquals(RoadVisibilityTier.ACTIVE_ROUTE, byId["seg_civic_elev_1"]!!.tier)
        assertTrue(byId["seg_civic_elev_1"]!!.showLabel)
        assertEquals(LabelPriority.CURRENT_ROAD, byId["seg_civic_elev_1"]!!.labelPriority)

        // 2. Interchange ramp connected at matching node -> 1-hop adjacent WITH label
        assertEquals(RoadVisibilityTier.DIRECTLY_ADJACENT_1HOP, byId["seg_civic_elev_continue"]!!.tier)
        assertTrue(byId["seg_civic_elev_continue"]!!.showLabel)
        assertEquals(LabelPriority.INTERCHANGE_RAMP, byId["seg_civic_elev_continue"]!!.labelPriority)

        // 3. Directly connected cross street (敦化南路一段) -> 1-hop adjacent WITH label
        assertEquals(RoadVisibilityTier.DIRECTLY_ADJACENT_1HOP, byId["seg_dunhua_s"]!!.tier)
        assertTrue(byId["seg_dunhua_s"]!!.showLabel)

        // 4. Grade-separated surface street UNDER elevated bridge (新生南路平面, zLevel=0) -> outline ONLY, label HIDDEN!
        assertEquals(RoadVisibilityTier.BACKGROUND_OUTLINE_ONLY, byId["seg_xinsheng_surface_under"]!!.tier)
        assertFalse("Surface road under elevated bridge must NOT show label as adjacent", byId["seg_xinsheng_surface_under"]!!.showLabel)

        // 5. Distant 2-3 blocks away roads -> outline retained, labels HIDDEN by default!
        assertEquals(RoadVisibilityTier.BACKGROUND_OUTLINE_ONLY, byId["seg_nanjing_e_distant"]!!.tier)
        assertFalse(byId["seg_nanjing_e_distant"]!!.showLabel)
        assertFalse(byId["seg_bade_2_distant"]!!.showLabel)
        assertFalse(byId["seg_heping_e_distant"]!!.showLabel)

        // 6. Along-route POIs visible; off-route & under-overpass POIs hidden!
        val visiblePoiIds = result.visiblePois.map { it.poi.id }.toSet()
        assertTrue(visiblePoiIds.contains("poi_sogo"))
        assertTrue(visiblePoiIds.contains("poi_taipei_101"))
        assertFalse("Off-route POI 2-3 blocks away must be hidden", visiblePoiIds.contains("poi_offroute_arena"))
        assertFalse("Off-route POI 2-3 blocks away must be hidden", visiblePoiIds.contains("poi_offroute_daan"))
        assertFalse("POI under elevated highway on surface street must be hidden", visiblePoiIds.contains("poi_under_overpass_cafe"))
    }

    @Test
    fun degradedModeActivatedWhenTopologyIsIncomplete() {
        val route = TaipeiSimulationFixture.createTaipei101Route()
        val degradedGraph = RoadGraph(route.roadGraph.segments, TopologyQuality.ROUTE_ONLY_NO_ADJACENCY)
        val result = RouteAwareMapFilter().filter(
            graph = degradedGraph,
            activeRouteSegmentIds = route.routeSegmentIds,
            currentRouteSegmentIndex = 0,
            activeRoutePolyline = route.fullPolyline,
            pois = route.pois
        )
        assertEquals(FilterMode.DEGRADED_CORRIDOR_ONLY, result.mode)
    }

    @Test
    fun labelCollisionSolverKeepsHigherPriorityAndZeroOverlaps() {
        val candidates = listOf(
            LabelCandidate("c1", "忠孝東路", 200f, 200f, 120f, 30f, LabelPriority.CURRENT_ROAD, false),
            LabelCandidate("c2", "旁邊小路", 210f, 205f, 100f, 28f, LabelPriority.ADJACENT_1HOP_ROAD, false), // collides with c1
            LabelCandidate("c3", "遠東 SOGO", 205f, 202f, 110f, 28f, LabelPriority.ALONG_ROUTE_POI, true), // collides with c1
            LabelCandidate("c4", "忠孝東路", 450f, 200f, 120f, 30f, LabelPriority.UPCOMING_ROUTE_ROAD, false), // duplicate text
            LabelCandidate("c5", "敦化南路", 450f, 320f, 120f, 30f, LabelPriority.ADJACENT_1HOP_ROAD, false) // free space
        )

        val placed = LabelCollisionSolver.solve(candidates, viewportWidth = 800f, viewportHeight = 600f)
        val placedIds = placed.map { it.candidate.id }
        assertEquals(listOf("c1", "c5"), placedIds)
    }

    @Test
    fun navigationEngineDegradesSafelyOnGpsLossNetworkOutageAndOffRoute() {
        var now = 10_000L
        val route = TaipeiSimulationFixture.createTaipei101Route()
        val engine = NavigationSessionEngine(
            offRouteThresholdMeters = 45.0,
            offRouteConsecutiveFixes = 2,
            gpsLossTimeoutMs = 8_000L,
            clockMs = { now }
        )

        var offRouteTriggered = false
        engine.onOffRouteDetected = { offRouteTriggered = true }

        engine.startSession(
            route = route,
            dataMode = com.yuanav.navigation.DataMode.SIMULATION,
            providerDisplayName = "Sim",
            attributionText = TaipeiSimulationFixture.SIMULATION_ATTRIBUTION,
            isSimulated = true
        )

        // Normal on-route fix
        val snap1 = engine.onLocationUpdate(
            LocationFix(GeoPoint(25.0480, 121.5220), 15.0, 90.0, 5f, now, isSimulated = false)
        )
        assertEquals(RoutingState.ACTIVE, snap1.routingState)
        assertTrue(snap1.gpsStatus is GpsStatus.Locked)
        assertEquals("市民大道高架橋", snap1.currentRoadName)
        assertNotNull(snap1.nextTurn)
        assertNotNull(snap1.followingTurn)
        assertEquals(SecondTurnDistanceBasis.FROM_NEXT_TURN, snap1.followingTurn!!.distanceBasis)

        // Network outage -> navigation stays ACTIVE with offline notice
        val snapOffline = engine.setNetworkStatus(NetworkStatus.OFFLINE)
        assertEquals(NetworkStatus.OFFLINE, snapOffline.networkStatus)
        assertEquals(RoutingState.ACTIVE, snapOffline.routingState)

        // GPS loss after 10s -> GpsStatus.Lost without crashing
        now += 10_000L
        val snapLost = engine.tickHealthCheck()
        assertEquals(GpsStatus.Lost, snapLost.gpsStatus)

        // 2 consecutive off-route fixes -> OFF_ROUTE_REROUTING
        now += 1_000L
        engine.onLocationUpdate(LocationFix(GeoPoint(25.0550, 121.5220), 12.0, 90.0, 6f, now, isSimulated = false))
        now += 1_000L
        val snapOffRoute = engine.onLocationUpdate(LocationFix(GeoPoint(25.0552, 121.5220), 12.0, 90.0, 6f, now, isSimulated = false))
        assertEquals(RoutingState.OFF_ROUTE_REROUTING, snapOffRoute.routingState)
        assertTrue(offRouteTriggered)
    }

    @Test
    fun benchmarkPipelineLatencyMeets30FpsCpuBudget() {
        val route = TaipeiSimulationFixture.createTaipei101Route()
        val filter = RouteAwareMapFilter()
        val engine = NavigationSessionEngine()
        engine.startSession(
            route = route,
            dataMode = com.yuanav.navigation.DataMode.SIMULATION,
            providerDisplayName = "Sim",
            attributionText = TaipeiSimulationFixture.SIMULATION_ATTRIBUTION,
            isSimulated = true
        )
        // Warmup
        repeat(100) {
            filter.filter(route.roadGraph, route.routeSegmentIds, 0, route.fullPolyline, route.pois)
        }
        val iterations = 1_000
        val startNs = System.nanoTime()
        repeat(iterations) { i ->
            val segIdx = i % route.routeSegmentIds.size
            val res = filter.filter(route.roadGraph, route.routeSegmentIds, segIdx, route.fullPolyline, route.pois)
            val candidates = res.roads.filter { it.showLabel && it.labelPriority != null }.mapIndexed { idx, r ->
                LabelCandidate("r$idx", r.segment.name, 100f + idx * 45f, 120f + idx * 35f, 110f, 26f, r.labelPriority!!, false)
            }
            LabelCollisionSolver.solve(candidates, 1280f, 720f)
        }
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0
        val avgMs = elapsedMs / iterations
        println("YuaNav Pipeline Benchmark: $iterations frames in ${"%.2f".format(elapsedMs)} ms (avg ${"%.4f".format(avgMs)} ms/frame)")
        assertTrue("CPU filter+collision budget must stay well under 33.3ms/frame (was ${avgMs}ms)", avgMs < 5.0)
    }
}
