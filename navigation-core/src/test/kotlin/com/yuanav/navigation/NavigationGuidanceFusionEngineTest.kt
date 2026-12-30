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
    fun disablesCrossSourceFollowingTurnBorrowingWhenRouteRevisionIsNullAndClearsOnReroute() {
        var mono = 10_000L
        val engine = NavigationGuidanceFusionEngine(nowMonotonicMs = { mono })
        engine.startNewSession("gen-1")

        // 1. Single trusted Passive Accessibility observation carrying 3 steps renders all 3 turns + current road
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

        // 2. P0-2: With routeRevision == null, a newer 1-turn Notification MUST NOT borrow detached 2nd/3rd turns
        //    from an older accessibility observation (prevents stale turns under same road name / silent reroute)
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
        assertEquals(1, s2.maneuvers.size)
        assertNull(s2.secondManeuver)
        assertNull(s2.thirdManeuver)
        assertEquals("復興南路一段", s2.currentRoad?.value)

        // 3. Rerouting detected -> IMMEDIATELY purges all maneuvers and advances routeEpoch
        val epochBeforeReroute = s2.routeEpoch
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
        assertTrue(s3.routeEpoch > epochBeforeReroute)

        // 4. P0-2 Counterexample: Replayed stale accessibility frame right after reroute MUST NOT exit rerouting
        //    or resurrect the old 3-step sequence!
        mono += 100L
        val replayedOldA11y = a11yObs.copy(observedMonotonicMs = mono)
        val sReplay = engine.ingest(replayedOldA11y)
        assertTrue(sReplay.isRerouting)
        assertTrue(sReplay.maneuvers.isEmpty())

        // 5. Verifiable NEW post-reroute 1st maneuver exits rerouting cleanly without resurrecting old 2nd/3rd turns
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

        // 6. Honest telemetry on legacy snapshot conversion (NEVER fabricates Locked GPS or ONLINE network)
        val legacySnap = engine.toNavigationSnapshot(s4)
        assertNotNull(legacySnap)
        assertEquals(GpsStatus.Unknown, legacySnap!!.gpsStatus)
        assertEquals(NetworkStatus.UNKNOWN, legacySnap.networkStatus)
    }

    @Test
    fun revisionTransitionAToBToDelayedAPreventsStaleTurnResurrection() {
        var mono = 20_000L
        val engine = NavigationGuidanceFusionEngine(nowMonotonicMs = { mono })
        engine.startNewSession("gen-rev")

        val revA = GuidanceObservation(
            sessionId = "gen-rev",
            routeRevision = "rev-A",
            source = GuidanceSourceKind.GOOGLE_MAPS_ACCESSIBILITY,
            observedMonotonicMs = mono,
            ttlMs = GuidanceCapabilityMatrix.ACCESSIBILITY_TTL_MS,
            trustState = GuidanceTrustState.VERIFIED_LIVE,
            maneuvers = listOf(
                UpcomingManeuver(0, ManeuverType.LEFT, "Main St", null, 300, ManeuverDistanceBasis.FROM_CURRENT_POSITION, stepId = "sA1", source = GuidanceSourceKind.GOOGLE_MAPS_ACCESSIBILITY, observedMonotonicMs = mono),
                UpcomingManeuver(1, ManeuverType.RIGHT, "Old Turn B", null, 400, ManeuverDistanceBasis.FROM_PREVIOUS_TURN, stepId = "sA2", source = GuidanceSourceKind.GOOGLE_MAPS_ACCESSIBILITY, observedMonotonicMs = mono),
                UpcomingManeuver(2, ManeuverType.LEFT, "Old Turn C", null, 500, ManeuverDistanceBasis.FROM_PREVIOUS_TURN, stepId = "sA3", source = GuidanceSourceKind.GOOGLE_MAPS_ACCESSIBILITY, observedMonotonicMs = mono)
            )
        )
        assertEquals(3, engine.ingest(revA).maneuvers.size)

        // Revision switches to rev-B with the SAME 1st turn road/direction -> MUST NOT borrow B & C from rev-A!
        mono += 100L
        val revB = GuidanceObservation(
            sessionId = "gen-rev",
            routeRevision = "rev-B",
            source = GuidanceSourceKind.GOOGLE_MAPS_NOTIFICATION,
            observedMonotonicMs = mono,
            ttlMs = GuidanceCapabilityMatrix.NOTIFICATION_TTL_MS,
            trustState = GuidanceTrustState.VERIFIED_LIVE,
            maneuvers = listOf(
                UpcomingManeuver(0, ManeuverType.LEFT, "Main St", null, 280, ManeuverDistanceBasis.FROM_CURRENT_POSITION, stepId = "sB1", source = GuidanceSourceKind.GOOGLE_MAPS_NOTIFICATION, observedMonotonicMs = mono)
            )
        )
        val afterB = engine.ingest(revB)
        assertEquals("rev-B", afterB.routeRevision)
        assertEquals(1, afterB.maneuvers.size)
        assertNull(afterB.secondManeuver)

        // Delayed rev-A arrives AFTER rev-B -> MUST be rejected completely!
        mono += 50L
        val delayedRevA = revA.copy(observedMonotonicMs = mono)
        val afterDelayedA = engine.ingest(delayedRevA)
        assertEquals("rev-B", afterDelayedA.routeRevision)
        assertEquals(1, afterDelayedA.maneuvers.size)
        assertNull(afterDelayedA.secondManeuver)
    }

    @Test
    fun onReroutingDetectedClearsAllSourcesAndRejectsOutOfOrderEvents() {
        var mono = 30_000L
        val engine = NavigationGuidanceFusionEngine(nowMonotonicMs = { mono })
        engine.startNewSession("gen-ord")

        val obs1 = GuidanceObservation(
            sessionId = "gen-ord",
            source = GuidanceSourceKind.GOOGLE_MAPS_NOTIFICATION,
            observedMonotonicMs = mono,
            ttlMs = GuidanceCapabilityMatrix.NOTIFICATION_TTL_MS,
            trustState = GuidanceTrustState.VERIFIED_LIVE,
            maneuvers = listOf(
                UpcomingManeuver(0, ManeuverType.LEFT, "忠孝東路", null, 250, ManeuverDistanceBasis.FROM_CURRENT_POSITION, source = GuidanceSourceKind.GOOGLE_MAPS_NOTIFICATION, observedMonotonicMs = mono),
                UpcomingManeuver(1, ManeuverType.RIGHT, "敦化南路", null, 300, ManeuverDistanceBasis.FROM_PREVIOUS_TURN, source = GuidanceSourceKind.GOOGLE_MAPS_NOTIFICATION, observedMonotonicMs = mono)
            )
        )
        assertEquals(2, engine.ingest(obs1).maneuvers.size)

        // Out-of-order earlier timestamp from same source MUST be rejected
        val olderObs = obs1.copy(
            observedMonotonicMs = mono - 500L,
            maneuvers = listOf(
                UpcomingManeuver(0, ManeuverType.RIGHT, "舊路", null, 900, ManeuverDistanceBasis.FROM_CURRENT_POSITION, source = GuidanceSourceKind.GOOGLE_MAPS_NOTIFICATION, observedMonotonicMs = mono - 500L)
            )
        )
        assertEquals("忠孝東路", engine.ingest(olderObs).firstManeuver!!.roadName)

        // Explicit onReroutingDetected() immediately purges maneuvers and marks rerouting active
        mono += 500L
        engine.onReroutingDetected("gen-ord")
        val stateAfterReroute = engine.evaluate(mono)
        assertTrue(stateAfterReroute.isRerouting)
        assertTrue(stateAfterReroute.maneuvers.isEmpty())
    }

    @Test
    fun handlesThreeSourceConflictRejectsStandaloneOcrAndDistinguishesPartialVsCompleteExpiry() {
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

        // Three fresh sources where #1 (AA=LEFT) and #3 (Notif=RIGHT) conflict -> CONFLICTED, no arrival!
        val notifRight = GuidanceObservation(
            sessionId = "gen-2",
            source = GuidanceSourceKind.GOOGLE_MAPS_NOTIFICATION,
            observedMonotonicMs = mono,
            ttlMs = GuidanceCapabilityMatrix.NOTIFICATION_TTL_MS,
            trustState = GuidanceTrustState.VERIFIED_LIVE,
            maneuvers = listOf(
                UpcomingManeuver(0, ManeuverType.RIGHT, "路A", null, 100, ManeuverDistanceBasis.FROM_CURRENT_POSITION, source = GuidanceSourceKind.GOOGLE_MAPS_NOTIFICATION, observedMonotonicMs = mono)
            ),
            isExplicitArrival = true
        )
        engine.ingest(notifRight)

        mono += 200L
        val a11yLeft = GuidanceObservation(
            sessionId = "gen-2",
            source = GuidanceSourceKind.GOOGLE_MAPS_ACCESSIBILITY,
            observedMonotonicMs = mono,
            ttlMs = GuidanceCapabilityMatrix.ACCESSIBILITY_TTL_MS,
            trustState = GuidanceTrustState.VERIFIED_LIVE,
            maneuvers = listOf(
                UpcomingManeuver(0, ManeuverType.LEFT, "路B", null, 450, ManeuverDistanceBasis.FROM_CURRENT_POSITION, source = GuidanceSourceKind.GOOGLE_MAPS_ACCESSIBILITY, observedMonotonicMs = mono),
                UpcomingManeuver(1, ManeuverType.LEFT, "松仁路", null, 300, ManeuverDistanceBasis.FROM_PREVIOUS_TURN, source = GuidanceSourceKind.GOOGLE_MAPS_ACCESSIBILITY, observedMonotonicMs = mono)
            )
        )
        engine.ingest(a11yLeft)

        mono += 200L
        val aaLeft = GuidanceObservation(
            sessionId = "gen-2",
            source = GuidanceSourceKind.ANDROID_AUTO_CHANNEL_10,
            observedMonotonicMs = mono,
            ttlMs = GuidanceCapabilityMatrix.AA_CHANNEL10_TTL_MS,
            trustState = GuidanceTrustState.VERIFIED_LIVE,
            maneuvers = listOf(
                UpcomingManeuver(0, ManeuverType.LEFT, "路B", null, 450, ManeuverDistanceBasis.FROM_CURRENT_POSITION, source = GuidanceSourceKind.ANDROID_AUTO_CHANNEL_10, observedMonotonicMs = mono)
            )
        )
        val conflicted = engine.ingest(aaLeft)
        assertEquals(GuidanceTrustState.CONFLICTED, conflicted.trustState)
        assertNotNull(conflicted.conflictNote)
        assertFalse("Conflicted state must never emit explicit arrival", conflicted.isExplicitArrival)
        assertTrue("Conflicting sources with no agreed road/distance must produce empty maneuvers", conflicted.maneuvers.isEmpty())

        // P1-4 Partial Expiry vs Complete Expiry:
        // Start clean session with Accessibility (TTL 20s) + Notification (TTL 35s)
        engine.startNewSession("gen-expiry")
        val a11yBase = GuidanceObservation(
            sessionId = "gen-expiry",
            source = GuidanceSourceKind.GOOGLE_MAPS_ACCESSIBILITY,
            observedMonotonicMs = mono,
            ttlMs = GuidanceCapabilityMatrix.ACCESSIBILITY_TTL_MS,
            trustState = GuidanceTrustState.VERIFIED_LIVE,
            maneuvers = listOf(
                UpcomingManeuver(0, ManeuverType.LEFT, "忠孝東路", null, 300, ManeuverDistanceBasis.FROM_CURRENT_POSITION, source = GuidanceSourceKind.GOOGLE_MAPS_ACCESSIBILITY, observedMonotonicMs = mono)
            )
        )
        engine.ingest(a11yBase)
        mono += 1_000L
        val notifBase = GuidanceObservation(
            sessionId = "gen-expiry",
            source = GuidanceSourceKind.GOOGLE_MAPS_NOTIFICATION,
            observedMonotonicMs = mono,
            ttlMs = GuidanceCapabilityMatrix.NOTIFICATION_TTL_MS,
            trustState = GuidanceTrustState.VERIFIED_LIVE,
            maneuvers = listOf(
                UpcomingManeuver(0, ManeuverType.LEFT, "忠孝東路", null, 280, ManeuverDistanceBasis.FROM_CURRENT_POSITION, source = GuidanceSourceKind.GOOGLE_MAPS_NOTIFICATION, observedMonotonicMs = mono)
            )
        )
        engine.ingest(notifBase)

        // Advance +21s: Accessibility expired, Notification STILL fresh -> staleCleared=true, allTrustedExpired=false, 1st turn preserved!
        mono += 21_000L
        val partialExpired = engine.evaluate(mono)
        assertTrue(partialExpired.staleCleared)
        assertFalse(partialExpired.allTrustedExpired)
        assertEquals("忠孝東路", partialExpired.firstManeuver!!.roadName)
        assertEquals(280, partialExpired.firstManeuver!!.distanceMeters)

        // Advance +20s more (past Notification 35s TTL): ALL trusted sources expired!
        mono += 20_000L
        val allExpired1 = engine.evaluate(mono)
        assertTrue(allExpired1.allTrustedExpired)
        assertEquals(GuidanceTrustState.STALE, allExpired1.trustState)
        assertTrue(allExpired1.maneuvers.isEmpty())

        // Second consecutive evaluate() (e.g. health tick after UI render) STILL sees allTrustedExpired=true!
        val allExpired2 = engine.evaluate(mono)
        assertTrue(allExpired2.allTrustedExpired)
        assertEquals(GuidanceTrustState.STALE, allExpired2.trustState)
    }

    @Test
    fun capacityPolicyMatrixCoversAuto123AcrossZeroToThreeRealTurns() {
        val limits = listOf(
            "AUTO" to Pair(true, 3),
            "ONE" to Pair(false, 1),
            "TWO" to Pair(true, 2),
            "THREE" to Pair(true, 3)
        )
        // Spacious viewport (512x760dp @ 150%)
        for ((name, cfg) in limits) {
            val (allowMulti, maxTurns) = cfg
            for (dataCount in 0..3) {
                val hasSecond = dataCount >= 2
                val hasThird = dataCount >= 3
                val plan = GuidancePanelCapacityPolicy.compute(
                    GuidancePanelCapacityPolicy.PanelBudget(
                        availableWidthDp = 512,
                        availableHeightDp = 760,
                        panelFontMultiplier = 1.5f,
                        allowMultiManeuvers = allowMulti,
                        hasRealSecondTurn = hasSecond,
                        hasRealThirdTurn = hasThird,
                        hasRealCurrentRoad = true,
                        hasRealTripSummary = true,
                        maxManeuvers = maxTurns
                    )
                )
                assertTrue("$name/$dataCount: 1st turn always planned", plan.showFirstTurn)
                val expectSecond = maxTurns >= 2 && hasSecond
                val expectThird = maxTurns >= 3 && hasSecond && hasThird
                assertEquals("$name/$dataCount: showSecondTurn", expectSecond, plan.showSecondTurn)
                assertEquals("$name/$dataCount: showThirdTurn", expectThird, plan.showThirdTurn)
            }
        }

        // Guard: 3rd turn present while 2nd turn missing -> NEVER displays 3rd turn
        val missingSecond = GuidancePanelCapacityPolicy.compute(
            GuidancePanelCapacityPolicy.PanelBudget(
                availableWidthDp = 512,
                availableHeightDp = 760,
                panelFontMultiplier = 1.25f,
                allowMultiManeuvers = true,
                hasRealSecondTurn = false,
                hasRealThirdTurn = true,
                hasRealCurrentRoad = true,
                hasRealTripSummary = true,
                maxManeuvers = 3
            )
        )
        assertFalse(missingSecond.showSecondTurn)
        assertFalse(missingSecond.showThirdTurn)

        // Cramped 800x480 narrow split pane (280x360dp @ 200%) -> ALWAYS shows 1st turn, collapses lower-priority cards cleanly!
        val cramped = GuidancePanelCapacityPolicy.compute(
            GuidancePanelCapacityPolicy.PanelBudget(
                availableWidthDp = 280,
                availableHeightDp = 360,
                panelFontMultiplier = 2.0f,
                hasRealSecondTurn = true,
                hasRealThirdTurn = true,
                hasRealCurrentRoad = true,
                hasRealTripSummary = true,
                maxManeuvers = 3
            )
        )
        assertTrue(cramped.showFirstTurn)
        assertFalse(cramped.showThirdTurn)
        assertTrue(cramped.effectivePanelFontScale <= 1.35f)
        assertEquals(2, cramped.nextTurnRoadMaxLines)
    }
}
