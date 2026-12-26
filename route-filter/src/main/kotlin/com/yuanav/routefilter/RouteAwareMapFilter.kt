/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.routefilter

import com.yuanav.navigation.GeoMath
import com.yuanav.navigation.GeoPoint
import com.yuanav.navigation.InfoDensity
import com.yuanav.navigation.PoiItem
import com.yuanav.navigation.RoadGraph
import com.yuanav.navigation.RoadSegment
import com.yuanav.navigation.TopologyQuality

enum class FilterMode {
    /** Full topology-aware filtering using segment IDs, intersection adjacency, and grade separation zLevel. */
    FULL_TOPOLOGY_AWARE,
    /** Degraded fallback when backend lacks road graph adjacency (e.g., polyline-only route). */
    DEGRADED_CORRIDOR_ONLY
}

enum class RoadVisibilityTier {
    /** Current and upcoming segments on the active navigation route. */
    ACTIVE_ROUTE,
    /** Directly connected 1-hop streets or interchange ramps sharing a matching-zLevel intersection. */
    DIRECTLY_ADJACENT_1HOP,
    /** Roads 2+ hops away or grade-separated non-connected roads: outlines retained, labels HIDDEN by default. */
    BACKGROUND_OUTLINE_ONLY
}

enum class LabelPriority(val weight: Int) {
    CURRENT_ROAD(100),
    NEXT_TURN_ROAD(95),
    UPCOMING_ROUTE_ROAD(85),
    INTERCHANGE_RAMP(80),
    ADJACENT_1HOP_ROAD(65),
    ALONG_ROUTE_POI(55)
}

data class FilteredRoad(
    val segment: RoadSegment,
    val tier: RoadVisibilityTier,
    val showLabel: Boolean,
    val labelPriority: LabelPriority?
)

data class FilteredPoi(
    val poi: PoiItem,
    val showLabel: Boolean,
    val labelPriority: LabelPriority
)

data class RouteFilterResult(
    val mode: FilterMode,
    val roads: List<FilteredRoad>,
    val visiblePois: List<FilteredPoi>,
    val suppressedRoadLabelsCount: Int,
    val suppressedPoisCount: Int
)

/**
 * Topology-driven route-aware map filter.
 *
 * Rules:
 * 1. Always retain road outlines for spatial context (sorted by zLevel for painter's order).
 * 2. Prioritize current & upcoming route road names (ACTIVE_ROUTE).
 * 3. Include directly connected 1-hop adjacent road names and interchange ramps sharing an intersection
 *    with active route segments at matching zLevel.
 * 4. Grade-separated crossings (e.g. elevated highway zLevel=+1 over surface street zLevel=0) that do NOT
 *    share a connecting ramp/intersection node are NOT treated as adjacent; their labels are suppressed.
 * 5. Roads 2+ hops away and POIs not attached to the upcoming route corridor are HIDDEN by default.
 * 6. When topology data is insufficient, explicitly reports DEGRADED_CORRIDOR_ONLY.
 */
class RouteAwareMapFilter {

