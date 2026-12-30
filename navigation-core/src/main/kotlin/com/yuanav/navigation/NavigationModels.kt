/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.navigation

data class GeoPoint(
    val lat: Double,
    val lng: Double
)

enum class RoadClass {
    EXPRESSWAY,
    ARTERIAL,
    COLLECTOR,
    LOCAL,
    RAMP
}

enum class TrafficLevel {
    UNKNOWN,
    FREE_FLOW,
    MODERATE,
    HEAVY,
    CONGESTED
}

/**
 * Structured road segment carrying explicit topology (intersection IDs and grade separation zLevel).
 * zLevel: -1 = underpass/tunnel, 0 = surface road, +1 = elevated expressway/overpass, +2 = upper ramp.
 */
data class RoadSegment(
    val id: String,
    val name: String,
    val roadClass: RoadClass,
    val zLevel: Int = 0,
    val isRamp: Boolean = false,
    val speedLimitKmh: Int? = null,
    val geometry: List<GeoPoint>,
    val startIntersectionId: String,
    val endIntersectionId: String,
    val trafficLevel: TrafficLevel = TrafficLevel.UNKNOWN
)

data class RoadGraph(
    val segments: List<RoadSegment>,
    val topologyQuality: TopologyQuality
) {
    val segmentById: Map<String, RoadSegment> by lazy { segments.associateBy { it.id } }

    /**
     * Adjacency keyed by (intersectionId, zLevel) so grade-separated crossings at different
     * zLevels are NEVER falsely treated as connected intersections unless bridged by a ramp node.
     */
    val intersectionIndex: Map<String, List<RoadSegment>> by lazy {
        val map = LinkedHashMap<String, MutableList<RoadSegment>>()
        for (seg in segments) {
            map.getOrPut(seg.startIntersectionId) { mutableListOf() }.add(seg)
            map.getOrPut(seg.endIntersectionId) { mutableListOf() }.add(seg)
        }
        map
    }
}

enum class PoiCategory {
    LANDMARK,
    FUEL,
    PARKING,
    FOOD,
    SHOPPING,
    MEDICAL,
    TRANSIT,
    OTHER
}

data class PoiItem(
    val id: String,
    val name: String,
    val category: PoiCategory,
    val location: GeoPoint,
    val attachedSegmentId: String?,
    val zLevel: Int = 0
)

enum class ManeuverType {
    STRAIGHT,
    SLIGHT_LEFT,
    LEFT,
    SHARP_LEFT,
    SLIGHT_RIGHT,
    RIGHT,
    SHARP_RIGHT,
    U_TURN_LEFT,
    U_TURN_RIGHT,
    RAMP_LEFT,
    RAMP_RIGHT,
    MERGE,
    ROUNDABOUT,
    ARRIVE,
    UNKNOWN
}

enum class SecondTurnDistanceBasis {
    /** Distance measured from the next turn intersection to the following turn. */
    FROM_NEXT_TURN,
    /** Distance measured cumulatively from current vehicle position to the following turn. */
    FROM_CURRENT_POSITION,
    UNKNOWN
}

data class TurnGuidance(
    val maneuver: ManeuverType,
    val roadName: String?,
    val distanceMeters: Int?,
    val instructionText: String? = null
)

data class FollowingTurnGuidance(
    val maneuver: ManeuverType,
    val roadName: String?,
    val distanceMeters: Int?,
    val distanceBasis: SecondTurnDistanceBasis
)

data class NavStep(
    val stepId: String,
    val maneuver: ManeuverType,
    val roadName: String?,
    val instructionText: String,
    val distanceMeters: Int,
    val durationSeconds: Int,
    val segmentIds: List<String>,
    val polyline: List<GeoPoint>
)

data class ActiveRoute(
    val routeId: String,
    val destinationLabel: String,
    val steps: List<NavStep>,
    val routeSegmentIds: List<String>,
    val fullPolyline: List<GeoPoint>,
    val totalDistanceMeters: Int,
    val totalDurationSeconds: Int,
    val roadGraph: RoadGraph,
    val pois: List<PoiItem>
)

enum class DataMode {
    /** Strictly isolated local simulation PoC data. UI MUST display permanent "模擬導航" badge. */
    SIMULATION,
    /** Route D: Local on-device AA Self-Mode via external Open Headunit bridge + AA Channel 10 telemetry. */
    ANDROID_AUTO_SELF_MODE_BRIDGE,
    /** Official Google Maps foreground Intent handoff (no custom vector re-rendering). */
    GOOGLE_MAPS_HANDOFF,
    /** Optional notification companion reading public Google Maps Android notifications. */
    GOOGLE_MAPS_NOTIFICATION_COMPANION,
    /** Optional user-supplied Google Routes API v2 key (restricted by ToS §3.2.3). */
    OFFICIAL_GOOGLE_ROUTES_API,
    /** No active backend or offline degraded state. */
    DEGRADED_OFFLINE
}

enum class TopologyQuality {
    FULL_TOPOLOGY,
    ROUTE_ONLY_NO_ADJACENCY,
    UNAVAILABLE
}

sealed class GpsStatus {
    data class Locked(val accuracyMeters: Float) : GpsStatus()
    data class Weak(val accuracyMeters: Float) : GpsStatus()
    data object Lost : GpsStatus()
    data object Simulated : GpsStatus()
    data object Unknown : GpsStatus()
}

enum class NetworkStatus {
    ONLINE,
    OFFLINE,
    UNKNOWN
}

enum class RoutingState {
    IDLE,
    RESOLVING_LINK,
    ACTIVE,
    OFF_ROUTE_REROUTING,
    ARRIVED,
    DEGRADED_NO_DATA,
    ERROR
}

enum class InfoDensity {
    MINIMAL,
    BALANCED,
    DETAILED
}

enum class DayNightMode {
    DAY,
    NIGHT,
    AUTO
}

enum class TextScaleLevel(val multiplier: Float) {
    NORMAL(1.0f),
    LARGE(1.2f),
    EXTRA_LARGE(1.4f)
}

data class NavigationPreferences(
    val mapSplitPercent: Int = 65,
    val zoomLevel: Float = 16.5f,
    val dayNightMode: DayNightMode = DayNightMode.NIGHT,
    val infoDensity: InfoDensity = InfoDensity.BALANCED,
    val textScale: TextScaleLevel = TextScaleLevel.NORMAL,
    val speedAdaptiveZoom: Boolean = true,
    val voiceGuidanceEnabled: Boolean = true
)

/**
 * Immutable navigation state rendered by the Headunit UI.
 * Nullable guidance fields MUST be rendered as "未知" or hidden — NEVER fabricated.
 */
data class NavigationSnapshot(
    val dataMode: DataMode,
    val providerDisplayName: String,
    val isSimulated: Boolean,
    val routingState: RoutingState,
    val gpsStatus: GpsStatus,
    val networkStatus: NetworkStatus,
    val topologyQuality: TopologyQuality,
    val currentRoadName: String?,
    val nextTurn: TurnGuidance?,
    val followingTurn: FollowingTurnGuidance?,
    val remainingDurationSeconds: Int?,
    val remainingDistanceMeters: Int?,
    val etaEpochMs: Long?,
    val speedMps: Double?,
    val headingDegrees: Double?,
    val vehiclePosition: GeoPoint?,
    val currentRouteSegmentIndex: Int,
    val activeRoute: ActiveRoute?,
    val attributionText: String,
    val statusBanner: String? = null
)

data class TtsAnnouncementEvent(
    val eventKey: String,
    val messageZhTw: String,
    val messageEn: String
)
