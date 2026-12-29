/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.backend

import com.yuanav.navigation.GuidanceSourceKind
import com.yuanav.navigation.ManeuverDistanceBasis
import com.yuanav.navigation.ManeuverType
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

        // 5. Arrival strictness: proximity is NEVER arrival, explicit arrival IS arrival
        assertFalse(GoogleMapsNotificationParser.isExplicitArrivalText("即將抵達目的地", "台北 101", null))
        assertFalse(GoogleMapsNotificationParser.isExplicitArrivalText("Approaching destination", "Taipei 101", null))
        assertTrue(GoogleMapsNotificationParser.isExplicitArrivalText("您已抵達目的地", "台北 101", null))
        assertTrue(GoogleMapsNotificationParser.isExplicitArrivalText("You have arrived", "Taipei 101", null))
    }

    @Test
    fun accessibilityParserExtractsLiveBannerThenStepCurrentRoadAndIgnoresExploreScreen() {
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

        // 3. User-opened Steps sheet (3 ordered steps) -> returns 3 maneuvers with FROM_PREVIOUS_TURN for steps 2 & 3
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
