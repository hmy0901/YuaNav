/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.fixtures

import com.yuanav.navigation.ActiveRoute
import com.yuanav.navigation.GeoMath
import com.yuanav.navigation.GeoPoint
import com.yuanav.navigation.ManeuverType
import com.yuanav.navigation.NavStep
import com.yuanav.navigation.PoiCategory
import com.yuanav.navigation.PoiItem
import com.yuanav.navigation.RoadClass
import com.yuanav.navigation.RoadGraph
import com.yuanav.navigation.RoadSegment
import com.yuanav.navigation.TopologyQuality
import com.yuanav.navigation.TrafficLevel
import kotlin.math.roundToInt

/**
 * STRICTLY ISOLATED SIMULATION FIXTURE — NEVER MIXED WITH LIVE GOOGLE DATA.
 *
 * Models a realistic Taipei corridor (市民大道高架 -> 建國高架匝道 -> 忠孝東路 -> 光復南路 -> 信義路 -> 台北 101)
 * including:
 * - Grade-separated elevated expressway (zLevel = +1) crossing over surface streets (zLevel = 0)
 * - Interchange exit ramp (isRamp = true)
 * - Directly adjacent 1-hop streets (names visible)
 * - Distant 2-3 blocks away streets (outlines visible, names hidden by default)
 * - Along-route POIs (visible) vs off-route POIs 2-3 blocks away (hidden by default)
 */
object TaipeiSimulationFixture {
    const val IS_SIMULATION_ONLY = true
    const val SIMULATION_ATTRIBUTION = "模擬導航資料（非 Google 即時圖資）| YuaNav PoC Fixture"

