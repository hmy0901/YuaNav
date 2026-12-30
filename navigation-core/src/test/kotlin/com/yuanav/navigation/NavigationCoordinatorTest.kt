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

    private val destTainan = NavigationCoordinator.DestinationContext(
        label = "台南車站",
        query = "Tainan Station",
        lat = 22.9971,
        lng = 120.2129,
        hasIntermediateWaypoints = false
    )

    private val mapsOnlySplitCaps = NavigationCoordinator.EnvironmentCapabilities(
        aaSelfModeReady = false,
        nativeGoogleMapsReady = true,
        notificationAccessGranted = true,
        yuaNavInForeground = true,
        multiWindowSupported = true,
        isInMultiWindowMode = true
    )

    private val aaReadyFgCaps = NavigationCoordinator.EnvironmentCapabilities(
        aaSelfModeReady = true,
        nativeGoogleMapsReady = true,
        notificationAccessGranted = true,
        yuaNavInForeground = true
    )

    private val aaReadyBgCaps = aaReadyFgCaps.copy(yuaNavInForeground = false, isInMultiWindowMode = false)

    @Test
    fun mapsFirstDefaultModeLaunchesWithoutAaOrOhuAndReturnsOnConfirmedArrival() {
        var wall = 500_000L
        var mono = 10_000L
        val coord = NavigationCoordinator(nowMs = { wall }, nowMonotonicMs = { mono })
        val defaultPolicy = NavigationCoordinator.Policy()
        assertEquals(NavigationCoordinator.DefaultNavMode.GOOGLE_MAPS_NATIVE, defaultPolicy.defaultMode)

        // 1. Incoming BLE share -> resolves and auto-launches Native Google Maps Split-Screen (ZERO AA/OHU!)
        val s1 = coord.onIncomingBleShare(
            NavigationCoordinator.IncomingShare("msg-maps-1", "台北 101", "https://maps.app.goo.gl/t101", "peer-1")
        )
        val g1 = (s1.single() as NavigationCoordinator.Action.StartResolve).generation
        val launch = coord.onDestinationResolved(g1, destTaipei101, defaultPolicy, mapsOnlySplitCaps, shareId = "msg-maps-1")
        val launchMaps = launch.filterIsInstance<NavigationCoordinator.Action.LaunchNativeMaps>().single()
        assertTrue(launchMaps.preferAdjacentSplit)
        assertFalse(launch.any { it is NavigationCoordinator.Action.LaunchAaSelfMode })
        assertEquals(NavigationCoordinator.State.LAUNCHING, coord.snapshot().state)

        // 2. Live Maps notification -> NAVIGATING; notification removal WITHOUT arrival NEVER triggers ARRIVED!
        coord.onNativeMapsGuidanceUpdate(g1, isExplicitArrivalText = false, isRerouting = false, defaultPolicy, mapsOnlySplitCaps)
        assertEquals(NavigationCoordinator.State.NAVIGATING, coord.snapshot().state)

        val removedNoArrival = coord.onNativeMapsNotificationRemoved(g1, defaultPolicy, mapsOnlySplitCaps)
        assertFalse(removedNoArrival.any { it is NavigationCoordinator.Action.ScheduleReturnHome })
        assertEquals(NavigationCoordinator.State.ENDED_WITHOUT_CONFIRMED_ARRIVAL, coord.snapshot().state)

        // 3. Second destination -> explicit arrival -> 3s delay -> duplicate arrival is deduplicated -> returns directly
        val s2 = coord.onIncomingBleShare(
            NavigationCoordinator.IncomingShare("msg-maps-2", "機場", "https://maps.app.goo.gl/tpe", "peer-1")
        )
        val g2 = (s2.single() as NavigationCoordinator.Action.StartResolve).generation
        coord.onDestinationResolved(g2, destAirport, defaultPolicy, mapsOnlySplitCaps, shareId = "msg-maps-2")
        coord.onNativeMapsGuidanceUpdate(g2, isExplicitArrivalText = false, isRerouting = false, defaultPolicy, mapsOnlySplitCaps)

        val arrived = coord.onNativeMapsGuidanceUpdate(g2, isExplicitArrivalText = true, isRerouting = false, defaultPolicy, mapsOnlySplitCaps)
        val sched = arrived.filterIsInstance<NavigationCoordinator.Action.ScheduleReturnHome>().single()
        assertEquals(3_000L, sched.delayMs)
        assertEquals(mono + 3_000L, sched.deadlineMonotonicMs)
        assertEquals(NavigationCoordinator.State.ARRIVED, coord.snapshot().state)

        // Duplicate arrival card for same session MUST NOT restart countdown!
        val duplicateArrived = coord.onNativeMapsGuidanceUpdate(g2, isExplicitArrivalText = true, isRerouting = false, defaultPolicy, mapsOnlySplitCaps)
        assertTrue(duplicateArrived.isEmpty())

        val returned = coord.onReturnHomeTimerFired(g2, mapsOnlySplitCaps, sched.returnEventId)
        assertTrue(returned.any { it is NavigationCoordinator.Action.ReturnHomeDirectly })
        assertEquals(NavigationCoordinator.State.IDLE, coord.snapshot().state)
    }

    @Test
    fun notificationRemovalAfterResumedNavigationNeverFalseTriggersArrivalEvenOnWallClockRollback() {
        var wall = 500_000L
        var mono = 50_000L
        val coord = NavigationCoordinator(nowMs = { wall }, nowMonotonicMs = { mono })
        val policy = NavigationCoordinator.Policy(arrivalReturnDelaySeconds = 5)

        val s1 = coord.onIncomingBleShare(NavigationCoordinator.IncomingShare("m-rem-1", "101", null, "p1"))
        val g1 = (s1.single() as NavigationCoordinator.Action.StartResolve).generation
        coord.onDestinationResolved(g1, destTaipei101, policy, mapsOnlySplitCaps, shareId = "m-rem-1")
        coord.onNativeMapsGuidanceUpdate(g1, isExplicitArrivalText = false, isRerouting = false, policy, mapsOnlySplitCaps)

        // Explicit arrival starts countdown
        val arr = coord.onNativeMapsGuidanceUpdate(g1, isExplicitArrivalText = true, isRerouting = false, policy, mapsOnlySplitCaps)
        assertTrue(arr.any { it is NavigationCoordinator.Action.ScheduleReturnHome })

        // Ordinary navigation resumes -> cancels countdown & clears arrival state
        val resumed = coord.onNativeMapsGuidanceUpdate(g1, isExplicitArrivalText = false, isRerouting = false, policy, mapsOnlySplitCaps)
        assertTrue(resumed.any { it is NavigationCoordinator.Action.CancelScheduledReturnHome })
        assertEquals(NavigationCoordinator.State.NAVIGATING, coord.snapshot().state)

        // Wall-clock jumps backwards & notification is removed within seconds -> MUST NOT trigger ARRIVED!
        wall -= 10_000L
        mono += 2_000L
        val removed = coord.onNativeMapsNotificationRemoved(g1, policy, mapsOnlySplitCaps, hasOtherLiveSource = false)
        assertFalse(removed.any { it is NavigationCoordinator.Action.ScheduleReturnHome })
        assertFalse(removed.any { it is NavigationCoordinator.Action.ReturnHomeDirectly })
        assertFalse(removed.any { it is NavigationCoordinator.Action.PostReturnHomeNotification })
        assertEquals(NavigationCoordinator.State.ENDED_WITHOUT_CONFIRMED_ARRIVAL, coord.snapshot().state)
    }

    @Test
    fun launchFailureHandlesBalSafelyWithoutLooping() {
        val coord = NavigationCoordinator()
        val policy = NavigationCoordinator.Policy()
        val s1 = coord.onIncomingBleShare(NavigationCoordinator.IncomingShare("m-bal", "101", null, "p1"))
        val g1 = (s1.single() as NavigationCoordinator.Action.StartResolve).generation
        coord.onDestinationResolved(g1, destTaipei101, policy, mapsOnlySplitCaps)

        val balActs = coord.onLaunchFailed(g1, "Background activity launch blocked", balBlocked = true)
        assertTrue(balActs.any { it is NavigationCoordinator.Action.PostLaunchActionNotification })
        assertEquals(NavigationCoordinator.State.INTERRUPTED, coord.snapshot().state)
    }

    @Test
    fun aaExperimentalModeRejectsZeroMeterAndGenericStopAndRequiresExplicitArrivalConfirmation() {
        var wall = 1_000_000L
        var mono = 100_000L
        val coord = NavigationCoordinator(nowMs = { wall }, nowMonotonicMs = { mono })
        val policy = NavigationCoordinator.Policy(
            defaultMode = NavigationCoordinator.DefaultNavMode.AA_SELF_MODE,
            autoStartOnBleReceive = true,
            autoReturnHomeOnArrival = true,
            arrivalReturnDelaySeconds = 3
        )

        val a1 = coord.onIncomingBleShare(
            NavigationCoordinator.IncomingShare("msg-001", "Taipei 101", "https://maps.app.goo.gl/abc", "peer-1")
        )
        val gen1 = (a1.single() as NavigationCoordinator.Action.StartResolve).generation

        // Duplicate messageId MUST NOT re-trigger
        assertTrue(
            coord.onIncomingBleShare(
                NavigationCoordinator.IncomingShare("msg-001", "Taipei 101", "https://maps.app.goo.gl/abc", "peer-1")
            ).isEmpty()
        )

        val a2 = coord.onDestinationResolved(gen1, destTaipei101, policy, aaReadyFgCaps, shareId = "msg-001")
        assertTrue(a2.any { it is NavigationCoordinator.Action.LaunchAaSelfMode })
        assertEquals(NavigationCoordinator.State.LAUNCHING, coord.snapshot().state)

        coord.onAaSessionState(gen1, "projecting", null, policy, aaReadyFgCaps)
        assertEquals(NavigationCoordinator.State.NAVIGATING, coord.snapshot().state)

        // P0-3: EVENT_DESTINATION with distance=0m & null remaining WITHOUT explicit arrival text MUST NOT trigger ARRIVED!
        mono += 5_000L
        val zeroMeterOnly = coord.onAaNavigationTelemetry(
            generation = gen1,
            maneuver = ManeuverType.ARRIVE,
            distanceMeters = 0,
            remainingDistanceMeters = null,
            isStopSignal = false,
            isExplicitArrivedText = false,
            isRerouting = false,
            policy = policy,
            caps = aaReadyFgCaps
        )
        assertTrue(zeroMeterOnly.isEmpty())
        assertEquals(NavigationCoordinator.State.NAVIGATING, coord.snapshot().state)

        // P0-3: Generic stop after proximity MUST NOT trigger ARRIVED!
        mono += 4_000L
        val genericStop = coord.onAaNavigationTelemetry(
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
        assertFalse(genericStop.any { it is NavigationCoordinator.Action.ScheduleReturnHome })
        assertEquals(NavigationCoordinator.State.ENDED_WITHOUT_CONFIRMED_ARRIVAL, coord.snapshot().state)

        // Confirmed explicit final arrival on session 2 DOES schedule return and return cleanly!
        val aNext = coord.onIncomingBleShare(
            NavigationCoordinator.IncomingShare("msg-002", "Airport", "https://maps.app.goo.gl/xyz", "peer-1")
        )
        val gen2 = (aNext.single() as NavigationCoordinator.Action.StartResolve).generation
        assertTrue(gen2 > gen1)
        coord.onDestinationResolved(gen2, destAirport, policy, aaReadyFgCaps, shareId = "msg-002")
        coord.onAaSessionState(gen2, "projecting", null, policy, aaReadyFgCaps)

        val confirmedArrival = coord.onAaNavigationTelemetry(
            generation = gen2,
            maneuver = ManeuverType.ARRIVE,
            distanceMeters = 0,
            remainingDistanceMeters = 0,
            isStopSignal = false,
            isExplicitArrivedText = true,
            isRerouting = false,
            policy = policy,
            caps = aaReadyFgCaps
        )
        val sched = confirmedArrival.filterIsInstance<NavigationCoordinator.Action.ScheduleReturnHome>().single()
        assertEquals(3_000L, sched.delayMs)

        val returned = coord.onReturnHomeTimerFired(gen2, aaReadyFgCaps, sched.returnEventId)
        assertTrue(returned.any { it is NavigationCoordinator.Action.ReturnHomeDirectly })
        assertEquals(NavigationCoordinator.State.IDLE, coord.snapshot().state)
    }

    @Test
    fun plainStopDisconnectTimeoutRerouteAndWaypointNeverFalseTriggerArrival() {
        var clock = 2_000_000L
        val coord = NavigationCoordinator(nowMs = { clock })
        val policy = NavigationCoordinator.Policy(defaultMode = NavigationCoordinator.DefaultNavMode.AA_SELF_MODE)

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

        coord.onAaNavigationTelemetry(
            g1, ManeuverType.LEFT, 120, 3000, isStopSignal = false,
            isExplicitArrivedText = false, isRerouting = true, policy = policy, caps = aaReadyFgCaps
        )
        assertEquals(NavigationCoordinator.State.REROUTING, coord.snapshot().state)

        coord.onTelemetryStaleTimeout(g1)
        assertEquals(NavigationCoordinator.State.INTERRUPTED, coord.snapshot().state)

        coord.onAaSessionState(g1, "disconnected", "link_lost", policy, aaReadyFgCaps)
        assertEquals(NavigationCoordinator.State.INTERRUPTED, coord.snapshot().state)

        val stopActions = coord.onAaNavigationTelemetry(
            g1, ManeuverType.UNKNOWN, null, null, isStopSignal = true,
            isExplicitArrivedText = false, isRerouting = false, policy = policy, caps = aaReadyFgCaps
        )
        assertFalse(stopActions.any { it is NavigationCoordinator.Action.ScheduleReturnHome })
        assertEquals(NavigationCoordinator.State.ENDED_WITHOUT_CONFIRMED_ARRIVAL, coord.snapshot().state)
    }

    @Test
    fun interleavedReplacementSharesPreserveNewestShareIdAndIgnoreOutdatedResolution() {
        val coord = NavigationCoordinator()
        val policy = NavigationCoordinator.Policy(
            defaultMode = NavigationCoordinator.DefaultNavMode.GOOGLE_MAPS_NATIVE,
            confirmReplaceWhileNavigating = true
        )

        val s1 = coord.onIncomingBleShare(NavigationCoordinator.IncomingShare("m1", "101", null, "p1"))
        val g1 = (s1.single() as NavigationCoordinator.Action.StartResolve).generation
        coord.onDestinationResolved(g1, destTaipei101, policy, mapsOnlySplitCaps, shareId = "m1")
        coord.onNativeMapsGuidanceUpdate(g1, isExplicitArrivalText = false, isRerouting = false, policy, mapsOnlySplitCaps)

        // Two replacement shares arrive while navigating before either finishes resolving
        val r2 = coord.onIncomingBleShare(NavigationCoordinator.IncomingShare("m2", "Airport", null, "p1"))
        val g2 = (r2.single() as NavigationCoordinator.Action.StartResolve).generation
        val r3 = coord.onIncomingBleShare(NavigationCoordinator.IncomingShare("m3", "Tainan", null, "p1"))
        val g3 = (r3.single() as NavigationCoordinator.Action.StartResolve).generation
        assertTrue("Each replacement share must receive a unique monotonic generation", g3 > g2)

        // Newer share m3 resolves first -> prompts replacement for Tainan
        val prompt3 = coord.onDestinationResolved(g3, destTainan, policy, mapsOnlySplitCaps, shareId = "m3")
        val confirm3 = prompt3.filterIsInstance<NavigationCoordinator.Action.PromptReplaceConfirmation>().single()
        assertEquals(destTainan, confirm3.incoming)
        assertEquals("m3", confirm3.shareId)

        // Older slower share m2 finishes resolving later -> MUST be ignored and NEVER overwrite m3!
        val stalePrompt2 = coord.onDestinationResolved(g2, destAirport, policy, mapsOnlySplitCaps, shareId = "m2")
        assertTrue(stalePrompt2.isEmpty())
        assertEquals(destTainan, coord.snapshot().pendingReplacement)

        // Obsolete dialog decision referencing m2 is rejected
        val obsoleteDecision = coord.onReplaceConfirmationDecision(true, policy, mapsOnlySplitCaps, expectedGeneration = g2, expectedShareId = "m2")
        assertTrue(obsoleteDecision.isEmpty())

        // Valid decision for m3 launches Tainan
        val accepted3 = coord.onReplaceConfirmationDecision(true, policy, mapsOnlySplitCaps, expectedGeneration = g3, expectedShareId = "m3")
        val launch = accepted3.filterIsInstance<NavigationCoordinator.Action.LaunchNativeMaps>().single()
        assertEquals(destTainan, launch.destination)
    }

    @Test
    fun staleReturnNotificationFromSessionANeverKillsNewSessionBAndRespectsVisibility() {
        var mono = 10_000L
        val coord = NavigationCoordinator(nowMs = { 4_000_000L }, nowMonotonicMs = { mono })
        val mapsPolicy = NavigationCoordinator.Policy(
            defaultMode = NavigationCoordinator.DefaultNavMode.GOOGLE_MAPS_NATIVE,
            autoStartOnBleReceive = true,
            autoReturnHomeOnArrival = true,
            arrivalReturnDelaySeconds = 0
        )

        // Even if isInMultiWindowMode=true, yuaNavInForeground=false MUST post notification (not direct return!)
        val bgMultiWindowCaps = mapsOnlySplitCaps.copy(yuaNavInForeground = false, isInMultiWindowMode = true)
        val sA = coord.onIncomingBleShare(NavigationCoordinator.IncomingShare("m-A", "101", null, "p1"))
        val gA = (sA.single() as NavigationCoordinator.Action.StartResolve).generation
        coord.onDestinationResolved(gA, destTaipei101, mapsPolicy, bgMultiWindowCaps, shareId = "m-A")
        val bgReturn = coord.onNativeMapsGuidanceUpdate(gA, isExplicitArrivalText = true, isRerouting = false, mapsPolicy, bgMultiWindowCaps)
        val postedNotif = bgReturn.filterIsInstance<NavigationCoordinator.Action.PostReturnHomeNotification>().single()
        assertFalse(bgReturn.any { it is NavigationCoordinator.Action.ReturnHomeDirectly })
        assertEquals(gA, postedNotif.generation)
        assertTrue(postedNotif.returnEventId > 0L)

        // Start a brand-new Session B before user taps old Session A return notification
        val sB = coord.onIncomingBleShare(NavigationCoordinator.IncomingShare("m-B", "Airport", null, "p1"))
        val gB = (sB.single() as NavigationCoordinator.Action.StartResolve).generation
        coord.onDestinationResolved(gB, destAirport, mapsPolicy, mapsOnlySplitCaps, shareId = "m-B")
        coord.onNativeMapsGuidanceUpdate(gB, isExplicitArrivalText = false, isRerouting = false, mapsPolicy, mapsOnlySplitCaps)
        assertEquals(NavigationCoordinator.State.NAVIGATING, coord.snapshot().state)

        // User taps stale Session A notification -> MUST return false and leave Session B completely intact!
        assertFalse(coord.onReturnHomeActionTapped(postedNotif.generation, postedNotif.returnEventId))
        assertEquals(NavigationCoordinator.State.NAVIGATING, coord.snapshot().state)
        assertEquals(destAirport, coord.snapshot().activeDestination)

        // Valid one-time return notification consumption check (when no newer session started)
        val bReturn = coord.onNativeMapsGuidanceUpdate(gB, isExplicitArrivalText = true, isRerouting = false, mapsPolicy, bgMultiWindowCaps)
        val postedB = bReturn.filterIsInstance<NavigationCoordinator.Action.PostReturnHomeNotification>().single()
        assertTrue(coord.onReturnHomeActionTapped(postedB.generation, postedB.returnEventId))
        // Second tap on same already-consumed notification is rejected!
        assertFalse(coord.onReturnHomeActionTapped(postedB.generation, postedB.returnEventId))
    }

    @Test
    fun rerouteFlagTakesPrecedenceOverArrivalAndManualCancelBlocksStrayResume() {
        val coord = NavigationCoordinator()
        val policy = NavigationCoordinator.Policy(
            defaultMode = NavigationCoordinator.DefaultNavMode.GOOGLE_MAPS_NATIVE,
            autoReturnHomeOnManualCancel = false,
            arrivalReturnDelaySeconds = 5
        )
        val s1 = coord.onIncomingBleShare(NavigationCoordinator.IncomingShare("m-exit", "101", null, "p1"))
        val g1 = (s1.single() as NavigationCoordinator.Action.StartResolve).generation
        coord.onDestinationResolved(g1, destTaipei101, policy, mapsOnlySplitCaps, shareId = "m-exit")
        coord.onNativeMapsGuidanceUpdate(g1, isExplicitArrivalText = false, isRerouting = false, policy, mapsOnlySplitCaps)

        // Arrival starts countdown, then combined rerouting+arrival event arrives -> rerouting wins & cancels countdown!
        val arr = coord.onNativeMapsGuidanceUpdate(g1, isExplicitArrivalText = true, isRerouting = false, policy, mapsOnlySplitCaps)
        assertTrue(arr.any { it is NavigationCoordinator.Action.ScheduleReturnHome })
        val rerouteMixed = coord.onNativeMapsGuidanceUpdate(g1, isExplicitArrivalText = true, isRerouting = true, policy, mapsOnlySplitCaps)
        assertTrue(rerouteMixed.any { it is NavigationCoordinator.Action.CancelScheduledReturnHome })
        assertEquals(NavigationCoordinator.State.REROUTING, coord.snapshot().state)
        assertFalse(coord.snapshot().returnCountdownActive)

        // Manual cancel with autoReturnHomeOnManualCancel=false enters CANCELLED and rejects stray updates
        val exitActions = coord.onUserCancelNavigation(policy, mapsOnlySplitCaps)
        assertEquals(NavigationCoordinator.State.CANCELLED, coord.snapshot().state)
        assertFalse(exitActions.any { it is NavigationCoordinator.Action.ReturnHomeDirectly })

        val strayAfterCancel = coord.onNativeMapsGuidanceUpdate(g1, isExplicitArrivalText = false, isRerouting = false, policy, mapsOnlySplitCaps)
        assertTrue(strayAfterCancel.isEmpty())
        assertEquals(NavigationCoordinator.State.CANCELLED, coord.snapshot().state)
    }
}
