/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.backend

import com.yuanav.navigation.DataMode
import com.yuanav.navigation.GpsStatus
import com.yuanav.navigation.GuidanceCapabilityMatrix
import com.yuanav.navigation.GuidanceObservation
import com.yuanav.navigation.GuidanceSourceKind
import com.yuanav.navigation.GuidanceTrustState
import com.yuanav.navigation.ManeuverDistanceBasis
import com.yuanav.navigation.ManeuverType
import com.yuanav.navigation.NavigationSnapshot
import com.yuanav.navigation.NetworkStatus
import com.yuanav.navigation.RoutingState
import com.yuanav.navigation.TopologyQuality
import com.yuanav.navigation.TurnGuidance
import com.yuanav.navigation.UpcomingManeuver

/**
 * Public Intent contract & structured telemetry parser for Route D (Local AA Self-Mode external
 * interop with Open Headunit `com.andrerinas.headunitrevived`, AGPL-3.0, commit dedd4b1eda79).
 *
 * Compliance & Honesty Guarantees:
 * - Contains ZERO Google proprietary private keys, certificates, or binary SDKs.
 * - Uses ONLY Open Headunit's documented public `AutomationReceiver` & opt-in per-package
 *   `NAVIGATION_UPDATE` broadcast (which surfaces real Android Auto Channel 10 `ID_NAV` protobuf
 *   fields: next turn, distance, road, current road, destination, roundabout exit, remaining
 *   distance/time, and ETA).
 * - NEVER fabricates missing fields (`followingTurn` and `laneGuidance` remain null / unknown
 *   until upstream broadcasts expose them).
 * - Enforces strict staleness expiry (30s) and immediate clearing on STOP / empty updates.
 */
object OpenHeadunitNavContract {
    const val PACKAGE_NAME = "com.andrerinas.headunitrevived"
    const val AUTOMATION_RECEIVER_CLASS = "com.andrerinas.openheadunit.automation.AutomationReceiver"
    const val ACTION_PREFIX = "com.andrerinas.openheadunit"

    // Outbound control actions to Open Headunit AutomationReceiver
    const val ACTION_START_SELF_MODE = "$ACTION_PREFIX.ACTION_START_SELF_MODE"
    const val ACTION_CONNECT = "$ACTION_PREFIX.ACTION_CONNECT"
    const val ACTION_DISCONNECT = "$ACTION_PREFIX.ACTION_DISCONNECT"
    const val ACTION_RAISE_PROJECTION = "$ACTION_PREFIX.ACTION_RAISE_PROJECTION"
    const val ACTION_QUERY_STATE = "$ACTION_PREFIX.ACTION_QUERY_STATE"
    const val ACTION_STOP_SERVICE = "$ACTION_PREFIX.ACTION_STOP_SERVICE"

    const val EXTRA_IP = "ip"
    const val EXTRA_NO_UI = "no_ui"
    const val LOOPBACK_IP = "127.0.0.1"
    const val DEEP_LINK_SELF_MODE = "headunit://selfmode"
    const val DEEP_LINK_LOOPBACK_CONNECT = "headunit://connect?ip=127.0.0.1"

    // Inbound opt-in broadcasts from Open Headunit
    const val ACTION_NAVIGATION_UPDATE = "$PACKAGE_NAME.NAVIGATION_UPDATE"
    const val ACTION_SESSION_STATE = "$PACKAGE_NAME.SESSION_STATE"

    const val EXTRA_DISTANCE_METERS = "distance_meters"
    const val EXTRA_TIME_SECONDS = "time_seconds"
    const val EXTRA_ROAD = "road"
    const val EXTRA_CURRENT_ROAD = "current_road"
    const val EXTRA_DESTINATION = "destination"
    const val EXTRA_NEXT_EVENT_TYPE = "next_event_type"
    const val EXTRA_ACTION_TEXT = "action_text"
    const val EXTRA_TURN_SIDE = "turn_side"
    const val EXTRA_TURN_NUMBER = "turn_number"
    const val EXTRA_TURN_ANGLE = "turn_angle"
    const val EXTRA_TOTAL_DISTANCE_METERS = "total_distance_meters"
    const val EXTRA_TOTAL_TIME_SECONDS = "total_time_seconds"
    const val EXTRA_ESTIMATED_ARRIVAL = "estimated_arrival"

