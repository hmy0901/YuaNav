/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.backend

import com.yuanav.navigation.GpsStatus
import com.yuanav.navigation.GuidanceSourceKind
import com.yuanav.navigation.ManeuverDistanceBasis
import com.yuanav.navigation.ManeuverType
import com.yuanav.navigation.NetworkStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MapsGuidanceParsersTest {

    @Test
    fun notificationParserHandlesZhTwZhCnEnThenClauseEtaAndBlocksNonNav() {
        // 1. Non-navigation Google Maps notifications MUST be rejected
        assertFalse(
            GoogleMapsNotificationParser.isLikelyNavigationNotification(
                title = "正在下載離線地圖",
                text = "台北市 45%",
                subText = null,
                isOngoing = true,
                category = "progress"
            )
        )
        assertFalse(
            GoogleMapsNotificationParser.isLikelyNavigationNotification(
                title = "Rate this place",
                text = "Taipei 101",
                subText = null,
                isOngoing = false,
                category = "social"
            )
        )

        // 2. zh-TW with explicit "接著" 2nd maneuver + ETA
        val zhTw = GoogleMapsNotificationParser.parse(
            title = "前方 350 公尺左轉",
            text = "忠孝東路四段 · 接著 200 公尺右轉光復南路",
            subText = "12 分鐘 · 4.2 公里 · 預計抵達 15:42",
            receivedAtEpochMs = 1_000_000L,
            observedMonotonicMs = 5_000L
        )
        assertEquals(350, zhTw.distanceMeters)
        assertEquals(ManeuverType.LEFT, zhTw.maneuver)
        assertEquals("忠孝東路四段", zhTw.nextRoadOrTitle)
        assertEquals("15:42", zhTw.etaText)
        assertNotNull(zhTw.followingTurn)
        assertEquals(ManeuverType.RIGHT, zhTw.followingTurn!!.maneuver)
        assertEquals(200, zhTw.followingTurn!!.distanceMeters)
        assertEquals(ManeuverDistanceBasis.FROM_PREVIOUS_TURN, zhTw.followingTurn!!.distanceBasis)
        assertEquals("光復南路", zhTw.followingTurn!!.roadName)

        val obsTw = GoogleMapsNotificationParser.toGuidanceObservation(zhTw, "gen-1", 5_000L)
        assertEquals(2, obsTw.maneuvers.size)
        assertNull(obsTw.currentRoad)
        assertEquals("15:42", obsTw.etaText)

        // Honest telemetry on legacy snapshot
        val snapTw = GoogleMapsNotificationParser.toSnapshot(zhTw, nowEpochMs = 1_001_000L)
        assertEquals(GpsStatus.Unknown, snapTw.gpsStatus)
        assertEquals(NetworkStatus.UNKNOWN, snapTw.networkStatus)

        // 3. zh-CN with roundabout exit number & simplified units
        val zhCn = GoogleMapsNotificationParser.parse(
            title = "前方 150 米进入环岛第 2 个出口",
            text = "建国北路",
            subText = "1 小时 8 分钟 · 24.5 公里 · 16:30 到达",
            receivedAtEpochMs = 1_000_000L,
            observedMonotonicMs = 6_000L
        )
        assertEquals(150, zhCn.distanceMeters)
        assertEquals(ManeuverType.ROUNDABOUT, zhCn.maneuver)
        assertEquals(2, zhCn.roundaboutExitNumber)
        assertEquals(4080, zhCn.remainingDurationSeconds)
        assertEquals(24500, zhCn.remainingDistanceMeters)
        assertEquals("16:30", zhCn.etaText)

        // 4. English with "Then keep left" (no distance -> UNKNOWN basis) & imperial ft/mi
        val en = GoogleMapsNotificationParser.parse(
            title = "In 500 ft, turn right",
            text = "Market St",
            subText = "18 min · 5.0 mi · 3:45 PM ETA",
            receivedAtEpochMs = 1_000_000L,
            observedMonotonicMs = 7_000L,
            extraLines = listOf("Then keep left onto Van Ness Ave")
        )
        assertEquals(152, en.distanceMeters)
        assertEquals(ManeuverType.RIGHT, en.maneuver)
        assertNotNull(en.followingTurn)
        assertEquals(ManeuverType.SLIGHT_LEFT, en.followingTurn!!.maneuver)
        assertNull(en.followingTurn!!.distanceMeters)
        assertEquals(ManeuverDistanceBasis.UNKNOWN, en.followingTurn!!.distanceBasis)
        assertEquals("3:45 PM", en.etaText)
    }

    @Test
    fun notificationParserHardensDistancesThenBoundariesRampsEtaAndArrivalCounterexamples() {
        // 1. Distance priority: when title has no distance, extract from primary text (zh-TW / zh-CN / en)
        val enBodyDist = GoogleMapsNotificationParser.parse("Turn left", "In 350 m, turn left onto Main St", "10 min · 3.2 km")
        assertEquals(350, enBodyDist.distanceMeters)
        assertEquals(ManeuverType.LEFT, enBodyDist.maneuver)

        val twBodyDist = GoogleMapsNotificationParser.parse("左轉", "前方 350 公尺 忠孝東路", "10 分鐘 · 3.2 公里")
        assertEquals(350, twBodyDist.distanceMeters)

        val cnBodyDist = GoogleMapsNotificationParser.parse("左转", "前方 350 米 建国北路", "10 分钟 · 3.2 公里")
        assertEquals(350, cnBodyDist.distanceMeters)

        // 2. Thousands separators, decimal commas, fullwidth digits, NBSP, negative rejection, sub-meter non-zero preservation
        assertEquals(1200, GoogleMapsNotificationParser.parseDistanceMeters("1,200 m"))
        assertEquals(1235, GoogleMapsNotificationParser.parseDistanceMeters("1,234.5 m"))
        assertEquals(1200, GoogleMapsNotificationParser.parseDistanceMeters("1,2 km"))
        assertEquals(1200, GoogleMapsNotificationParser.parseDistanceMeters("１．２公里"))
        assertEquals(200, GoogleMapsNotificationParser.parseDistanceMeters("200\u00A0m"))
        assertNull(GoogleMapsNotificationParser.parseDistanceMeters("-50 m"))
        assertEquals(1, GoogleMapsNotificationParser.parseDistanceMeters("0.3 m"))

        // 3. Standalone hours, overflow protection, and strict ETA validation
        assertEquals(3600, GoogleMapsNotificationParser.parseDurationSeconds("1 hr"))
        assertNull(GoogleMapsNotificationParser.parseDurationSeconds("999999999999 hr"))
        assertNull(GoogleMapsNotificationParser.extractEtaText("ETA 12:99"))
        assertNull(GoogleMapsNotificationParser.extractEtaText("25:10"))
        assertEquals("12:02 AM", GoogleMapsNotificationParser.extractEtaText("12:02 AM ETA"))

        // 4. Ramp priority, side-less ramp/U-turn honesty, negations, and street-name false positives
        assertEquals(ManeuverType.RAMP_RIGHT, GoogleMapsNotificationParser.detectManeuver("靠右上匝道"))
        assertEquals(ManeuverType.RAMP_LEFT, GoogleMapsNotificationParser.detectManeuver("向左驶入匝道"))
        assertEquals(ManeuverType.UNKNOWN, GoogleMapsNotificationParser.detectManeuver("Take exit 7"))
        assertEquals(ManeuverType.UNKNOWN, GoogleMapsNotificationParser.detectManeuver("Make a U-turn"))
        assertEquals(ManeuverType.U_TURN_LEFT, GoogleMapsNotificationParser.detectManeuver("向左迴轉"))
        assertEquals(ManeuverType.UNKNOWN, GoogleMapsNotificationParser.detectManeuver("Do not turn left"))
        assertEquals(ManeuverType.UNKNOWN, GoogleMapsNotificationParser.detectManeuver("Head Road"))
        assertEquals(ManeuverType.STRAIGHT, GoogleMapsNotificationParser.detectManeuver("Head north on Main St"))

        // 5. "Then" word-boundary (Thenard Road), inline title Then, chained Then truncation, non-nav trailing prose, Onslow Rd / 後埔路
        val thenard = GoogleMapsNotificationParser.parse("200 m turn left", "Thenard Road", null)
        assertNull("Thenard Road must NEVER be parsed as a Then clause", thenard.followingTurn)
        assertEquals("Thenard Road", thenard.nextRoadOrTitle)

        val titleThen = GoogleMapsNotificationParser.parse(
            "In 200 m turn left, then turn right onto Onslow Rd, then turn left onto Pine St",
            null,
            null
        )
        assertEquals(ManeuverType.LEFT, titleThen.maneuver)
        assertEquals(200, titleThen.distanceMeters)
        assertNotNull(titleThen.followingTurn)
        assertEquals(ManeuverType.RIGHT, titleThen.followingTurn!!.maneuver)
        assertEquals("Onslow Rd", titleThen.followingTurn!!.roadName)

        val houpu = GoogleMapsNotificationParser.parse("前方 200 公尺左轉", "忠孝路 · 接著右轉後埔路", null)
        assertEquals("後埔路", houpu.followingTurn?.roadName)

        val nonNavThen = GoogleMapsNotificationParser.parse("200 m turn left", "Main St, then you will see a sign", null)
        assertNull("Non-navigation trailing prose after Then must NOT emit a 2nd turn", nonNavThen.followingTurn)

        // 6. Strict arrival whitelist & counterexamples (zh-TW / zh-CN / en)
        assertTrue(GoogleMapsNotificationParser.isExplicitArrivalText("您已抵達目的地", "台北 101", null))
        assertTrue(GoogleMapsNotificationParser.isExplicitArrivalText("您已到达目的地", "上海中心", null))
        assertTrue(GoogleMapsNotificationParser.isExplicitArrivalText("You have arrived", "Taipei 101", null))
        assertTrue(GoogleMapsNotificationParser.isExplicitArrivalText("Arrived at Taipei 101", null, null))

        assertFalse(GoogleMapsNotificationParser.isExplicitArrivalText("即將抵達目的地", "台北 101", null))
        assertFalse(GoogleMapsNotificationParser.isExplicitArrivalText("Approaching destination", "Taipei 101", null))
        assertFalse(GoogleMapsNotificationParser.isExplicitArrivalText("您已抵達中途站", "加油站", null))
        assertFalse(GoogleMapsNotificationParser.isExplicitArrivalText("您已到达第一个途经点", "服务区", null))
        assertFalse(GoogleMapsNotificationParser.isExplicitArrivalText("Not yet arrived at the destination", "Taipei 101", null))
        assertFalse(GoogleMapsNotificationParser.isExplicitArrivalText("Last trip: Arrived at Taipei 101", "2 hours ago", null))
    }

    @Test
    fun accessibilityParserExtractsLiveBannerThenStepCurrentRoadAndRejectsFalsePositives() {
        // 1. Non-navigation Google Maps Explore screen -> returns null (ZERO fake maneuvers!)
        val exploreNodes = listOf(
            GoogleMapsAccessibilityParser.NodeTextSnapshot("搜尋這裡", null, boundsTop = 40),
            GoogleMapsAccessibilityParser.NodeTextSnapshot("探索", null, boundsTop = 660),
            GoogleMapsAccessibilityParser.NodeTextSnapshot("已儲存", null, boundsTop = 660)
        )
        assertNull(GoogleMapsAccessibilityParser.parseWindowNodes(exploreNodes, 720, "gen-1", 10_000L))

        // 2. Live Maps navigation window with top banner, "接著" 2nd turn, distinct current road pill, bottom ETA bar
        val navNodes = listOf(
            GoogleMapsAccessibilityParser.NodeTextSnapshot("320 公尺", "左轉", boundsTop = 24),
            GoogleMapsAccessibilityParser.NodeTextSnapshot("忠孝東路四段", null, boundsTop = 72),
            GoogleMapsAccessibilityParser.NodeTextSnapshot("接著 右轉 光復南路", null, boundsTop = 148),
            GoogleMapsAccessibilityParser.NodeTextSnapshot("復興南路一段", null, viewIdResourceName = "com.google.android.apps.maps:id/current_road_pill", boundsTop = 460),
            GoogleMapsAccessibilityParser.NodeTextSnapshot("14 分鐘", null, boundsTop = 610, boundsLeft = 20),
            GoogleMapsAccessibilityParser.NodeTextSnapshot("5.1 公里 · 15:48", null, boundsTop = 610, boundsLeft = 180)
        )
        val liveObs = GoogleMapsAccessibilityParser.parseWindowNodes(navNodes, 720, "gen-1", 12_000L)
        assertNotNull(liveObs)
        assertEquals(GuidanceSourceKind.GOOGLE_MAPS_ACCESSIBILITY, liveObs!!.source)
        assertEquals(2, liveObs.maneuvers.size)
        assertEquals(ManeuverType.LEFT, liveObs.maneuvers[0].maneuver)
        assertEquals(320, liveObs.maneuvers[0].distanceMeters)
        assertEquals("忠孝東路四段", liveObs.maneuvers[0].roadName)
        assertEquals(ManeuverType.RIGHT, liveObs.maneuvers[1].maneuver)
        assertEquals("光復南路", liveObs.maneuvers[1].roadName)
        assertEquals("復興南路一段", liveObs.currentRoad)
        assertEquals(840, liveObs.remainingDurationSeconds)
        assertEquals(5100, liveObs.remainingDistanceMeters)
        assertEquals("15:48", liveObs.etaText)

        // 3. "Thenard Road" in top banner MUST NOT trigger a false 2nd maneuver!
        val thenardNodes = listOf(
            GoogleMapsAccessibilityParser.NodeTextSnapshot("250 m", "Turn left", boundsTop = 24),
            GoogleMapsAccessibilityParser.NodeTextSnapshot("Thenard Road", null, boundsTop = 72),
            GoogleMapsAccessibilityParser.NodeTextSnapshot("8 min · 2.1 km", null, boundsTop = 620)
        )
        val thenardObs = GoogleMapsAccessibilityParser.parseWindowNodes(thenardNodes, 720, "gen-1", 13_000L)
        assertNotNull(thenardObs)
        assertEquals(1, thenardObs!!.maneuvers.size)
        assertEquals("Thenard Road", thenardObs.maneuvers[0].roadName)

        // 4. Arrival card MUST NOT fabricate 0 m distance and MUST reject waypoint arrival!
        val arrivalNodes = listOf(
            GoogleMapsAccessibilityParser.NodeTextSnapshot("您已抵達目的地", null, boundsTop = 40),
            GoogleMapsAccessibilityParser.NodeTextSnapshot("台北 101", null, boundsTop = 90)
        )
        val arrivalObs = GoogleMapsAccessibilityParser.parseWindowNodes(arrivalNodes, 720, "gen-1", 13_500L)
        assertNotNull(arrivalObs)
        assertTrue(arrivalObs!!.isExplicitArrival)
        assertNull("Arrival card must not fabricate 0m distance", arrivalObs.maneuvers.first().distanceMeters)

        val waypointArrivalNodes = listOf(
            GoogleMapsAccessibilityParser.NodeTextSnapshot("您已抵達中途站", null, boundsTop = 40),
            GoogleMapsAccessibilityParser.NodeTextSnapshot("加油站", null, boundsTop = 90)
        )
        assertNull(GoogleMapsAccessibilityParser.parseWindowNodes(waypointArrivalNodes, 720, "gen-1", 13_600L))

        // 5. User-opened Steps sheet (3 ordered steps) -> returns 3 maneuvers with FROM_PREVIOUS_TURN for steps 2 & 3
        val stepsNodes = listOf(
            GoogleMapsAccessibilityParser.NodeTextSnapshot("前方 250 公尺左轉 忠孝東路四段", null, boundsTop = 100),
            GoogleMapsAccessibilityParser.NodeTextSnapshot("450 公尺右轉 光復南路", null, boundsTop = 220),
            GoogleMapsAccessibilityParser.NodeTextSnapshot("600 公尺靠左 信義路五段", null, boundsTop = 340),
            GoogleMapsAccessibilityParser.NodeTextSnapshot("12 分鐘 · 4.2 公里", null, boundsTop = 630)
        )
        val stepsObs = GoogleMapsAccessibilityParser.parseWindowNodes(stepsNodes, 720, "gen-1", 14_000L)
        assertNotNull(stepsObs)
        assertEquals(3, stepsObs!!.maneuvers.size)
        assertEquals(ManeuverDistanceBasis.FROM_CURRENT_POSITION, stepsObs.maneuvers[0].distanceBasis)
        assertEquals(ManeuverDistanceBasis.FROM_PREVIOUS_TURN, stepsObs.maneuvers[1].distanceBasis)
        assertEquals(ManeuverDistanceBasis.FROM_PREVIOUS_TURN, stepsObs.maneuvers[2].distanceBasis)
        assertEquals("光復南路", stepsObs.maneuvers[1].roadName)
        assertEquals("信義路五段", stepsObs.maneuvers[2].roadName)
    }
}
