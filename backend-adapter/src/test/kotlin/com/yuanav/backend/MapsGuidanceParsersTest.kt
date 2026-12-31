/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.backend

import com.yuanav.navigation.GpsStatus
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
                text = "Test Destination",
                subText = null,
                isOngoing = false,
                category = "social"
            )
        )

        // 2. zh-TW with explicit "接著" 2nd maneuver + ETA
        val zhTw = GoogleMapsNotificationParser.parse(
            title = "前方 350 公尺左轉",
            text = "測試甲路 · 隨後 200 公尺右轉測試乙路",
            subText = "12 分鐘 · 4.2 公里 · 預計抵達 15:42",
            receivedAtEpochMs = 1_000_000L,
            observedMonotonicMs = 5_000L
        )
        assertEquals(350, zhTw.distanceMeters)
        assertEquals(ManeuverType.LEFT, zhTw.maneuver)
        assertEquals("測試甲路", zhTw.nextRoadOrTitle)
        assertEquals("15:42", zhTw.etaText)
        assertNotNull(zhTw.followingTurn)
        assertEquals(ManeuverType.RIGHT, zhTw.followingTurn!!.maneuver)
        assertEquals(200, zhTw.followingTurn!!.distanceMeters)
        assertEquals(ManeuverDistanceBasis.FROM_PREVIOUS_TURN, zhTw.followingTurn!!.distanceBasis)
        assertEquals("測試乙路", zhTw.followingTurn!!.roadName)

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
            text = "測試丙路",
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
            text = "測試甲路",
            subText = "18 min · 5.0 mi · 3:45 PM ETA",
            receivedAtEpochMs = 1_000_000L,
            observedMonotonicMs = 7_000L,
            extraLines = listOf("Then keep left onto 測試乙路")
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
        val enBodyDist = GoogleMapsNotificationParser.parse("Turn left", "In 350 m, turn left onto 測試甲路", "10 min · 3.2 km")
        assertEquals(350, enBodyDist.distanceMeters)
        assertEquals(ManeuverType.LEFT, enBodyDist.maneuver)

        val twBodyDist = GoogleMapsNotificationParser.parse("左轉", "前方 350 公尺 測試甲路", "10 分鐘 · 3.2 公里")
        assertEquals(350, twBodyDist.distanceMeters)

        val cnBodyDist = GoogleMapsNotificationParser.parse("左转", "前方 350 米 测试甲路", "10 分钟 · 3.2 公里")
        assertEquals(350, cnBodyDist.distanceMeters)

        // 2. Thousands separators, decimal commas, fullwidth digits, NBSP, negative rejection, sub-meter non-zero preservation
        assertEquals(1200, GoogleMapsNotificationParser.parseDistanceMeters("1,200 m"))
        assertEquals(1235, GoogleMapsNotificationParser.parseDistanceMeters("1,234.5 m"))
        assertEquals(1200, GoogleMapsNotificationParser.parseDistanceMeters("1,2 km"))
        assertEquals(500, GoogleMapsNotificationParser.parseDistanceMeters(".5 km"))
        assertEquals(500, GoogleMapsNotificationParser.parseDistanceMeters("0.5 千米"))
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
        assertEquals(ManeuverType.STRAIGHT, GoogleMapsNotificationParser.detectManeuver("Head north on 測試甲路"))
        assertEquals(ManeuverType.STRAIGHT, GoogleMapsNotificationParser.detectManeuver("朝測試甲路前進"))

        // 5. "Then" word-boundary, inline title Then, chained Then truncation, and non-navigation trailing prose.
        val thenWord = GoogleMapsNotificationParser.parse("200 m turn left", "Thenway 測試甲路", null)
        assertNull("Thenway must NEVER be parsed as a Then clause", thenWord.followingTurn)
        assertEquals("Thenway 測試甲路", thenWord.nextRoadOrTitle)

        val titleThen = GoogleMapsNotificationParser.parse(
            "In 200 m turn left, then turn right onto 測試乙路, then turn left onto 測試丙路",
            null,
            null
        )
        assertEquals(ManeuverType.LEFT, titleThen.maneuver)
        assertEquals(200, titleThen.distanceMeters)
        assertNotNull(titleThen.followingTurn)
        assertEquals(ManeuverType.RIGHT, titleThen.followingTurn!!.maneuver)
        assertEquals("測試乙路", titleThen.followingTurn!!.roadName)

        val followedTurn = GoogleMapsNotificationParser.parse("前方 200 公尺左轉", "測試甲路 · 隨後右轉測試乙路", null)
        assertEquals("測試乙路", followedTurn.followingTurn?.roadName)

        val nonNavThen = GoogleMapsNotificationParser.parse("200 m turn left", "測試甲路, then you will see a sign", null)
        assertNull("Non-navigation trailing prose after Then must NOT emit a 2nd turn", nonNavThen.followingTurn)

        // 6. Strict arrival whitelist & counterexamples (zh-TW / zh-CN / en)
        assertTrue(GoogleMapsNotificationParser.isExplicitArrivalText("您已抵達目的地", "測試目的地甲", null))
        assertTrue(GoogleMapsNotificationParser.isExplicitArrivalText("您已到达目的地", "測試目的地乙", null))
        assertTrue(GoogleMapsNotificationParser.isExplicitArrivalText("You have arrived", "Test Destination", null))
        assertTrue(GoogleMapsNotificationParser.isExplicitArrivalText("Arrived at Test Destination", null, null))

        assertFalse(GoogleMapsNotificationParser.isExplicitArrivalText("即將抵達目的地", "測試目的地甲", null))
        assertFalse(GoogleMapsNotificationParser.isExplicitArrivalText("Approaching destination", "Test Destination", null))
        assertFalse(GoogleMapsNotificationParser.isExplicitArrivalText("您已抵達中途站", "測試服務站", null))
        assertFalse(GoogleMapsNotificationParser.isExplicitArrivalText("您已到达第一个途经点", "測試服務站", null))
        assertFalse(GoogleMapsNotificationParser.isExplicitArrivalText("Not yet arrived at the destination", "Test Destination", null))
        assertFalse(GoogleMapsNotificationParser.isExplicitArrivalText("Last trip: Arrived at Test Destination", "2 hours ago", null))
    }

    @Test
    fun notificationParserUsesTextLinesForFirstAndThenAndKeepsEtaOnlyObservations() {
        val parsed = GoogleMapsNotificationParser.parse(
            title = "導航中",
            text = null,
            subText = null,
            receivedAtEpochMs = 1_000L,
            observedMonotonicMs = 2_000L,
            extraLines = listOf("向右轉進入測試甲路", "ETA 14:20", "隨後上匝道"),
            fieldLines = listOf(
                GoogleMapsNotificationParser.NotificationTextLine("android.textLines", 0, "向右轉進入測試甲路"),
                GoogleMapsNotificationParser.NotificationTextLine("android.textLines", 1, "ETA 14:20"),
                GoogleMapsNotificationParser.NotificationTextLine("android.textLines", 2, "隨後上匝道")
            )
        )
        assertEquals(ManeuverType.RIGHT, parsed.maneuver)
        assertEquals("測試甲路", parsed.nextRoadOrTitle)
        assertEquals("向右轉進入測試甲路", parsed.instructionText)
        assertEquals(ManeuverType.UNKNOWN, parsed.followingTurn?.maneuver)
        assertEquals("隨後上匝道", parsed.followingTurn?.rawClause)
        assertEquals("14:20", parsed.etaText)
        assertTrue(parsed.fieldProvenance.any { it.fieldName == "android.textLines" && it.index == 2 })
        assertNull(GoogleMapsNotificationParser.toGuidanceObservation(parsed, "session", 2_000L).rawSemanticSummary)

        val etaOnly = GoogleMapsNotificationParser.parse(
            title = "導航中",
            text = null,
            subText = null,
            receivedAtEpochMs = 5_000L,
            observedMonotonicMs = 6_000L,
            extraLines = listOf("ETA 14:20")
        )
        val etaObservation = GoogleMapsNotificationParser.toGuidanceObservation(etaOnly, "session", 6_000L)
        assertTrue(etaObservation.maneuvers.isEmpty())
        assertEquals("14:20", etaObservation.etaText)
        assertNull(GoogleMapsNotificationParser.extractEtaText("ETA 123:15"))
        assertNull(GoogleMapsNotificationParser.extractEtaText("ETA14:20text"))
    }

    @Test
    fun parserKeepsTextOnlyOperationsDirectionlessAndUnderstandsChineseRoundaboutOrdinals() {
        val textOnly = GoogleMapsNotificationParser.parse("導航中", "前往測試目的地甲", null)
        assertEquals(ManeuverType.UNKNOWN, textOnly.maneuver)
        assertEquals("前往測試目的地甲", textOnly.instructionText)
        assertEquals(1, GoogleMapsNotificationParser.toGuidanceObservation(textOnly, "session").maneuvers.size)

        val roundabout = GoogleMapsNotificationParser.parse("進入圓環，從第二個出口駛出", null, null)
        assertEquals(ManeuverType.ROUNDABOUT, roundabout.maneuver)
        assertEquals(2, roundabout.roundaboutExitNumber)
    }

}