    fun createTaipei101Route(destinationOverride: String? = null): ActiveRoute {
        val destName = destinationOverride?.takeIf { it.isNotBlank() } ?: "台北 101"

        // --- Active Route Segments ---
        // Seg 1: 市民大道高架橋 (zLevel = +1, elevated over surface streets!)
        val segCivicElevated1 = RoadSegment(
            id = "seg_civic_elev_1",
            name = "市民大道高架橋",
            roadClass = RoadClass.EXPRESSWAY,
            zLevel = 1,
            speedLimitKmh = 60,
            geometry = listOf(
                GeoPoint(25.0480, 121.5220),
                GeoPoint(25.0478, 121.5290),
                GeoPoint(25.0475, 121.5365)
            ),
            startIntersectionId = "node_civic_w_elev",
            endIntersectionId = "node_jianguo_elev_split",
            trafficLevel = TrafficLevel.FREE_FLOW
        )

        // Seg 2: 建國南路下匝道 (interchange ramp descending from zLevel +1 to 0)
        val segJianguoRamp = RoadSegment(
            id = "seg_jianguo_ramp",
            name = "建國南路出口匝道",
            roadClass = RoadClass.RAMP,
            zLevel = 0,
            isRamp = true,
            speedLimitKmh = 40,
            geometry = listOf(
                GeoPoint(25.0475, 121.5365),
                GeoPoint(25.0452, 121.5378),
                GeoPoint(25.0418, 121.5378)
            ),
            startIntersectionId = "node_jianguo_elev_split",
            endIntersectionId = "node_zhongxiao_jianguo",
            trafficLevel = TrafficLevel.MODERATE
        )

        // Seg 3: 忠孝東路三段 (surface arterial, zLevel = 0)
        val segZhongxiao3 = RoadSegment(
            id = "seg_zhongxiao_3",
            name = "忠孝東路三段",
            roadClass = RoadClass.ARTERIAL,
            zLevel = 0,
            speedLimitKmh = 50,
            geometry = listOf(
                GeoPoint(25.0418, 121.5378),
                GeoPoint(25.0416, 121.5438),
                GeoPoint(25.0415, 121.5495)
            ),
            startIntersectionId = "node_zhongxiao_jianguo",
            endIntersectionId = "node_zhongxiao_dunhua",
            trafficLevel = TrafficLevel.MODERATE
        )

        // Seg 4: 忠孝東路四段 (surface arterial, heavy traffic segment)
        val segZhongxiao4 = RoadSegment(
            id = "seg_zhongxiao_4",
            name = "忠孝東路四段",
            roadClass = RoadClass.ARTERIAL,
            zLevel = 0,
            speedLimitKmh = 50,
            geometry = listOf(
                GeoPoint(25.0415, 121.5495),
                GeoPoint(25.0414, 121.5575)
            ),
            startIntersectionId = "node_zhongxiao_dunhua",
            endIntersectionId = "node_zhongxiao_guangfu",
            trafficLevel = TrafficLevel.HEAVY
        )

        // Seg 5: 光復南路 (surface arterial turning south)
        val segGuangfuS = RoadSegment(
            id = "seg_guangfu_s",
            name = "光復南路",
            roadClass = RoadClass.ARTERIAL,
            zLevel = 0,
            speedLimitKmh = 50,
            geometry = listOf(
                GeoPoint(25.0414, 121.5575),
                GeoPoint(25.0372, 121.5576),
                GeoPoint(25.0334, 121.5577)
            ),
            startIntersectionId = "node_zhongxiao_guangfu",
            endIntersectionId = "node_xinyi_guangfu",
            trafficLevel = TrafficLevel.FREE_FLOW
        )

        // Seg 6: 信義路五段 (approaching Taipei 101)
        val segXinyi5 = RoadSegment(
            id = "seg_xinyi_5",
            name = "信義路五段",
            roadClass = RoadClass.ARTERIAL,
            zLevel = 0,
            speedLimitKmh = 50,
            geometry = listOf(
                GeoPoint(25.0334, 121.5577),
                GeoPoint(25.0334, 121.5644)
            ),
            startIntersectionId = "node_xinyi_guangfu",
            endIntersectionId = "node_taipei_101",
            trafficLevel = TrafficLevel.FREE_FLOW
        )

        // --- Grade-Separated Surface Street Crossing UNDER Civic Elevated (NOT 1-hop connected!) ---
        val segXinshengSurfaceUnder = RoadSegment(
            id = "seg_xinsheng_surface_under",
            name = "新生南路平面（高架下方不連通）",
            roadClass = RoadClass.ARTERIAL,
            zLevel = 0,
            geometry = listOf(
                GeoPoint(25.0510, 121.5320),
                GeoPoint(25.0476, 121.5320),
                GeoPoint(25.0435, 121.5320)
            ),
            startIntersectionId = "node_xinsheng_n",
            endIntersectionId = "node_xinsheng_s"
        )

        // --- Directly Adjacent 1-Hop Connected Roads (labels SHOULD appear) ---
        val segFuxingS = RoadSegment(
            id = "seg_fuxing_s",
            name = "復興南路一段",
            roadClass = RoadClass.ARTERIAL,
            zLevel = 0,
            geometry = listOf(
                GeoPoint(25.0458, 121.5438),
                GeoPoint(25.0416, 121.5438),
                GeoPoint(25.0370, 121.5438)
            ),
            startIntersectionId = "node_fuxing_n",
            endIntersectionId = "node_zhongxiao_dunhua" // Directly connected to route node
        )

        val segDunhuaS = RoadSegment(
            id = "seg_dunhua_s",
            name = "敦化南路一段",
            roadClass = RoadClass.ARTERIAL,
            zLevel = 0,
            geometry = listOf(
                GeoPoint(25.0462, 121.5495),
                GeoPoint(25.0415, 121.5495),
                GeoPoint(25.0355, 121.5495)
            ),
            startIntersectionId = "node_zhongxiao_dunhua",
            endIntersectionId = "node_renai_dunhua"
        )

        val segKeelung1 = RoadSegment(
            id = "seg_keelung_1",
            name = "基隆路一段",
            roadClass = RoadClass.ARTERIAL,
            zLevel = 0,
            geometry = listOf(
                GeoPoint(25.0378, 121.5644),
                GeoPoint(25.0334, 121.5644),
                GeoPoint(25.0290, 121.5644)
            ),
            startIntersectionId = "node_taipei_101",
            endIntersectionId = "node_keelung_s"
        )

        val segCivicElevEastRamp = RoadSegment(
            id = "seg_civic_elev_continue",
            name = "市民大道高架往內湖方向",
            roadClass = RoadClass.RAMP,
            zLevel = 1,
            isRamp = true,
            geometry = listOf(
                GeoPoint(25.0475, 121.5365),
                GeoPoint(25.0473, 121.5460)
            ),
            startIntersectionId = "node_jianguo_elev_split",
            endIntersectionId = "node_civic_e"
        )

        // --- Distant 2-3 Blocks Away Streets (outlines RETAINED, labels HIDDEN by default!) ---
        val segNanjingE = RoadSegment(
            id = "seg_nanjing_e_distant",
            name = "南京東路三段（相隔三條街）",
            roadClass = RoadClass.ARTERIAL,
            zLevel = 0,
            geometry = listOf(
                GeoPoint(25.0520, 121.5350),
                GeoPoint(25.0518, 121.5580)
            ),
            startIntersectionId = "node_nanjing_w",
            endIntersectionId = "node_nanjing_e"
        )

        val segBade2 = RoadSegment(
            id = "seg_bade_2_distant",
            name = "八德路二段（相隔兩條街）",
            roadClass = RoadClass.COLLECTOR,
            zLevel = 0,
            geometry = listOf(
                GeoPoint(25.0468, 121.5340),
                GeoPoint(25.0465, 121.5550)
            ),
            startIntersectionId = "node_bade_w",
            endIntersectionId = "node_bade_e"
        )

        val segRenai4 = RoadSegment(
            id = "seg_renai_4_distant",
            name = "仁愛路四段（相隔兩條街）",
            roadClass = RoadClass.ARTERIAL,
            zLevel = 0,
            geometry = listOf(
                GeoPoint(25.0378, 121.5400),
                GeoPoint(25.0376, 121.5535)
            ),
            startIntersectionId = "node_renai_w",
            endIntersectionId = "node_renai_dunhua"
        )

        val segHepingE = RoadSegment(
            id = "seg_heping_e_distant",
            name = "和平東路二段（相隔三條街）",
            roadClass = RoadClass.ARTERIAL,
            zLevel = 0,
            geometry = listOf(
                GeoPoint(25.0252, 121.5380),
                GeoPoint(25.0250, 121.5600)
            ),
            startIntersectionId = "node_heping_w",
            endIntersectionId = "node_heping_e"
        )

        val allSegments = listOf(
            segCivicElevated1,
            segJianguoRamp,
            segZhongxiao3,
            segZhongxiao4,
            segGuangfuS,
            segXinyi5,
            segXinshengSurfaceUnder,
            segFuxingS,
            segDunhuaS,
            segKeelung1,
            segCivicElevEastRamp,
            segNanjingE,
            segBade2,
            segRenai4,
            segHepingE
        )

        val routeSegments = listOf(
            segCivicElevated1,
            segJianguoRamp,
            segZhongxiao3,
            segZhongxiao4,
            segGuangfuS,
            segXinyi5
        )

        val fullPolyline = mutableListOf<GeoPoint>()
        for (seg in routeSegments) {
            for (pt in seg.geometry) {
                if (fullPolyline.lastOrNull() != pt) fullPolyline.add(pt)
            }
        }

        val steps = listOf(
            NavStep(
                stepId = "step_1",
                maneuver = ManeuverType.STRAIGHT,
                roadName = "市民大道高架橋",
                instructionText = "沿市民大道高架橋直行",
                distanceMeters = GeoMath.polylineLengthMeters(segCivicElevated1.geometry).roundToInt(),
                durationSeconds = 95,
                segmentIds = listOf(segCivicElevated1.id),
                polyline = segCivicElevated1.geometry
            ),
            NavStep(
                stepId = "step_2",
                maneuver = ManeuverType.RAMP_RIGHT,
                roadName = "建國南路出口匝道",
                instructionText = "靠右下建國南路出口匝道",
                distanceMeters = GeoMath.polylineLengthMeters(segJianguoRamp.geometry).roundToInt(),
                durationSeconds = 75,
                segmentIds = listOf(segJianguoRamp.id),
                polyline = segJianguoRamp.geometry
            ),
            NavStep(
                stepId = "step_3",
                maneuver = ManeuverType.LEFT,
                roadName = "忠孝東路三段",
                instructionText = "左轉進入忠孝東路三段",
                distanceMeters = GeoMath.polylineLengthMeters(segZhongxiao3.geometry).roundToInt(),
                durationSeconds = 130,
                segmentIds = listOf(segZhongxiao3.id),
                polyline = segZhongxiao3.geometry
            ),
            NavStep(
                stepId = "step_4",
                maneuver = ManeuverType.STRAIGHT,
                roadName = "忠孝東路四段",
                instructionText = "直行忠孝東路四段",
                distanceMeters = GeoMath.polylineLengthMeters(segZhongxiao4.geometry).roundToInt(),
                durationSeconds = 140,
                segmentIds = listOf(segZhongxiao4.id),
                polyline = segZhongxiao4.geometry
            ),
            NavStep(
                stepId = "step_5",
                maneuver = ManeuverType.RIGHT,
                roadName = "光復南路",
                instructionText = "右轉進入光復南路",
                distanceMeters = GeoMath.polylineLengthMeters(segGuangfuS.geometry).roundToInt(),
                durationSeconds = 110,
                segmentIds = listOf(segGuangfuS.id),
                polyline = segGuangfuS.geometry
            ),
            NavStep(
                stepId = "step_6",
                maneuver = ManeuverType.LEFT,
                roadName = "信義路五段",
                instructionText = "左轉信義路五段，前往 $destName",
                distanceMeters = GeoMath.polylineLengthMeters(segXinyi5.geometry).roundToInt(),
                durationSeconds = 90,
                segmentIds = listOf(segXinyi5.id),
                polyline = segXinyi5.geometry
            )
        )

        // Along-route POIs (visible) + Off-route POIs 2-3 blocks away (hidden by default!)
        val pois = listOf(
            PoiItem(
                id = "poi_sogo",
                name = "遠東 SOGO 忠孝館",
                category = PoiCategory.SHOPPING,
                location = GeoPoint(25.0419, 121.5448),
                attachedSegmentId = segZhongxiao3.id,
                zLevel = 0
            ),
            PoiItem(
                id = "poi_sys_memorial",
                name = "國父紀念館",
                category = PoiCategory.LANDMARK,
                location = GeoPoint(25.0398, 121.5582),
                attachedSegmentId = segGuangfuS.id,
                zLevel = 0
            ),
            PoiItem(
                id = "poi_taipei_101",
                name = destName,
                category = PoiCategory.LANDMARK,
                location = GeoPoint(25.0339, 121.5644),
                attachedSegmentId = segXinyi5.id,
                zLevel = 0
            ),
            PoiItem(
                id = "poi_offroute_arena",
                name = "台北小巨蛋（非沿途）",
                category = PoiCategory.LANDMARK,
                location = GeoPoint(25.0512, 121.5500),
                attachedSegmentId = segNanjingE.id,
                zLevel = 0
            ),
            PoiItem(
                id = "poi_offroute_daan",
                name = "大安森林公園（非沿途）",
                category = PoiCategory.LANDMARK,
                location = GeoPoint(25.0298, 121.5356),
                attachedSegmentId = segHepingE.id,
                zLevel = 0
            ),
            PoiItem(
                id = "poi_under_overpass_cafe",
                name = "新生平面咖啡館（高架下方非沿途）",
                category = PoiCategory.FOOD,
                location = GeoPoint(25.0475, 121.5321),
                attachedSegmentId = segXinshengSurfaceUnder.id,
                zLevel = 0
            )
        )

        val totalDist = steps.sumOf { it.distanceMeters }
        val totalDur = steps.sumOf { it.durationSeconds }

        return ActiveRoute(
            routeId = "sim_taipei_101_v1",
            destinationLabel = destName,
            steps = steps,
            routeSegmentIds = routeSegments.map { it.id },
            fullPolyline = fullPolyline,
            totalDistanceMeters = totalDist,
            totalDurationSeconds = totalDur,
            roadGraph = RoadGraph(allSegments, TopologyQuality.FULL_TOPOLOGY),
            pois = pois
        )
    }
}
