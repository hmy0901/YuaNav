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
        var clock = 500_000L
        val coord = NavigationCoordinator(nowMs = { clock })
        val defaultPolicy = NavigationCoordinator.Policy() // Default is GOOGLE_MAPS_NATIVE!
        assertEquals(NavigationCoordinator.DefaultNavMode.GOOGLE_MAPS_NATIVE, defaultPolicy.defaultMode)

        // 1. Incoming BLE share -> resolves and auto-launches Native Google Maps Split-Screen (ZERO AA/OHU!)
        val s1 = coord.onIncomingBleShare(
            NavigationCoordinator.IncomingShare("msg-maps-1", "台北 101", "https://maps.app.goo.gl/t101", "peer-1")
        )
        val g1 = (s1.single() as NavigationCoordinator.Action.StartResolve).generation
        val launch = coord.onDestinationResolved(g1, destTaipei101, defaultPolicy, mapsOnlySplitCaps)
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

        // 3. Second destination -> explicit arrival -> 3s delay -> returns directly in split-screen to IDLE
        val s2 = coord.onIncomingBleShare(
            NavigationCoordinator.IncomingShare("msg-maps-2", "機場", "https://maps.app.goo.gl/tpe", "peer-1")
        )
        val g2 = (s2.single() as NavigationCoordinator.Action.StartResolve).generation
        coord.onDestinationResolved(g2, destAirport, defaultPolicy, mapsOnlySplitCaps)
        coord.onNativeMapsGuidanceUpdate(g2, isExplicitArrivalText = false, isRerouting = false, defaultPolicy, mapsOnlySplitCaps)

        val arrived = coord.onNativeMapsGuidanceUpdate(g2, isExplicitArrivalText = true, isRerouting = false, defaultPolicy, mapsOnlySplitCaps)
        val sched = arrived.filterIsInstance<NavigationCoordinator.Action.ScheduleReturnHome>().single()
        assertEquals(3_000L, sched.delayMs)
        assertEquals(NavigationCoordinator.State.ARRIVED, coord.snapshot().state)

        val returned = coord.onReturnHomeTimerFired(g2, mapsOnlySplitCaps)
        assertTrue(returned.any { it is NavigationCoordinator.Action.ReturnHomeDirectly })
        assertEquals(NavigationCoordinator.State.IDLE, coord.snapshot().state)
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
    fun aaExperimentalModeStillAutoStartsDeduplicatesMessageAndReturnsOnVerifiedArrival() {
        var clock = 1_000_000L
        val coord = NavigationCoordinator(nowMs = { clock })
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

        val a2 = coord.onDestinationResolved(gen1, destTaipei101, policy, aaReadyFgCaps)
        assertTrue(a2.any { it is NavigationCoordinator.Action.LaunchAaSelfMode })
        assertEquals(NavigationCoordinator.State.LAUNCHING, coord.snapshot().state)

        coord.onAaSessionState(gen1, "projecting", null, policy, aaReadyFgCaps)
        assertEquals(NavigationCoordinator.State.NAVIGATING, coord.snapshot().state)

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

        val returned = coord.onReturnHomeTimerFired(gen1, aaReadyFgCaps)
        assertTrue(returned.any { it is NavigationCoordinator.Action.ReturnHomeDirectly })
        assertEquals(NavigationCoordinator.State.IDLE, coord.snapshot().state)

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
    fun replaceDestinationIgnoresStaleOldGenerationEventsAndCancelsReturnCountdown() {
        var clock = 3_000_000L
        val coord = NavigationCoordinator(nowMs = { clock })
        val policy = NavigationCoordinator.Policy(
            defaultMode = NavigationCoordinator.DefaultNavMode.GOOGLE_MAPS_NATIVE,
            confirmReplaceWhileNavigating = true,
            arrivalReturnDelaySeconds = 5
        )

        val s1 = coord.onIncomingBleShare(NavigationCoordinator.IncomingShare("m1", "101", null, "p1"))
        val g1 = (s1.single() as NavigationCoordinator.Action.StartResolve).generation
        coord.onDestinationResolved(g1, destTaipei101, policy, mapsOnlySplitCaps)
        coord.onNativeMapsGuidanceUpdate(g1, isExplicitArrivalText = false, isRerouting = false, policy, mapsOnlySplitCaps)

        val s2 = coord.onIncomingBleShare(NavigationCoordinator.IncomingShare("m2", "Airport", null, "p1"))
        val g2 = (s2.single() as NavigationCoordinator.Action.StartResolve).generation
        val prompt = coord.onDestinationResolved(g2, destAirport, policy, mapsOnlySplitCaps)
        assertTrue(prompt.any { it is NavigationCoordinator.Action.PromptReplaceConfirmation })
        assertEquals(g1, coord.snapshot().sessionGeneration)

        val reject = coord.onReplaceConfirmationDecision(false, policy, mapsOnlySplitCaps)
        assertTrue(reject.isEmpty())
        assertEquals(destTaipei101, coord.snapshot().activeDestination)

        val s3 = coord.onIncomingBleShare(NavigationCoordinator.IncomingShare("m3", "Airport", null, "p1"))
        val g3 = (s3.single() as NavigationCoordinator.Action.StartResolve).generation
        coord.onDestinationResolved(g3, destAirport, policy, mapsOnlySplitCaps)
        val accepted = coord.onReplaceConfirmationDecision(true, policy, mapsOnlySplitCaps)
        assertTrue(accepted.any { it is NavigationCoordinator.Action.LaunchNativeMaps })
        val activeGen = coord.snapshot().sessionGeneration
        assertTrue(activeGen > g1)

        // Delayed ARRIVED from old generation g1 MUST BE IGNORED
        val stale = coord.onNativeMapsGuidanceUpdate(g1, isExplicitArrivalText = true, isRerouting = false, policy, mapsOnlySplitCaps)
        assertTrue(stale.isEmpty())
        assertEquals(NavigationCoordinator.State.LAUNCHING, coord.snapshot().state)

        // Arrival then resumed navigation cancels return timer
        coord.onNativeMapsGuidanceUpdate(activeGen, isExplicitArrivalText = false, isRerouting = false, policy, mapsOnlySplitCaps)
        val arr = coord.onNativeMapsGuidanceUpdate(activeGen, isExplicitArrivalText = true, isRerouting = false, policy, mapsOnlySplitCaps)
        assertTrue(arr.any { it is NavigationCoordinator.Action.ScheduleReturnHome })
        assertTrue(coord.snapshot().returnCountdownActive)

        val resumed = coord.onNativeMapsGuidanceUpdate(activeGen, isExplicitArrivalText = false, isRerouting = false, policy, mapsOnlySplitCaps)
        assertTrue(resumed.any { it is NavigationCoordinator.Action.CancelScheduledReturnHome })
        assertFalse(coord.snapshot().returnCountdownActive)
        assertEquals(NavigationCoordinator.State.NAVIGATING, coord.snapshot().state)
    }

    @Test
    fun nativeGoogleMapsModeRespectsBackgroundLaunchRestrictionAndManualFallbackPolicy() {
        var clock = 4_000_000L
        val coord = NavigationCoordinator(nowMs = { clock })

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
            defaultMode = NavigationCoordinator.DefaultNavMode.GOOGLE_MAPS_NATIVE,
            autoReturnHomeOnManualCancel = false
        )
        val s1 = coord.onIncomingBleShare(NavigationCoordinator.IncomingShare("m-exit", "101", null, "p1"))
        val g1 = (s1.single() as NavigationCoordinator.Action.StartResolve).generation
        coord.onDestinationResolved(g1, destTaipei101, policy, mapsOnlySplitCaps)
        coord.onNativeMapsGuidanceUpdate(g1, isExplicitArrivalText = false, isRerouting = false, policy, mapsOnlySplitCaps)

        val exitActions = coord.onUserCancelNavigation(policy, mapsOnlySplitCaps)
        assertEquals(NavigationCoordinator.State.CANCELLED, coord.snapshot().state)
        assertFalse(exitActions.any { it is NavigationCoordinator.Action.ReturnHomeDirectly })
    }
}
