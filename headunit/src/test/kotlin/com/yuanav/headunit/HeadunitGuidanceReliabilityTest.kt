/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.headunit

import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.yuanav.navigation.GuidanceCapabilityMatrix
import com.yuanav.navigation.GuidanceObservation
import com.yuanav.navigation.GuidanceSourceKind
import com.yuanav.navigation.GuidanceTrustState
import com.yuanav.navigation.ManeuverDistanceBasis
import com.yuanav.navigation.ManeuverType
import com.yuanav.navigation.NavigationCoordinator
import com.yuanav.navigation.UpcomingManeuver
import com.yuanav.ui.FollowTurnDisplayLimit
import com.yuanav.ui.YuaNavAppearanceStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

/**
 * End-to-end headunit reliability regression tests (v0.1.0-alpha.7):
 * - P0-1: Session token & pre-session notification isolation, clearSessionTelemetry / resetToIdle gate
 * - P0-2: No legacy raw snapshot bypass after reroute or conflict
 * - P0-4: Stale Session A return notification never wipes active Session B; Activity recreation preserves countdown
 * - T03: Auto / 1 / 2 / 3 turn limit enforced live in HeadunitMainActivity right panel
 */
@RunWith(RobolectricTestRunner::class)
class HeadunitGuidanceReliabilityTest {

    @Test
    @Config(sdk = [29], qualifiers = "zh-rTW-w512dp-h800dp-port-mdpi")
    fun sessionTokenIsolationRejectsStaleTelemetryAfterReset() {
        HeadunitSessionStateHolder.resetToIdle()
        HeadunitSessionStateHolder.startNewSession(10L)
        val tokenA = HeadunitSessionStateHolder.captureSessionToken()
        assertTrue(tokenA.accepting)
        assertEquals("gen-10", tokenA.sessionId)

        assertTrue(tokenA.routeEpoch >= 0L)

        // clearSessionTelemetry() advances telemetryEpoch, so a late callback with tokenA is rejected.
        HeadunitSessionStateHolder.clearSessionTelemetry()

        val nowMono = SystemClock.elapsedRealtime()
        val staleObs = GuidanceObservation(
            sessionId = tokenA.sessionId,
            source = GuidanceSourceKind.GOOGLE_MAPS_NOTIFICATION,
            observedMonotonicMs = nowMono,
            ttlMs = GuidanceCapabilityMatrix.NOTIFICATION_TTL_MS,
            trustState = GuidanceTrustState.VERIFIED_LIVE,
            maneuvers = listOf(
                UpcomingManeuver(0, ManeuverType.LEFT, "測試甲路", null, 200, ManeuverDistanceBasis.FROM_CURRENT_POSITION, source = GuidanceSourceKind.GOOGLE_MAPS_NOTIFICATION, observedMonotonicMs = nowMono)
            )
        )
        val afterStaleIngest = HeadunitSessionStateHolder.ingestGuidanceObservation(staleObs, capturedToken = tokenA)
        assertTrue("Stale tokenA callback after clearSessionTelemetry must be rejected", afterStaleIngest.maneuvers.isEmpty())

        // resetToIdle() closes engine ingestion gate completely
        HeadunitSessionStateHolder.resetToIdle()
        assertFalse(HeadunitSessionStateHolder.captureSessionToken().accepting)
        assertFalse(HeadunitSessionStateHolder.fusionEngine.isSessionAccepting())
    }

    @Test
    @Config(sdk = [29])
    fun notificationDiagnosticsAreOptInBoundedAndClearable() {
        NotificationDiagnosticsStore.clearAndStop()
        assertFalse(NotificationDiagnosticsStore.isEnabled())
        NotificationDiagnosticsStore.recordDisplayState(
            etaVisible = true,
            firstArrowVisible = false,
            messageCode = "TURN_UNAVAILABLE"
        )
        assertEquals(0, NotificationDiagnosticsStore.getEventCount())

        NotificationDiagnosticsStore.startCapture()
        assertTrue(NotificationDiagnosticsStore.isEnabled())
        NotificationDiagnosticsStore.recordDisplayState(
            etaVisible = true,
            firstArrowVisible = false,
            messageCode = "TURN_UNAVAILABLE"
        )
        assertEquals(1, NotificationDiagnosticsStore.getEventCount())
        val export = NotificationDiagnosticsStore.buildAnonymousExportJson(
            ApplicationProvider.getApplicationContext()
        )
        assertTrue(export.contains("\"schema\":1"))
        assertFalse(export.contains("測試甲路"))
        NotificationDiagnosticsStore.clearAndStop()
        assertFalse(NotificationDiagnosticsStore.isEnabled())
        assertEquals(0, NotificationDiagnosticsStore.getEventCount())

        NotificationDiagnosticsStore.startCapture(
            SystemClock.elapsedRealtime() - NotificationDiagnosticsStore.MAX_CAPTURE_DURATION_MS
        )
        assertFalse(NotificationDiagnosticsStore.isEnabled())
        NotificationDiagnosticsStore.clearAndStop()
    }

