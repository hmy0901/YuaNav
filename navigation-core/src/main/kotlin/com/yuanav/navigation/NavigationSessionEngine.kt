/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.navigation

import kotlin.math.roundToInt

data class LocationFix(
    val position: GeoPoint,
    val speedMps: Double?,
    val bearingDegrees: Double?,
    val accuracyMeters: Float,
    val timestampEpochMs: Long,
    val isSimulated: Boolean
)

/**
 * Core navigation session state machine.
 * Handles route progression, GPS degradation/loss, network outage resilience,
 * off-route detection, and voice announcement triggers without fabricating data.
 */
class NavigationSessionEngine(
    private val offRouteThresholdMeters: Double = 45.0,
    private val offRouteConsecutiveFixes: Int = 2,
    private val gpsLossTimeoutMs: Long = 8_000L,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    private var activeRoute: ActiveRoute? = null
    private var dataMode: DataMode = DataMode.DEGRADED_OFFLINE
    private var providerDisplayName: String = "未啟動"
    private var attributionText: String = "YuaNav"
    private var isSimulated: Boolean = false

    private var networkStatus: NetworkStatus = NetworkStatus.ONLINE
    private var lastFix: LocationFix? = null
    private var lastFixReceivedAtMs: Long = 0L
    private var consecutiveOffRouteCount: Int = 0
    private var announcedKeys = HashSet<String>()

    var onOffRouteDetected: ((LocationFix) -> Unit)? = null
    var onTtsAnnouncement: ((TtsAnnouncementEvent) -> Unit)? = null

    fun startSession(
        route: ActiveRoute,
        dataMode: DataMode,
        providerDisplayName: String,
        attributionText: String,
        isSimulated: Boolean
    ): NavigationSnapshot {
        this.activeRoute = route
        this.dataMode = dataMode
        this.providerDisplayName = providerDisplayName
        this.attributionText = attributionText
        this.isSimulated = isSimulated
        this.consecutiveOffRouteCount = 0
        this.announcedKeys.clear()
        return buildSnapshot()
    }

    fun clearSession(): NavigationSnapshot {
        activeRoute = null
        consecutiveOffRouteCount = 0
        announcedKeys.clear()
        return buildSnapshot()
    }

    fun setNetworkStatus(status: NetworkStatus): NavigationSnapshot {
        networkStatus = status
        return buildSnapshot()
    }

    fun onLocationUpdate(fix: LocationFix): NavigationSnapshot {
        val now = clockMs()
        // Reject stale GPS fixes older than 60s relative to previous fix
        val prev = lastFix
        if (prev != null && fix.timestampEpochMs < prev.timestampEpochMs - 1_000L) {
            return buildSnapshot()
        }
        lastFix = fix
        lastFixReceivedAtMs = now

        val route = activeRoute ?: return buildSnapshot()
        val projection = GeoMath.projectOntoPolyline(fix.position, route.fullPolyline)
        if (projection.crossTrackDistanceMeters > offRouteThresholdMeters) {
            consecutiveOffRouteCount++
            if (consecutiveOffRouteCount == offRouteConsecutiveFixes) {
                emitAnnouncement(
                    TtsAnnouncementEvent(
                        eventKey = "off_route_${now / 10_000L}",
                        messageZhTw = "已偏離路線，正在重新規劃",
                        messageEn = "Off route, rerouting"
                    )
                )
                onOffRouteDetected?.invoke(fix)
            }
        } else {
            consecutiveOffRouteCount = 0
        }

        val snap = buildSnapshot()
        maybeEmitTurnTts(snap)
        return snap
    }

    fun tickHealthCheck(): NavigationSnapshot = buildSnapshot()

    fun buildSnapshot(): NavigationSnapshot {
        val now = clockMs()
        val fix = lastFix
        val gpsStatus = when {
            fix == null -> GpsStatus.Lost
            fix.isSimulated -> GpsStatus.Simulated
            now - lastFixReceivedAtMs > gpsLossTimeoutMs -> GpsStatus.Lost
            fix.accuracyMeters > 35f -> GpsStatus.Weak(fix.accuracyMeters)
            else -> GpsStatus.Locked(fix.accuracyMeters)
        }

        val route = activeRoute
        if (route == null) {
            return NavigationSnapshot(
                dataMode = dataMode,
                providerDisplayName = providerDisplayName,
                isSimulated = isSimulated,
                routingState = RoutingState.IDLE,
                gpsStatus = gpsStatus,
                networkStatus = networkStatus,
                topologyQuality = TopologyQuality.UNAVAILABLE,
                currentRoadName = null,
                nextTurn = null,
                followingTurn = null,
                remainingDurationSeconds = null,
                remainingDistanceMeters = null,
                etaEpochMs = null,
                speedMps = fix?.speedMps,
                headingDegrees = fix?.bearingDegrees,
                vehiclePosition = fix?.position,
                currentRouteSegmentIndex = 0,
                activeRoute = null,
                attributionText = attributionText,
                statusBanner = if (networkStatus == NetworkStatus.OFFLINE) "網路離線" else null
            )
        }

        val vehiclePos = fix?.position ?: route.fullPolyline.firstOrNull()
        val projection = vehiclePos?.let { GeoMath.projectOntoPolyline(it, route.fullPolyline) }
        val totalLen = GeoMath.polylineLengthMeters(route.fullPolyline).coerceAtLeast(1.0)
        val along = projection?.distanceAlongMeters ?: 0.0
        val remainingDist = (totalLen - along).coerceAtLeast(0.0).roundToInt()

        val isOffRoute = consecutiveOffRouteCount >= offRouteConsecutiveFixes
        val isArrived = !isOffRoute && remainingDist <= 20 && fix != null

        val routingState = when {
            isArrived -> RoutingState.ARRIVED
            isOffRoute -> RoutingState.OFF_ROUTE_REROUTING
            else -> RoutingState.ACTIVE
        }

        // Determine active step and next/following turns strictly from route steps (never fabricated)
        var stepStartM = 0.0
        var activeStepIndex = 0
        for (i in route.steps.indices) {
            val stepLen = route.steps[i].distanceMeters.toDouble().coerceAtLeast(1.0)
            if (along < stepStartM + stepLen || i == route.steps.lastIndex) {
                activeStepIndex = i
                break
            }
            stepStartM += stepLen
        }

        val currentStep = route.steps.getOrNull(activeStepIndex)
        val nextStep = route.steps.getOrNull(activeStepIndex + 1)
        val followingStep = route.steps.getOrNull(activeStepIndex + 2)

        val distToNextTurn = currentStep?.let {
            ((stepStartM + it.distanceMeters) - along).coerceAtLeast(0.0).roundToInt()
        }

        val currentRoadName = currentStep?.roadName?.takeIf { it.isNotBlank() }

        val nextTurn = when {
            nextStep != null -> TurnGuidance(
                maneuver = nextStep.maneuver,
                roadName = nextStep.roadName,
                distanceMeters = distToNextTurn,
                instructionText = nextStep.instructionText
            )
            currentStep != null -> TurnGuidance(
                maneuver = ManeuverType.ARRIVE,
                roadName = route.destinationLabel,
                distanceMeters = remainingDist,
                instructionText = "即將抵達 ${route.destinationLabel}"
            )
            else -> null
        }

        val followingTurn = if (nextStep != null && followingStep != null) {
            FollowingTurnGuidance(
                maneuver = followingStep.maneuver,
                roadName = followingStep.roadName,
                distanceMeters = nextStep.distanceMeters,
                distanceBasis = SecondTurnDistanceBasis.FROM_NEXT_TURN
            )
        } else {
            null
        }

        val fractionRemaining = (remainingDist / totalLen).coerceIn(0.0, 1.0)
        val remainingDur = (route.totalDurationSeconds * fractionRemaining).roundToInt()
        val eta = now + remainingDur * 1000L

        val segIdx = computeRouteSegmentIndex(route, vehiclePos)

        val banner = when {
            isOffRoute && networkStatus == NetworkStatus.OFFLINE -> "已偏離路線（網路離線，無法重新規劃）"
            isOffRoute -> "已偏離路線，正在重新規劃..."
            gpsStatus is GpsStatus.Lost -> "GPS 訊號遺失，保持最後已知位置"
            networkStatus == NetworkStatus.OFFLINE -> "網路離線（沿用已規劃路線繼續導航）"
            route.roadGraph.topologyQuality != TopologyQuality.FULL_TOPOLOGY -> "降級模式：缺少完整道路拓撲，僅依路線走廊顯示"
            else -> null
        }

        return NavigationSnapshot(
            dataMode = dataMode,
            providerDisplayName = providerDisplayName,
            isSimulated = isSimulated,
            routingState = routingState,
            gpsStatus = gpsStatus,
            networkStatus = networkStatus,
            topologyQuality = route.roadGraph.topologyQuality,
            currentRoadName = currentRoadName,
            nextTurn = nextTurn,
            followingTurn = followingTurn,
            remainingDurationSeconds = remainingDur,
            remainingDistanceMeters = remainingDist,
            etaEpochMs = eta,
            speedMps = fix?.speedMps,
            headingDegrees = fix?.bearingDegrees,
            vehiclePosition = vehiclePos,
            currentRouteSegmentIndex = segIdx,
            activeRoute = route,
            attributionText = attributionText,
            statusBanner = banner
        )
    }

    private fun computeRouteSegmentIndex(route: ActiveRoute, vehiclePos: GeoPoint?): Int {
        if (vehiclePos == null || route.routeSegmentIds.isEmpty()) return 0
        var bestIdx = 0
        var bestDist = Double.MAX_VALUE
        route.routeSegmentIds.forEachIndexed { idx, segId ->
            val seg = route.roadGraph.segmentById[segId] ?: return@forEachIndexed
            val d = GeoMath.projectOntoPolyline(vehiclePos, seg.geometry).crossTrackDistanceMeters
            if (d < bestDist) {
                bestDist = d
                bestIdx = idx
            }
        }
        return bestIdx
    }

    private fun maybeEmitTurnTts(snap: NavigationSnapshot) {
        if (snap.routingState != RoutingState.ACTIVE) return
        val turn = snap.nextTurn ?: return
        val dist = turn.distanceMeters ?: return
        val road = turn.roadName ?: ""
        val threshold = when {
            dist in 1..65 -> 50
            dist in 160..230 -> 200
            dist in 450..540 -> 500
            else -> return
        }
        val key = "${turn.maneuver}_${road}_$threshold"
        if (announcedKeys.add(key)) {
            val actionZh = maneuverToZh(turn.maneuver)
            val actionEn = maneuverToEn(turn.maneuver)
            emitAnnouncement(
                TtsAnnouncementEvent(
                    eventKey = key,
                    messageZhTw = "前方 $threshold 公尺$actionZh${if (road.isNotBlank()) "，進入$road" else ""}",
                    messageEn = "In $threshold meters, $actionEn${if (road.isNotBlank()) " onto $road" else ""}"
                )
            )
        }
    }

    private fun emitAnnouncement(event: TtsAnnouncementEvent) {
        onTtsAnnouncement?.invoke(event)
    }

    companion object {
        fun maneuverToZh(m: ManeuverType): String = when (m) {
            ManeuverType.STRAIGHT -> "直行"
            ManeuverType.SLIGHT_LEFT -> "靠左行駛"
            ManeuverType.LEFT -> "左轉"
            ManeuverType.SHARP_LEFT -> "急左轉"
            ManeuverType.SLIGHT_RIGHT -> "靠右行駛"
            ManeuverType.RIGHT -> "右轉"
            ManeuverType.SHARP_RIGHT -> "急右轉"
            ManeuverType.U_TURN_LEFT, ManeuverType.U_TURN_RIGHT -> "迴轉"
            ManeuverType.RAMP_LEFT -> "靠左駛入匝道"
            ManeuverType.RAMP_RIGHT -> "靠右駛入匝道"
            ManeuverType.MERGE -> "匯入車道"
            ManeuverType.ROUNDABOUT -> "進入圓環"
            ManeuverType.ARRIVE -> "抵達目的地"
            ManeuverType.UNKNOWN -> "前方行駛"
        }

        fun maneuverToEn(m: ManeuverType): String = when (m) {
            ManeuverType.STRAIGHT -> "continue straight"
            ManeuverType.SLIGHT_LEFT -> "keep left"
            ManeuverType.LEFT -> "turn left"
            ManeuverType.SHARP_LEFT -> "make a sharp left"
            ManeuverType.SLIGHT_RIGHT -> "keep right"
            ManeuverType.RIGHT -> "turn right"
            ManeuverType.SHARP_RIGHT -> "make a sharp right"
            ManeuverType.U_TURN_LEFT, ManeuverType.U_TURN_RIGHT -> "make a U-turn"
            ManeuverType.RAMP_LEFT -> "take the ramp on the left"
            ManeuverType.RAMP_RIGHT -> "take the ramp on the right"
            ManeuverType.MERGE -> "merge"
            ManeuverType.ROUNDABOUT -> "enter the roundabout"
            ManeuverType.ARRIVE -> "arrive at destination"
            ManeuverType.UNKNOWN -> "proceed"
        }
    }
}
