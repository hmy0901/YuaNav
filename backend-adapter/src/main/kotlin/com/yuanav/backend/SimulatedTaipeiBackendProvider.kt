/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.backend

import com.yuanav.fixtures.TaipeiSimulationFixture
import com.yuanav.linkresolver.ResolvedDestination
import com.yuanav.navigation.ActiveRoute
import com.yuanav.navigation.DataMode
import com.yuanav.navigation.GeoMath
import com.yuanav.navigation.GeoPoint
import com.yuanav.navigation.LocationFix

/**
 * STRICTLY ISOLATED SIMULATION PROVIDER.
 * Never represents live Google Maps data; always sets isSimulated = true and DataMode.SIMULATION.
 */
class SimulatedTaipeiBackendProvider : NavigationBackendProvider {
    override val capabilities = BackendCapabilities(
        providerId = "sim_taipei_poc",
        displayNameZhTw = "模擬導航（台北高架／平面拓撲 PoC）",
        displayNameEn = "Simulated Navigation (Taipei Topology PoC)",
        dataMode = DataMode.SIMULATION,
        isSimulated = true,
        requiresApiKey = false,
        requiresBillingAccount = false,
        requiresOriginalGoogleMaps = false,
        providesRawVectorTopology = true,
        providesRealTimeTraffic = false,
        providesTurnByTurnSteps = true,
        licenseNotice = "僅使用本機內建模擬道路拓撲驗證 UI 與路線過濾演算法，絕非 Google 即時圖資。"
    )

    override suspend fun requestRoute(
        origin: GeoPoint?,
        destination: ResolvedDestination
    ): BackendRouteOutcome {
        val route = TaipeiSimulationFixture.createTaipei101Route(destination.label)
        return BackendRouteOutcome.Ready(
            route = route,
            attributionText = TaipeiSimulationFixture.SIMULATION_ATTRIBUTION,
            warningBanner = "模擬導航模式（使用本機模擬資料，非 Google 即時資料）"
        )
    }
}

/**
 * Deterministic trajectory generator along an ActiveRoute for PoC playback and automated UI tests.
 */
class SimulationDrivePlayer(
    private val route: ActiveRoute,
    var speedMps: Double = 14.0 // ~50.4 km/h
) {
    private var distanceTravelledM: Double = 0.0
    private var offRouteOffsetLat: Double = 0.0
    val totalLengthM: Double = GeoMath.polylineLengthMeters(route.fullPolyline).coerceAtLeast(1.0)

    fun reset() {
        distanceTravelledM = 0.0
        offRouteOffsetLat = 0.0
    }

    fun triggerSimulatedOffRoute(enable: Boolean) {
        offRouteOffsetLat = if (enable) 0.0012 else 0.0 // ~133m north deviation
    }

    fun advance(deltaSeconds: Double, nowEpochMs: Long = System.currentTimeMillis()): LocationFix {
        distanceTravelledM = (distanceTravelledM + speedMps * deltaSeconds).coerceIn(0.0, totalLengthM)
        if (distanceTravelledM >= totalLengthM) {
            distanceTravelledM = 0.0 // Loop smoothly in continuous demo mode
        }
        return sampleAtDistance(distanceTravelledM, nowEpochMs)
    }

    fun sampleAtDistance(targetMeters: Double, nowEpochMs: Long): LocationFix {
        val poly = route.fullPolyline
        if (poly.size < 2) {
            return LocationFix(
                position = poly.firstOrNull() ?: GeoPoint(25.0480, 121.5220),
                speedMps = speedMps,
                bearingDegrees = 90.0,
                accuracyMeters = 3.0f,
                timestampEpochMs = nowEpochMs,
                isSimulated = true
            )
        }
        var acc = 0.0
        for (i in 0 until poly.lastIndex) {
            val a = poly[i]
            val b = poly[i + 1]
            val segLen = GeoMath.distanceMeters(a, b).coerceAtLeast(0.1)
            if (acc + segLen >= targetMeters || i == poly.lastIndex - 1) {
                val t = ((targetMeters - acc) / segLen).coerceIn(0.0, 1.0)
                val pos = GeoPoint(
                    lat = a.lat + (b.lat - a.lat) * t + offRouteOffsetLat,
                    lng = a.lng + (b.lng - a.lng) * t
                )
                val bearing = GeoMath.bearingDegrees(a, b)
                return LocationFix(
                    position = pos,
                    speedMps = speedMps,
                    bearingDegrees = bearing,
                    accuracyMeters = 4.0f,
                    timestampEpochMs = nowEpochMs,
                    isSimulated = true
                )
            }
            acc += segLen
        }
        val last = poly.last()
        return LocationFix(last, 0.0, 0.0, 4.0f, nowEpochMs, true)
    }
}