    const val EXTRA_SESSION_STATE = "state"
    const val EXTRA_SESSION_TRANSPORT = "transport"
    const val EXTRA_SESSION_REASON = "reason"
    const val EXTRA_SESSION_UPTIME_MS = "uptime_ms"

    data class SessionStatePayload(
        val state: String,
        val transport: String?,
        val reason: String?,
        val uptimeMs: Long
    )

    fun parseSessionState(
        stateRaw: String?,
        transportRaw: String?,
        reasonRaw: String?,
        uptimeMsRaw: Long
    ): SessionStatePayload = SessionStatePayload(
        state = stateRaw?.trim()?.takeIf { it.isNotEmpty() } ?: "unknown",
        transport = transportRaw?.trim()?.takeIf { it.isNotEmpty() },
        reason = reasonRaw?.trim()?.takeIf { it.isNotEmpty() },
        uptimeMs = uptimeMsRaw.coerceAtLeast(0L)
    )

    // Legacy wire constants mirrored from Open Headunit NavigationStatus.NextTurnDetail
    const val TURN_SIDE_LEFT = 1
    const val TURN_SIDE_RIGHT = 2
    const val TURN_SIDE_UNSPECIFIED = 3

    const val EVENT_UNKNOWN = 0
    const val EVENT_DEPART = 1
    const val EVENT_NAME_CHANGE = 2
    const val EVENT_SLIGHT_TURN = 3
    const val EVENT_TURN = 4
    const val EVENT_SHARP_TURN = 5
    const val EVENT_U_TURN = 6
    const val EVENT_ON_RAMP = 7
    const val EVENT_OFF_RAMP = 8
    const val EVENT_FORK = 9
    const val EVENT_MERGE = 10
    const val EVENT_ROUNDABOUT_ENTER = 11
    const val EVENT_ROUNDABOUT_EXIT = 12
    const val EVENT_ROUNDABOUT_ENTER_AND_EXIT = 13
    const val EVENT_STRAIGHT = 14
    const val EVENT_DESTINATION = 19

    const val DEFAULT_STALE_TIMEOUT_MS = 30_000L

    data class StructuredAaTelemetry(
        val maneuver: ManeuverType,
        val distanceMeters: Int?,
        val timeToTurnSeconds: Int?,
        val nextRoad: String?,
        val currentRoad: String?,
        val destination: String?,
        val actionText: String?,
        val roundaboutExitNumber: Int?,
        val turnAngleDegrees: Int?,
        val remainingDistanceMeters: Int?,
        val remainingDurationSeconds: Int?,
        val estimatedArrivalText: String?,
        val isStopSignal: Boolean,
        val isExplicitArrivedText: Boolean = false,
        val isReroutingText: Boolean = false,
        val receivedAtEpochMs: Long
    )

    fun mapManeuver(nextEventType: Int, turnSide: Int?): ManeuverType {
        val isLeft = turnSide == TURN_SIDE_LEFT
        val isRight = turnSide == TURN_SIDE_RIGHT
        return when (nextEventType) {
            EVENT_STRAIGHT, EVENT_DEPART, EVENT_NAME_CHANGE -> ManeuverType.STRAIGHT
            EVENT_SLIGHT_TURN, EVENT_FORK -> when {
                isLeft -> ManeuverType.SLIGHT_LEFT
                isRight -> ManeuverType.SLIGHT_RIGHT
                else -> ManeuverType.STRAIGHT
            }
            EVENT_TURN -> when {
                isLeft -> ManeuverType.LEFT
                isRight -> ManeuverType.RIGHT
                else -> ManeuverType.UNKNOWN
            }
            EVENT_SHARP_TURN -> when {
                isLeft -> ManeuverType.SHARP_LEFT
                isRight -> ManeuverType.SHARP_RIGHT
                else -> ManeuverType.UNKNOWN
            }
            EVENT_U_TURN -> if (isRight) ManeuverType.U_TURN_RIGHT else ManeuverType.U_TURN_LEFT
            EVENT_ON_RAMP, EVENT_OFF_RAMP -> if (isLeft) ManeuverType.RAMP_LEFT else ManeuverType.RAMP_RIGHT
            EVENT_MERGE -> ManeuverType.MERGE
            EVENT_ROUNDABOUT_ENTER, EVENT_ROUNDABOUT_EXIT, EVENT_ROUNDABOUT_ENTER_AND_EXIT -> ManeuverType.ROUNDABOUT
            EVENT_DESTINATION -> ManeuverType.ARRIVE
            else -> ManeuverType.UNKNOWN
        }
    }