    fun filter(
        graph: RoadGraph,
        activeRouteSegmentIds: List<String>,
        currentRouteSegmentIndex: Int,
        activeRoutePolyline: List<GeoPoint>,
        pois: List<PoiItem>,
        infoDensity: InfoDensity = InfoDensity.BALANCED,
        lookaheadSegments: Int = 6,
        poiCorridorMeters: Double = 60.0
    ): RouteFilterResult {
        val mode = if (graph.topologyQuality == TopologyQuality.FULL_TOPOLOGY && activeRouteSegmentIds.isNotEmpty()) {
            FilterMode.FULL_TOPOLOGY_AWARE
        } else {
            FilterMode.DEGRADED_CORRIDOR_ONLY
        }

        val routeSet = activeRouteSegmentIds.toSet()
        val windowStart = (currentRouteSegmentIndex - 1).coerceAtLeast(0)
        val windowEnd = (currentRouteSegmentIndex + lookaheadSegments).coerceAtMost(activeRouteSegmentIds.lastIndex.coerceAtLeast(0))

        val currentSegId = activeRouteSegmentIds.getOrNull(currentRouteSegmentIndex)
        val nextTurnSegId = activeRouteSegmentIds.getOrNull(currentRouteSegmentIndex + 1)
        val upcomingWindowIds = if (activeRouteSegmentIds.isNotEmpty()) {
            activeRouteSegmentIds.subList(windowStart, windowEnd + 1).toSet()
        } else {
            emptySet()
        }

        // Collect intersections touched by active upcoming route segments together with their zLevel
        val activeIntersectionsByZ = HashMap<String, MutableSet<Int>>()
        for (segId in upcomingWindowIds) {
            val seg = graph.segmentById[segId] ?: continue
            activeIntersectionsByZ.getOrPut(seg.startIntersectionId) { HashSet() }.add(seg.zLevel)
            activeIntersectionsByZ.getOrPut(seg.endIntersectionId) { HashSet() }.add(seg.zLevel)
        }

        // Identify directly adjacent 1-hop segments (matching intersection AND compatible zLevel / ramp bridge)
        val adjacent1HopIds = HashSet<String>()
        if (mode == FilterMode.FULL_TOPOLOGY_AWARE) {
            for ((intersectionId, routeZLevels) in activeIntersectionsByZ) {
                val incidentSegments = graph.intersectionIndex[intersectionId].orEmpty()
                for (candidate in incidentSegments) {
                    if (candidate.id in routeSet) continue
                    val sharesSameLevel = candidate.zLevel in routeZLevels
                    val isConnectedRamp = candidate.isRamp && routeZLevels.any { kotlin.math.abs(it - candidate.zLevel) <= 1 }
                    if (sharesSameLevel || isConnectedRamp) {
                        adjacent1HopIds.add(candidate.id)
                    }
                }
            }
        }

        val showAdjacentLabels = infoDensity != InfoDensity.MINIMAL
        val filteredRoads = ArrayList<FilteredRoad>(graph.segments.size)
        var suppressedRoadLabels = 0

        for (seg in graph.segments.sortedBy { it.zLevel }) {
            when {
                seg.id in routeSet -> {
                    val priority = when (seg.id) {
                        currentSegId -> LabelPriority.CURRENT_ROAD
                        nextTurnSegId -> LabelPriority.NEXT_TURN_ROAD
                        else -> LabelPriority.UPCOMING_ROUTE_ROAD
                    }
                    val showLabel = seg.id in upcomingWindowIds || seg.id == currentSegId
                    if (!showLabel) suppressedRoadLabels++
                    filteredRoads.add(
                        FilteredRoad(
                            segment = seg,
                            tier = RoadVisibilityTier.ACTIVE_ROUTE,
                            showLabel = showLabel,
                            labelPriority = if (showLabel) priority else null
                        )
                    )
                }
                seg.id in adjacent1HopIds -> {
                    val priority = if (seg.isRamp) LabelPriority.INTERCHANGE_RAMP else LabelPriority.ADJACENT_1HOP_ROAD
                    val show = showAdjacentLabels || seg.isRamp
                    if (!show) suppressedRoadLabels++
                    filteredRoads.add(
                        FilteredRoad(
                            segment = seg,
                            tier = RoadVisibilityTier.DIRECTLY_ADJACENT_1HOP,
                            showLabel = show,
                            labelPriority = if (show) priority else null
                        )
                    )
                }
                else -> {
                    // 2+ hops away OR grade-separated non-connected overpass/underpass:
                    // Keep road outline, HIDE road name label by default!
                    suppressedRoadLabels++
                    filteredRoads.add(
                        FilteredRoad(
                            segment = seg,
                            tier = RoadVisibilityTier.BACKGROUND_OUTLINE_ONLY,
                            showLabel = false,
                            labelPriority = null
                        )
                    )
                }
            }
        }

        // Active route zLevels along upcoming window for POI grade-separation check
        val upcomingZLevels = upcomingWindowIds.mapNotNull { graph.segmentById[it]?.zLevel }.toSet()

        val visiblePois = ArrayList<FilteredPoi>()
        var suppressedPois = 0
        val showPois = infoDensity != InfoDensity.MINIMAL
        val effectiveCorridorM = when (infoDensity) {
            InfoDensity.MINIMAL -> 0.0
            InfoDensity.BALANCED -> poiCorridorMeters
            InfoDensity.DETAILED -> poiCorridorMeters * 1.4
        }

        for (poi in pois) {
            val attachedToUpcomingRoute = poi.attachedSegmentId != null && poi.attachedSegmentId in upcomingWindowIds
            val attachedToNonRoute = poi.attachedSegmentId != null && poi.attachedSegmentId !in routeSet

            val eligible = when {
                !showPois -> false
                mode == FilterMode.FULL_TOPOLOGY_AWARE -> {
                    if (attachedToUpcomingRoute) {
                        true
                    } else if (attachedToNonRoute) {
                        false
                    } else {
                        // Unattached POI: allow only if physically within corridor AND matching elevation level
                        val zMatches = upcomingZLevels.isEmpty() || poi.zLevel in upcomingZLevels
                        zMatches && activeRoutePolyline.size >= 2 &&
                            GeoMath.projectOntoPolyline(poi.location, activeRoutePolyline).crossTrackDistanceMeters <= effectiveCorridorM
                    }
                }
                else -> {
                    // Degraded corridor-only mode
                    activeRoutePolyline.size >= 2 &&
                        GeoMath.projectOntoPolyline(poi.location, activeRoutePolyline).crossTrackDistanceMeters <= effectiveCorridorM
                }
            }

            if (eligible) {
                visiblePois.add(FilteredPoi(poi, showLabel = true, labelPriority = LabelPriority.ALONG_ROUTE_POI))
            } else {
                suppressedPois++
            }
        }

        return RouteFilterResult(
            mode = mode,
            roads = filteredRoads,
            visiblePois = visiblePois,
            suppressedRoadLabelsCount = suppressedRoadLabels,
            suppressedPoisCount = suppressedPois
        )
    }
}
