/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationGuidanceFusionEngineTest {

    @Test
    fun fusesNotificationAndPassiveAccessibilityForThreeTurnsAndClearsOnRerouteOrDivergence() {
        var mono = 10_000L
        val engine = NavigationGuidanceFusionEngine(nowMonotonicMs = { mono })
        engine.startNewSession("gen-1")

        // 1. Passive Accessibility observes 3 ordered steps + distinct current road
        val a11yObs = GuidanceObservation(
            sessionId = "gen-1",
            routeRevision = null,
            source = GuidanceSourceKind.GOOGLE_MAPS_ACCESSIBILITY,
            observedMonotonicMs = mono,
            ttlMs = GuidanceCapabilityMatrix.ACCESSIBILITY_TTL_MS,
            trustState = GuidanceTrustState.VERIFIED_LIVE,
            maneuvers = listOf(
                UpcomingManeuver(0, ManeuverType.LEFT, "忠孝東路四段", "左轉忠孝東路四段", 350, ManeuverDistanceBasis.FROM_CURRENT_POSITION, source = GuidanceSourceKind.GOOGLE_MAPS_ACCESSIBILITY, observedMonotonicMs = mono),
                UpcomingManeuver(1, ManeuverType.RIGHT, "光復南路", "右轉光復南路", 450, ManeuverDistanceBasis.FROM_PREVIOUS_TURN, source = GuidanceSourceKind.GOOGLE_MAPS_ACCESSIBILITY, observedMonotonicMs = mono),
                UpcomingManeuver(2, ManeuverType.SLIGHT_LEFT, "信義路五段", "靠左信義路五段", 600, ManeuverDistanceBasis.FROM_PREVIOUS_TURN, source = GuidanceSourceKind.GOOGLE_MAPS_ACCESSIBILITY, observedMonotonicMs = mono)
            ),
            currentRoad = "復興南路一段",
            etaText = "15:42",
            remainingDistanceMeters = 4200,
            remainingDurationSeconds = 720
        )
        val s1 = engine.ingest(a11yObs)
        assertEquals(3, s1.maneuvers.size)
        assertEquals(ManeuverDistanceBasis.FROM_CURRENT_POSITION, s1.firstManeuver!!.distanceBasis)
        assertEquals(ManeuverDistanceBasis.FROM_PREVIOUS_TURN, s1.secondManeuver!!.distanceBasis)
        assertEquals("光復南路", s1.secondManeuver!!.roadName)
        assertEquals("信義路五段", s1.thirdManeuver!!.roadName)
        assertEquals("復興南路一段", s1.currentRoad?.value)

        // 2. Notification updates live distance (280m) for the SAME 1st turn -> keeps verified 2nd & 3rd turns!
        mono += 2_000L
        val notifObs = GuidanceObservation(
            sessionId = "gen-1",
            routeRevision = null,
            source = GuidanceSourceKind.GOOGLE_MAPS_NOTIFICATION,
            observedMonotonicMs = mono,
            ttlMs = GuidanceCapabilityMatrix.NOTIFICATION_TTL_MS,
            trustState = GuidanceTrustState.VERIFIED_LIVE,
            maneuvers = listOf(
                UpcomingManeuver(0, ManeuverType.LEFT, "忠孝東路四段", "前方 280 公尺左轉", 280, ManeuverDistanceBasis.FROM_CURRENT_POSITION, source = GuidanceSourceKind.GOOGLE_MAPS_NOTIFICATION, observedMonotonicMs = mono)
            ),
            currentRoad = "忠孝東路四段", // Must be rejected on notification when identical to next road!
            remainingDistanceMeters = 4130,
            remainingDurationSeconds = 700
        )
        val s2 = engine.ingest(notifObs)
        assertEquals(280, s2.firstManeuver!!.distanceMeters)
        assertEquals(3, s2.maneuvers.size)
        assertEquals("復興南路一段", s2.currentRoad?.value) // Preserved from trusted accessibility, not overwritten by nextTurn!

        // 3. Rerouting detected -> IMMEDIATELY purges 2nd & 3rd maneuvers!
        mono += 2_000L
        val rerouteObs = GuidanceObservation(
            sessionId = "gen-1",
            source = GuidanceSourceKind.GOOGLE_MAPS_NOTIFICATION,
            observedMonotonicMs = mono,
            ttlMs = GuidanceCapabilityMatrix.NOTIFICATION_TTL_MS,
            trustState = GuidanceTrustState.PARTIAL_LIVE,
            isRerouting = true
        )
        val s3 = engine.ingest(rerouteObs)
        assertTrue(s3.isRerouting)
        assertTrue(s3.maneuvers.isEmpty())

        // 4. New route 1st maneuver arrives after reroute -> NEVER resurrects old 2nd/3rd maneuvers!
        mono += 3_000L
        val postRerouteObs = GuidanceObservation(
            sessionId = "gen-1",
            source = GuidanceSourceKind.GOOGLE_MAPS_NOTIFICATION,
            observedMonotonicMs = mono,
            ttlMs = GuidanceCapabilityMatrix.NOTIFICATION_TTL_MS,
            trustState = GuidanceTrustState.VERIFIED_LIVE,
            maneuvers = listOf(
                UpcomingManeuver(0, ManeuverType.RIGHT, "仁愛路四段", "前方 400 公尺右轉", 400, ManeuverDistanceBasis.FROM_CURRENT_POSITION, source = GuidanceSourceKind.GOOGLE_MAPS_NOTIFICATION, observedMonotonicMs = mono)
            )
        )
        val s4 = engine.ingest(postRerouteObs)
        assertFalse(s4.isRerouting)
        assertEquals(1, s4.maneuvers.size)
        assertEquals("仁愛路四段", s4.firstManeuver!!.roadName)
        assertNull(s4.secondManeuver)
        assertNull(s4.thirdManeuver)
    }

    @Test
    fun handlesDirectionalConflictRejectsStandaloneOcrAndExpiresStaleTtl() {
        var mono = 50_000L
        val engine = NavigationGuidanceFusionEngine(nowMonotonicMs = { mono })
        engine.startNewSession("gen-2")

        // Experimental OCR alone MUST NEVER emit unverified live maneuvers!
        val ocrOnly = GuidanceObservation(
            sessionId = "gen-2",
            source = GuidanceSourceKind.LOCAL_OCR_EXPERIMENTAL,
            observedMonotonicMs = mono,
            ttlMs = GuidanceCapabilityMatrix.OCR_EXPERIMENTAL_TTL_MS,
            trustState = GuidanceTrustState.DEGRADED_LOW_CONFIDENCE,
            maneuvers = listOf(
                UpcomingManeuver(0, ManeuverType.LEFT, "OCR猜測路", null, 150, ManeuverDistanceBasis.FROM_CURRENT_POSITION, source = GuidanceSourceKind.LOCAL_OCR_EXPERIMENTAL, observedMonotonicMs = mono, trustState = GuidanceTrustState.DEGRADED_LOW_CONFIDENCE)
            )
        )
        val sOcr = engine.ingest(ocrOnly)
        assertTrue(sOcr.maneuvers.isEmpty())
        assertNull(sOcr.primarySource)

        // Two trusted native sources report contradictory turn directions simultaneously -> degrades to CONFLICTED & drops arrow/2nd turn
        val notifLeft = GuidanceObservation(
            sessionId = "gen-2",
            source = GuidanceSourceKind.GOOGLE_MAPS_NOTIFICATION,
            observedMonotonicMs = mono,
            ttlMs = GuidanceCapabilityMatrix.NOTIFICATION_TTL_MS,
            trustState = GuidanceTrustState.VERIFIED_LIVE,
            maneuvers = listOf(
                UpcomingManeuver(0, ManeuverType.LEFT, "忠孝東路四段", null, 200, ManeuverDistanceBasis.FROM_CURRENT_POSITION, source = GuidanceSourceKind.GOOGLE_MAPS_NOTIFICATION, observedMonotonicMs = mono)
            )
        )
        engine.ingest(notifLeft)

        mono += 500L
        val a11yRight = GuidanceObservation(
            sessionId = "gen-2",
            source = GuidanceSourceKind.GOOGLE_MAPS_ACCESSIBILITY,
            observedMonotonicMs = mono,
            ttlMs = GuidanceCapabilityMatrix.ACCESSIBILITY_TTL_MS,
            trustState = GuidanceTrustState.VERIFIED_LIVE,
            maneuvers = listOf(
                UpcomingManeuver(0, ManeuverType.RIGHT, "忠孝東路四段", null, 210, ManeuverDistanceBasis.FROM_CURRENT_POSITION, source = GuidanceSourceKind.GOOGLE_MAPS_ACCESSIBILITY, observedMonotonicMs = mono),
                UpcomingManeuver(1, ManeuverType.LEFT, "松仁路", null, 300, ManeuverDistanceBasis.FROM_PREVIOUS_TURN, source = GuidanceSourceKind.GOOGLE_MAPS_ACCESSIBILITY, observedMonotonicMs = mono)
            )
        )
        val conflicted = engine.ingest(a11yRight)
        assertEquals(GuidanceTrustState.CONFLICTED, conflicted.trustState)
        assertNotNull(conflicted.conflictNote)
        assertEquals(ManeuverType.UNKNOWN, conflicted.firstManeuver!!.maneuver)
        assertNull(conflicted.secondManeuver)

        // Advance past Notification TTL (35s) -> stale guidance cleared completely
        mono += 40_000L
        val expired = engine.evaluate(mono)
        assertTrue(expired.staleCleared)
        assertEquals(GuidanceTrustState.STALE, expired.trustState)
        assertTrue(expired.maneuvers.isEmpty())
    }

    @Test
    fun capacityPolicyAlwaysKeepsFirstTurnAndAdaptsSecondThirdTurnsToWindowBudget() {
        // Spacious Tab S9 right split pane (512x760dp @ 150%) -> fits all 3 maneuvers + summary + current road
        val spacious = GuidancePanelCapacityPolicy.compute(
            GuidancePanelCapacityPolicy.PanelBudget(
                availableWidthDp = 512,
                availableHeightDp = 760,
                panelFontMultiplier = 1.5f,
                hasRealSecondTurn = true,
                hasRealThirdTurn = true,
                hasRealCurrentRoad = true,
                hasRealTripSummary = true
            )
        )
        assertTrue(spacious.showFirstTurn)
        assertTrue(spacious.showSecondTurn)
        assertTrue(spacious.showThirdTurn)
        assertTrue(spacious.showTripSummary)
        assertTrue(spacious.showCurrentRoad)

        // Cramped 800x480 narrow split pane (280x360dp @ 200%) -> ALWAYS shows 1st turn, collapses lower-priority cards cleanly!
        val cramped = GuidancePanelCapacityPolicy.compute(
            GuidancePanelCapacityPolicy.PanelBudget(
                availableWidthDp = 280,
                availableHeightDp = 360,
                panelFontMultiplier = 2.0f,
                hasRealSecondTurn = true,
                hasRealThirdTurn = true,
                hasRealCurrentRoad = true,
                hasRealTripSummary = true
            )
        )
        assertTrue(cramped.showFirstTurn)
        assertFalse(cramped.showThirdTurn)
        assertTrue(cramped.effectivePanelFontScale <= 1.35f)
        assertEquals(2, cramped.nextTurnRoadMaxLines)
    }
}