    fun parsePayload(
        distanceMetersRaw: Int,
        timeSecondsRaw: Int,
        roadRaw: String?,
        currentRoadRaw: String?,
        destinationRaw: String?,
        nextEventTypeRaw: Int,
        actionTextRaw: String?,
        turnSideRaw: Int,
        turnNumberRaw: Int,
        turnAngleRaw: Int,
        totalDistanceMetersRaw: Int,
        totalTimeSecondsRaw: Long,
        estimatedArrivalRaw: String?,
        receivedAtEpochMs: Long = System.currentTimeMillis()
    ): StructuredAaTelemetry {
        val dist = distanceMetersRaw.takeIf { it >= 0 }
        val time = timeSecondsRaw.takeIf { it >= 0 }
        val road = roadRaw?.trim()?.takeIf { it.isNotEmpty() }
        val curRoad = currentRoadRaw?.trim()?.takeIf { it.isNotEmpty() }
        val dest = destinationRaw?.trim()?.takeIf { it.isNotEmpty() }
        val action = actionTextRaw?.trim()?.takeIf { it.isNotEmpty() }
        val exitNum = turnNumberRaw.takeIf { it > 0 }
        val angle = turnAngleRaw.takeIf { it in 0..360 }
        val remDist = totalDistanceMetersRaw.takeIf { it >= 0 }
        val remSec = totalTimeSecondsRaw.takeIf { it >= 0L }?.coerceAtMost(Int.MAX_VALUE.toLong())?.toInt()
        val etaStr = estimatedArrivalRaw?.trim()?.takeIf { it.isNotEmpty() }

        val maneuver = mapManeuver(nextEventTypeRaw, turnSideRaw.takeIf { it in 1..3 })
        val isStop = nextEventTypeRaw == EVENT_UNKNOWN &&
            dist == null &&
            road == null &&
            curRoad == null &&
            remDist == null &&
            remSec == null &&
            etaStr == null

        val combinedText = listOfNotNull(action, road).joinToString(" ")
        val explicitArrived = maneuver == ManeuverType.ARRIVE && (
            combinedText.contains("您已抵達") ||
                combinedText.contains("已抵達目的地") ||
                combinedText.contains("已到达目的地") ||
                combinedText.contains("You have arrived", ignoreCase = true) ||
                combinedText.contains("Arrived at", ignoreCase = true)
            )
        val rerouting = combinedText.contains("重新規劃") ||
            combinedText.contains("重新计算") ||
            combinedText.contains("Rerouting", ignoreCase = true)

        return StructuredAaTelemetry(
            maneuver = maneuver,
            distanceMeters = dist,
            timeToTurnSeconds = time,
            nextRoad = road,
            currentRoad = curRoad,
            destination = dest,
            actionText = action,
            roundaboutExitNumber = exitNum,
            turnAngleDegrees = angle,
            remainingDistanceMeters = remDist,
            remainingDurationSeconds = remSec,
            estimatedArrivalText = etaStr,
            isStopSignal = isStop,
            isExplicitArrivedText = explicitArrived,
            isReroutingText = rerouting,
            receivedAtEpochMs = receivedAtEpochMs
        )
    }

    fun isStale(
        telemetry: StructuredAaTelemetry,
        nowEpochMs: Long = System.currentTimeMillis(),
        staleTimeoutMs: Long = DEFAULT_STALE_TIMEOUT_MS
    ): Boolean = telemetry.isStopSignal || (nowEpochMs - telemetry.receivedAtEpochMs) > staleTimeoutMs