    @Test
    @Config(sdk = [29], qualifiers = "zh-rTW-w512dp-h800dp-port-mdpi")
    fun staleReturnNotificationFromSessionADoesNotKillActiveSessionB() {
        HeadunitSessionStateHolder.resetToIdle()
        val coord = HeadunitSessionStateHolder.coordinator
        val policy = NavigationCoordinator.Policy(
            defaultMode = NavigationCoordinator.DefaultNavMode.GOOGLE_MAPS_NATIVE,
            autoStartOnBleReceive = true,
            autoReturnHomeOnArrival = true,
            arrivalReturnDelaySeconds = 0
        )
        val bgCaps = NavigationCoordinator.EnvironmentCapabilities(
            aaSelfModeReady = false,
            nativeGoogleMapsReady = true,
            notificationAccessGranted = true,
            yuaNavInForeground = false,
            multiWindowSupported = true,
            isInMultiWindowMode = false
        )
        val fgCaps = bgCaps.copy(yuaNavInForeground = true, isInMultiWindowMode = true)
        val destA = NavigationCoordinator.DestinationContext("測試目的地甲", "Test Destination", 25.03, 121.56)
        val destB = NavigationCoordinator.DestinationContext("測試目的地乙", "Test Destination Two", 25.08, 121.23)

        // Session A arrives while backgrounded -> generates return notification bound to (genA, eventIdA)
        val sA = coord.onIncomingBleShare(NavigationCoordinator.IncomingShare("sess-a-${System.nanoTime()}", "101", null, "p1"))
        val gA = (sA.single() as NavigationCoordinator.Action.StartResolve).generation
        coord.onDestinationResolved(gA, destA, policy, bgCaps)
        val retA = coord.onNativeMapsGuidanceUpdate(gA, isExplicitArrivalText = true, isRerouting = false, policy, bgCaps)
        val postedA = retA.filterIsInstance<NavigationCoordinator.Action.PostReturnHomeNotification>().single()

        // Start active Session B in Companion mode with live guidance
        val sB = coord.onIncomingBleShare(NavigationCoordinator.IncomingShare("sess-b-${System.nanoTime()}", "Airport", null, "p1"))
        val gB = (sB.single() as NavigationCoordinator.Action.StartResolve).generation
        coord.onDestinationResolved(gB, destB, policy, fgCaps)
        coord.onNativeMapsGuidanceUpdate(gB, isExplicitArrivalText = false, isRerouting = false, policy, fgCaps)
        HeadunitSessionStateHolder.startNewSession(gB)
        HeadunitSessionStateHolder.displayMode = HeadunitDisplayMode.COMPANION_SPLIT_OR_ASSIST

        val controller = Robolectric.buildActivity(HeadunitMainActivity::class.java).setup()
        val activity = controller.get()
        val nowMono = SystemClock.elapsedRealtime()
        HeadunitSessionStateHolder.ingestGuidanceObservation(
            GuidanceObservation(
                sessionId = "gen-$gB",
                source = GuidanceSourceKind.GOOGLE_MAPS_NOTIFICATION,
                observedMonotonicMs = nowMono,
                ttlMs = GuidanceCapabilityMatrix.NOTIFICATION_TTL_MS,
                trustState = GuidanceTrustState.VERIFIED_LIVE,
                maneuvers = listOf(
                    UpcomingManeuver(0, ManeuverType.RIGHT, "測試乙路", null, 500, ManeuverDistanceBasis.FROM_CURRENT_POSITION, source = GuidanceSourceKind.GOOGLE_MAPS_NOTIFICATION, observedMonotonicMs = nowMono)
                )
            )
        )
        ShadowLooper.idleMainLooper()
        assertEquals("測試乙路", activity.findViewById<TextView>(R.id.tvNextTurnRoad).text.toString())

        // User taps STALE Session A return notification -> Session B MUST remain intact!
        val staleReturnIntent = Intent(activity, HeadunitMainActivity::class.java).apply {
            action = HeadunitLinkReceiverService.ACTION_RETURN_HOME
            putExtra(HeadunitMainActivity.EXTRA_RETURN_GENERATION, postedA.generation)
            putExtra(HeadunitMainActivity.EXTRA_RETURN_EVENT_ID, postedA.returnEventId)
        }
        controller.newIntent(staleReturnIntent)
        ShadowLooper.idleMainLooper()

        assertEquals(HeadunitDisplayMode.COMPANION_SPLIT_OR_ASSIST, HeadunitSessionStateHolder.displayMode)
        assertEquals(NavigationCoordinator.State.NAVIGATING, coord.snapshot().state)
        assertEquals("測試乙路", activity.findViewById<TextView>(R.id.tvNextTurnRoad).text.toString())

        controller.pause().stop().destroy()
    }

