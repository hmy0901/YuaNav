/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationCoordinatorTest {

    private val destTaipei101 = NavigationCoordinator.DestinationContext(
        label = "台北 101",
        query = "Taipei 101",
        lat = 25.03396,
        lng = 121.56447,
        hasIntermediateWaypoints = false
    )

    private val destWithWaypoint = destTaipei101.copy(
        label = "台北車站 → 台北 101",
        hasIntermediateWaypoints = true
    )

    private val destAirport = NavigationCoordinator.DestinationContext(
        label = "桃園機場第一航廈",
        query = "Taoyuan Airport T1",
        lat = 25.0802,
        lng = 121.2342,
        hasIntermediateWaypoints = false
    )

    private val aaReadyFgCaps = NavigationCoordinator.EnvironmentCapabilities(
        aaSelfModeReady = true,
        nativeGoogleMapsReady = true,
        notificationAccessGranted = true,
        yuaNavInForeground = true
    )

    private val aaReadyBgCaps = aaReadyFgCaps.copy(yuaNavInForeground = false)

    @Test
    fun aaDefaultModeAutoStartsDeduplicatesMessageAndReturnsOnVerifiedArrival() {
        var clock = 1_000_000L
        val coord = NavigationCoordinator(nowMs = { clock })
        val policy = NavigationCoordinator.Policy(
            defaultMode = NavigationCoordinator.DefaultNavMode.AA_SELF_MODE,
            autoStartOnBleReceive = true,
            autoReturnHomeOnArrival = true,
            arrivalReturnDelaySeconds = 3
        )

        // 1. Incoming BLE share starts resolution
        val a1 = coord.onIncomingBleShare(
            NavigationCoordinator.IncomingShare("msg-001", "Taipei 101", "https://maps.app.goo.gl/abc", "peer-1")
        )
        assertTrue(a1.single() is NavigationCoordinator.Action.StartResolve)
        val gen1 = (a1.single() as NavigationCoordinator.Action.StartResolve).generation

        // 2. Duplicate messageId (retry/reconnect/ACK replay) MUST NOT re-trigger
        val dup = coord.onIncomingBleShare(
            NavigationCoordinator.IncomingShare("msg-001", "Taipei 101", "https://maps.app.goo.gl/abc", "peer-1")
        )
        assertTrue(dup.isEmpty())

        // 3. Resolved destination auto-launches AA Self-Mode without chooser dialog
        val a2 = coord.onDestinationResolved(gen1, destTaipei101, policy, aaReadyFgCaps)
        assertTrue(a2.any { it is NavigationCoordinator.Action.LaunchAaSelfMode })
        assertEquals(NavigationCoordinator.State.STARTING, coord.snapshot().state)

        // 4. AA projecting -> NAVIGATING
        coord.onAaSessionState(gen1, "projecting", null, policy, aaReadyFgCaps)
        assertEquals(NavigationCoordinator.State.NAVIGATING, coord.snapshot().state)

        // 5. Approach final destination (EVENT_DESTINATION <= 50m) then clean AA STOP within 15s -> ARRIVED + 3s return timer
        clock += 5_000L
        val approach = coord.onAaNavigationTelemetry(
            generation = gen1,
            maneuver = ManeuverType.ARRIVE,
            distanceMeters = 25,
            remainingDistanceMeters = 30,
            isStopSignal = false,
            isExplicitArrivedText = false,
            isRerouting = false,
            policy = policy,
            caps = aaReadyFgCaps
        )
        assertTrue(approach.isEmpty())
        assertEquals(NavigationCoordinator.State.NAVIGATING, coord.snapshot().state)

        clock += 4_000L
        val arrived = coord.onAaNavigationTelemetry(
            generation = gen1,
            maneuver = ManeuverType.UNKNOWN,
            distanceMeters = null,
            remainingDistanceMeters = null,
            isStopSignal = true,
            isExplicitArrivedText = false,
            isRerouting = false,
            policy = policy,
            caps = aaReadyFgCaps
        )
        val sched = arrived.filterIsInstance<NavigationCoordinator.Action.ScheduleReturnHome>().single()
        assertEquals(3_000L, sched.delayMs)
        assertEquals(NavigationCoordinator.State.ARRIVED, coord.snapshot().state)

        // 6. Countdown fires -> direct foreground return to IDLE, ready for next BLE share
        val returned = coord.onReturnHomeTimerFired(gen1, aaReadyFgCaps)
        assertTrue(returned.any { it is NavigationCoordinator.Action.ReturnHomeDirectly })
        assertEquals(NavigationCoordinator.State.IDLE, coord.snapshot().state)

        // 7. Next BLE share starts fresh generation cleanly
        val aNext = coord.onIncomingBleShare(
            NavigationCoordinator.IncomingShare("msg-002", "Airport", "https://maps.app.goo.gl/xyz", "peer-1")
        )
        val gen2 = (aNext.single() as NavigationCoordinator.Action.StartResolve).generation
        assertEquals(gen1 + 1L, gen2)
    }

    @Test
    fun plainStopDisconnectTimeoutRerouteAndWaypointNeverFalseTriggerArrival() {
        var clock = 2_000_000L
        val coord = NavigationCoordinator(nowMs = { clock })
        val policy = NavigationCoordinator.Policy(defaultMode = NavigationCoordinator.DefaultNavMode.AA_SELF_MODE)

        // Waypoint destination MUST NOT trigger arrival even on explicit ARRIVE 0m
        val s1 = coord.onIncomingBleShare(NavigationCoordinator.IncomingShare("m-wp", "wp", null, "p1"))
        val g1 = (s1.single() as NavigationCoordinator.Action.StartResolve).generation
        coord.onDestinationResolved(g1, destWithWaypoint, policy, aaReadyFgCaps)
        coord.onAaSessionState(g1, "projecting", null, policy, aaReadyFgCaps)

        val wpActions = coord.onAaNavigationTelemetry(
            generation = g1,
            maneuver = ManeuverType.ARRIVE,
            distanceMeters = 0,
            remainingDistanceMeters = 0,
            isStopSignal = false,
            isExplicitArrivedText = true,
            isRerouting = false,
            policy = policy,
            caps = aaReadyFgCaps
        )
        assertTrue(wpActions.isEmpty())
        assertEquals(NavigationCoordinator.State.NAVIGATING, coord.snapshot().state)

        // Rerouting -> REROUTING (not ARRIVED)
        coord.onAaNavigationTelemetry(
            g1, ManeuverType.LEFT, 120, 3000, isStopSignal = false,
            isExplicitArrivedText = false, isRerouting = true, policy = policy, caps = aaReadyFgCaps
        )
        assertEquals(NavigationCoordinator.State.REROUTING, coord.snapshot().state)

        // Telemetry timeout -> TEMPORARILY_DISCONNECTED (not ARRIVED)
        coord.onTelemetryStaleTimeout(g1)
        assertEquals(NavigationCoordinator.State.TEMPORARILY_DISCONNECTED, coord.snapshot().state)

        // Disconnect (link_lost) -> TEMPORARILY_DISCONNECTED (not ARRIVED)
        coord.onAaSessionState(g1, "disconnected", "link_lost", policy, aaReadyFgCaps)
        assertEquals(NavigationCoordinator.State.TEMPORARILY_DISCONNECTED, coord.snapshot().state)

        // Plain STOP without prior final destination confirmation -> ENDED_WITHOUT_CONFIRMED_ARRIVAL (NEVER ARRIVED!)
        val stopActions = coord.onAaNavigationTelemetry(
            g1, ManeuverType.UNKNOWN, null, null, isStopSignal = true,
            isExplicitArrivedText = false, isRerouting = false, policy = policy, caps = aaReadyFgCaps
        )
        assertFalse(stopActions.any { it is NavigationCoordinator.Action.ScheduleReturnHome })
        assertEquals(NavigationCoordinator.State.ENDED_WITHOUT_CONFIRMED_ARRIVAL, coord.snapshot().state)
    }

    @Test
    fun replaceDestinationIgnoresStaleOldGenerationEventsAndCancelsReturnCountdown() {
        var clock = 3_000_000L
        val coord = NavigationCoordinator(nowMs = { clock })
        val policy = NavigationCoordinator.Policy(
            defaultMode = NavigationCoordinator.DefaultNavMode.AA_SELF_MODE,
            confirmReplaceWhileNavigating = true,
            arrivalReturnDelaySeconds = 5
        )

        val s1 = coord.onIncomingBleShare(NavigationCoordinator.IncomingShare("m1", "101", null, "p1"))
        val g1 = (s1.single() as NavigationCoordinator.Action.StartResolve).generation
        coord.onDestinationResolved(g1, destTaipei101, policy, aaReadyFgCaps)
        coord.onAaSessionState(g1, "projecting", null, policy, aaReadyFgCaps)

        // New share arrives while navigating -> asks confirmation (does NOT disrupt g1 yet)
        val s2 = coord.onIncomingBleShare(NavigationCoordinator.IncomingShare("m2", "Airport", null, "p1"))
        val g2 = (s2.single() as NavigationCoordinator.Action.StartResolve).generation
        val prompt = coord.onDestinationResolved(g2, destAirport, policy, aaReadyFgCaps)
        assertTrue(prompt.any { it is NavigationCoordinator.Action.PromptReplaceConfirmation })
        assertEquals(g1, coord.snapshot().sessionGeneration)

        // Rejecting replacement keeps active Taipei 101 session untouched
        val reject = coord.onReplaceConfirmationDecision(false, policy, aaReadyFgCaps)
        assertTrue(reject.isEmpty())
        assertEquals(destTaipei101, coord.snapshot().activeDestination)

        // Accept next replacement
        val s3 = coord.onIncomingBleShare(NavigationCoordinator.IncomingShare("m3", "Airport", null, "p1"))
        val g3 = (s3.single() as NavigationCoordinator.Action.StartResolve).generation
        coord.onDestinationResolved(g3, destAirport, policy, aaReadyFgCaps)
        val accepted = coord.onReplaceConfirmationDecision(true, policy, aaReadyFgCaps)
        assertTrue(accepted.any { it is NavigationCoordinator.Action.LaunchAaSelfMode })
        val activeGen = coord.snapshot().sessionGeneration
        assertTrue(activeGen > g1)

        // Delayed ARRIVED from old generation g1 MUST BE IGNORED
        val stale = coord.onAaNavigationTelemetry(
            g1, ManeuverType.ARRIVE, 0, 0, isStopSignal = false,
            isExplicitArrivedText = true, isRerouting = false, policy = policy, caps = aaReadyFgCaps
        )
        assertTrue(stale.isEmpty())
        assertEquals(NavigationCoordinator.State.STARTING, coord.snapshot().state)

        // Trigger arrival on activeGen, then navigation resumes -> cancels pending return timer!
        coord.onAaSessionState(activeGen, "projecting", null, policy, aaReadyFgCaps)
        val arr = coord.onAaNavigationTelemetry(
            activeGen, ManeuverType.ARRIVE, 0, 0, isStopSignal = false,
            isExplicitArrivedText = true, isRerouting = false, policy = policy, caps = aaReadyFgCaps
        )
        assertTrue(arr.any { it is NavigationCoordinator.Action.ScheduleReturnHome })
        assertTrue(coord.snapshot().returnCountdownActive)

        val resumed = coord.onAaNavigationTelemetry(
            activeGen, ManeuverType.RIGHT, 400, 1200, isStopSignal = false,
            isExplicitArrivedText = false, isRerouting = false, policy = policy, caps = aaReadyFgCaps
        )
        assertTrue(resumed.any { it is NavigationCoordinator.Action.CancelScheduledReturnHome })
        assertFalse(coord.snapshot().returnCountdownActive)
        assertEquals(NavigationCoordinator.State.NAVIGATING, coord.snapshot().state)
    }

    @Test
    fun nativeGoogleMapsModeRespectsBackgroundLaunchRestrictionAndManualFallbackPolicy() {
        var clock = 4_000_000L
        val coord = NavigationCoordinator(nowMs = { clock })

        // AA unavailable with fallback=false -> MUST surface error, NEVER silently launch Maps!
        val strictAaPolicy = NavigationCoordinator.Policy(
            defaultMode = NavigationCoordinator.DefaultNavMode.AA_SELF_MODE,
            fallbackToNativeMapsOnAaFailure = false
        )
        val noAaCaps = aaReadyBgCaps.copy(aaSelfModeReady = false)
        val s0 = coord.onIncomingBleShare(NavigationCoordinator.IncomingShare("m-no-aa", "101", null, "p1"))
        val g0 = (s0.single() as NavigationCoordinator.Action.StartResolve).generation
        val err = coord.onDestinationResolved(g0, destTaipei101, strictAaPolicy, noAaCaps)
        assertTrue(err.any { it is NavigationCoordinator.Action.SurfaceError })
        assertFalse(err.any { it is NavigationCoordinator.Action.LaunchNativeMaps })

        // Expired & cancelled shares ignored
        assertTrue(
            coord.onIncomingBleShare(
                NavigationCoordinator.IncomingShare("m-exp", "101", null, "p1", expiresAtEpochMs = clock - 1)
            ).isEmpty()
        )
        assertTrue(
            coord.onIncomingBleShare(
                NavigationCoordinator.IncomingShare("m-can", "101", null, "p1", isCancelled = true)
            ).isEmpty()
        )

        // Google Maps Native mode auto-starts and respects Android 10-17 BAL when backgrounded
        val mapsPolicy = NavigationCoordinator.Policy(
            defaultMode = NavigationCoordinator.DefaultNavMode.GOOGLE_MAPS_NATIVE,
            autoStartOnBleReceive = true,
            autoReturnHomeOnArrival = true,
            arrivalReturnDelaySeconds = 0
        )
        val s1 = coord.onIncomingBleShare(NavigationCoordinator.IncomingShare("m-maps", "101", null, "p1"))
        val g1 = (s1.single() as NavigationCoordinator.Action.StartResolve).generation
        val launch = coord.onDestinationResolved(g1, destTaipei101, mapsPolicy, aaReadyBgCaps)
        assertTrue(launch.any { it is NavigationCoordinator.Action.LaunchNativeMaps })

        // Explicit arrival notification while YuaNav is backgrounded -> posts safe BAL return notification
        val bgReturn = coord.onNativeMapsNotificationUpdate(
            generation = g1,
            isExplicitArrivalText = true,
            isRerouting = false,
            policy = mapsPolicy,
            caps = aaReadyBgCaps
        )
        assertTrue(bgReturn.any { it is NavigationCoordinator.Action.PostReturnHomeNotification })
        assertFalse(bgReturn.any { it is NavigationCoordinator.Action.ReturnHomeDirectly })
        assertEquals(NavigationCoordinator.State.IDLE, coord.snapshot().state)
    }

    @Test
    fun manualUserExitDistinctFromArrivalAndRespectsManualCancelReturnSetting() {
        val coord = NavigationCoordinator()
        val policy = NavigationCoordinator.Policy(
            defaultMode = NavigationCoordinator.DefaultNavMode.AA_SELF_MODE,
            autoReturnHomeOnManualCancel = false
        )
        val s1 = coord.onIncomingBleShare(NavigationCoordinator.IncomingShare("m-exit", "101", null, "p1"))
        val g1 = (s1.single() as NavigationCoordinator.Action.StartResolve).generation
        coord.onDestinationResolved(g1, destTaipei101, policy, aaReadyFgCaps)
        coord.onAaSessionState(g1, "projecting", null, policy, aaReadyFgCaps)

        val exitActions = coord.onAaSessionState(g1, "disconnected", "user_exit", policy, aaReadyFgCaps)
        assertEquals(NavigationCoordinator.State.CANCELLED, coord.snapshot().state)
        assertFalse(exitActions.any { it is NavigationCoordinator.Action.ReturnHomeDirectly })
    }
}