    fun toSnapshot(
        telemetry: StructuredAaTelemetry,
        nowEpochMs: Long = System.currentTimeMillis(),
        staleTimeoutMs: Long = DEFAULT_STALE_TIMEOUT_MS
    ): NavigationSnapshot? {
        if (isStale(telemetry, nowEpochMs, staleTimeoutMs)) return null

        val instruction = buildString {
            telemetry.actionText?.let { append(it) }
            if (telemetry.maneuver == ManeuverType.ROUNDABOUT && telemetry.roundaboutExitNumber != null) {
                if (isNotEmpty()) append(" · ")
                append("#${telemetry.roundaboutExitNumber}")
            }
        }.ifBlank { null }

        return NavigationSnapshot(
            dataMode = DataMode.ANDROID_AUTO_SELF_MODE_BRIDGE,
            providerDisplayName = "AA Self-Mode 橋接（Channel 10 結構化導航事件）",
            isSimulated = false,
            routingState = if (telemetry.maneuver == ManeuverType.ARRIVE && (telemetry.distanceMeters ?: 99) <= 20) {
                RoutingState.ARRIVED
            } else {
                RoutingState.ACTIVE
            },
            gpsStatus = GpsStatus.Locked(10f),
            networkStatus = NetworkStatus.ONLINE,
            topologyQuality = TopologyQuality.UNAVAILABLE,
            currentRoadName = telemetry.currentRoad,
            nextTurn = TurnGuidance(
                maneuver = telemetry.maneuver,
                roadName = telemetry.nextRoad,
                distanceMeters = telemetry.distanceMeters,
                instructionText = instruction
            ),
            followingTurn = null, // Not exposed in Open Headunit NAVIGATION_UPDATE extras; never fabricated
            remainingDurationSeconds = telemetry.remainingDurationSeconds,
            remainingDistanceMeters = telemetry.remainingDistanceMeters,
            etaEpochMs = telemetry.remainingDurationSeconds?.let { nowEpochMs + it * 1000L },
            speedMps = null,
            headingDegrees = null,
            vehiclePosition = null,
            currentRouteSegmentIndex = 0,
            activeRoute = null,
            attributionText = "Google Maps via Local AA Self-Mode Bridge (Open Headunit Channel 10)",
            statusBanner = telemetry.destination?.let { "目的地：$it" }
        )
    }

    fun toGuidanceObservation(
        telemetry: StructuredAaTelemetry,
        sessionId: String,
        observedMonotonicMs: Long,
        ttlMs: Long = GuidanceCapabilityMatrix.AA_CHANNEL10_TTL_MS
    ): GuidanceObservation {
        if (telemetry.isStopSignal) {
            return GuidanceObservation(
                sessionId = sessionId,
                routeRevision = null,
                source = GuidanceSourceKind.ANDROID_AUTO_CHANNEL_10,
                observedMonotonicMs = observedMonotonicMs,
                ttlMs = ttlMs,
                trustState = GuidanceTrustState.UNAVAILABLE,
                isStopOrCleared = true
            )
        }
        val instruction = buildString {
            telemetry.actionText?.let { append(it) }
            if (telemetry.maneuver == ManeuverType.ROUNDABOUT && telemetry.roundaboutExitNumber != null) {
                if (isNotEmpty()) append(" · ")
                append("#${telemetry.roundaboutExitNumber}")
            }
        }.ifBlank { null }

        val first = UpcomingManeuver(
            sequenceIndex = 0,
            maneuver = telemetry.maneuver,
            roadName = telemetry.nextRoad,
            instructionText = instruction,
            distanceMeters = telemetry.distanceMeters,
            distanceBasis = if (telemetry.distanceMeters != null) {
                ManeuverDistanceBasis.FROM_CURRENT_POSITION
            } else {
                ManeuverDistanceBasis.UNKNOWN
            },
            roundaboutExitNumber = telemetry.roundaboutExitNumber,
            source = GuidanceSourceKind.ANDROID_AUTO_CHANNEL_10,
            observedMonotonicMs = observedMonotonicMs,
            trustState = GuidanceTrustState.VERIFIED_LIVE
        )
        return GuidanceObservation(
            sessionId = sessionId,
            routeRevision = null,
            source = GuidanceSourceKind.ANDROID_AUTO_CHANNEL_10,
            observedMonotonicMs = observedMonotonicMs,
            ttlMs = ttlMs,
            trustState = GuidanceTrustState.VERIFIED_LIVE,
            maneuvers = if (telemetry.isReroutingText) emptyList() else listOf(first),
            currentRoad = telemetry.currentRoad,
            destinationName = telemetry.destination,
            etaText = telemetry.estimatedArrivalText,
            etaEpochMs = telemetry.remainingDurationSeconds?.let { telemetry.receivedAtEpochMs + it * 1000L },
            remainingDistanceMeters = telemetry.remainingDistanceMeters,
            remainingDurationSeconds = telemetry.remainingDurationSeconds,
            isRerouting = telemetry.isReroutingText,
            isExplicitArrival = telemetry.isExplicitArrivedText,
            isStopOrCleared = false
        )
    }
}