    @Test
    @Config(sdk = [29], qualifiers = "zh-rTW-w512dp-h800dp-port-mdpi")
    fun followTurnDisplayLimitStrictlyCapsRenderedCardsWithoutLegacyBypass() {
        HeadunitSessionStateHolder.resetToIdle()
        HeadunitSessionStateHolder.startNewSession(42L)
        val intent = Intent(HeadunitMainActivity.ACTION_OPEN_COMPANION)
        val controller = Robolectric.buildActivity(HeadunitMainActivity::class.java, intent).setup()
        val activity = controller.get()
        val store = YuaNavAppearanceStore(activity)

        val root = activity.findViewById<ViewGroup>(R.id.rootContainer)
        root.measure(
            View.MeasureSpec.makeMeasureSpec(512, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY)
        )
        root.layout(0, 0, 512, 800)

        val nowMono = SystemClock.elapsedRealtime()
        fun pushThreeTurns() {
            HeadunitSessionStateHolder.ingestGuidanceObservation(
                GuidanceObservation(
                    sessionId = "gen-42",
                    source = GuidanceSourceKind.ANDROID_AUTO_CHANNEL_10,
                    observedMonotonicMs = SystemClock.elapsedRealtime(),
                    ttlMs = GuidanceCapabilityMatrix.AA_CHANNEL10_TTL_MS,
                    trustState = GuidanceTrustState.VERIFIED_LIVE,
                    maneuvers = listOf(
                        UpcomingManeuver(0, ManeuverType.LEFT, "測試甲路", null, 300, ManeuverDistanceBasis.FROM_CURRENT_POSITION, source = GuidanceSourceKind.ANDROID_AUTO_CHANNEL_10, observedMonotonicMs = nowMono),
                        UpcomingManeuver(1, ManeuverType.RIGHT, "測試乙路", null, 450, ManeuverDistanceBasis.FROM_PREVIOUS_TURN, source = GuidanceSourceKind.ANDROID_AUTO_CHANNEL_10, observedMonotonicMs = nowMono),
                        UpcomingManeuver(2, ManeuverType.SLIGHT_LEFT, "測試丙路", null, 600, ManeuverDistanceBasis.FROM_PREVIOUS_TURN, source = GuidanceSourceKind.ANDROID_AUTO_CHANNEL_10, observedMonotonicMs = nowMono)
                    )
                )
            )
            ShadowLooper.idleMainLooper()
        }

        // Limit ONE -> only 1st turn visible
        store.followTurnDisplayLimit = FollowTurnDisplayLimit.ONE
        pushThreeTurns()
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.cardNextTurn).visibility)
        assertEquals(View.GONE, activity.findViewById<View>(R.id.cardFollowingTurn).visibility)
        assertEquals(View.GONE, activity.findViewById<View>(R.id.cardThirdTurn).visibility)

        // Limit TWO -> 1st & 2nd visible, 3rd hidden
        store.followTurnDisplayLimit = FollowTurnDisplayLimit.TWO
        ShadowSystemClock.advanceBy(Duration.ofMillis(200L))
        pushThreeTurns()
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.cardFollowingTurn).visibility)
        assertEquals(View.GONE, activity.findViewById<View>(R.id.cardThirdTurn).visibility)

        // Limit THREE / AUTO -> all 3 visible
        store.followTurnDisplayLimit = FollowTurnDisplayLimit.THREE
        ShadowSystemClock.advanceBy(Duration.ofMillis(200L))
        pushThreeTurns()
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.cardFollowingTurn).visibility)
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.cardThirdTurn).visibility)

        // Clear fused engine -> MUST show the waiting card with no stale maneuvers.
        HeadunitSessionStateHolder.clearSessionTelemetry()
        ShadowLooper.idleMainLooper()
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.cardTelemetryWaiting).visibility)
        assertEquals(View.GONE, activity.findViewById<View>(R.id.cardNextTurn).visibility)
        assertEquals(View.GONE, activity.findViewById<View>(R.id.cardFollowingTurn).visibility)

        store.resetToDefaults()
        controller.pause().stop().destroy()
    }

    @Test
    @Config(sdk = [29], qualifiers = "zh-rTW-w512dp-h800dp-port-mdpi")
    fun activityRecreationRestoresArrivalCountdownAndPreservesNewListenerOwnership() {
        HeadunitSessionStateHolder.resetToIdle()
        val coord = HeadunitSessionStateHolder.coordinator
        val policy = NavigationCoordinator.Policy(
            defaultMode = NavigationCoordinator.DefaultNavMode.GOOGLE_MAPS_NATIVE,
            autoStartOnBleReceive = true,
            autoReturnHomeOnArrival = true,
            arrivalReturnDelaySeconds = 5
        )
        val fgCaps = NavigationCoordinator.EnvironmentCapabilities(
            aaSelfModeReady = false,
            nativeGoogleMapsReady = true,
            notificationAccessGranted = true,
            yuaNavInForeground = true,
            multiWindowSupported = true,
            isInMultiWindowMode = true
        )
        val dest = NavigationCoordinator.DestinationContext("測試目的地甲", "Test Destination", 25.03, 121.56)

        val s = coord.onIncomingBleShare(NavigationCoordinator.IncomingShare("recreate-${System.nanoTime()}", "101", null, "p1"))
        val gen = (s.single() as NavigationCoordinator.Action.StartResolve).generation
        coord.onDestinationResolved(gen, dest, policy, fgCaps)
        coord.onNativeMapsGuidanceUpdate(gen, isExplicitArrivalText = false, isRerouting = false, policy, fgCaps)
        HeadunitSessionStateHolder.startNewSession(gen)
        HeadunitSessionStateHolder.displayMode = HeadunitDisplayMode.COMPANION_SPLIT_OR_ASSIST

        // Trigger arrival -> starts 5s countdown in coordinator
        val arr = coord.onNativeMapsGuidanceUpdate(gen, isExplicitArrivalText = true, isRerouting = false, policy, fgCaps)
        assertTrue(arr.any { it is NavigationCoordinator.Action.ScheduleReturnHome })

        // First Activity instance starts and then a recreated Activity takes over before old onDestroy runs
        val ctrl1 = Robolectric.buildActivity(HeadunitMainActivity::class.java).setup()
        assertEquals(View.VISIBLE, ctrl1.get().findViewById<View>(R.id.arrivalReturnBanner).visibility)

        val ctrl2 = Robolectric.buildActivity(HeadunitMainActivity::class.java).setup()
        assertEquals(View.VISIBLE, ctrl2.get().findViewById<View>(R.id.arrivalReturnBanner).visibility)

        // Destroying ctrl1 MUST NOT wipe ctrl2's registered fused guidance listener!
        ctrl1.pause().stop().destroy()
        assertTrue(HeadunitSessionStateHolder.onFusedGuidanceChanged != null)
        assertTrue(GoogleMapsNotificationCompanionService.onCompanionGuidanceWithSession != null)
        assertTrue(GoogleMapsAccessibilityDataSourceService.onAccessibilityObservationWithSession != null)

        ctrl2.pause().stop().destroy()
        assertNull(HeadunitSessionStateHolder.onFusedGuidanceChanged)
        coord.onCancelReturnCountdown()
        HeadunitSessionStateHolder.resetToIdle()
    }
}
