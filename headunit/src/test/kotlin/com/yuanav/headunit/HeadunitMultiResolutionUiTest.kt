/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.headunit

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.constraintlayout.widget.Guideline
import com.yuanav.backend.OpenHeadunitNavContract
import com.yuanav.navigation.GuidanceCapabilityMatrix
import com.yuanav.navigation.GuidanceObservation
import com.yuanav.navigation.GuidanceSourceKind
import com.yuanav.navigation.GuidanceTrustState
import com.yuanav.navigation.ManeuverDistanceBasis
import com.yuanav.navigation.ManeuverType
import com.yuanav.navigation.UpcomingManeuver
import com.yuanav.renderer.YuaNavMapView
import com.yuanav.ui.HeadunitLayoutOption
import com.yuanav.ui.UiFontScaleOption
import com.yuanav.ui.YuaNavAppearanceStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Duration
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowSystemClock

@RunWith(RobolectricTestRunner::class)
class HeadunitMultiResolutionUiTest {

    private fun verifyLandscapeViewport(widthPx: Int, heightPx: Int, expectedSimMarker: String, longRoadName: String) {
        HeadunitSessionStateHolder.resetToIdle()
        val controller = Robolectric.buildActivity(HeadunitMainActivity::class.java).setup()
        val activity = controller.get()

        val root = activity.findViewById<ViewGroup>(R.id.rootContainer)
        root.measure(
            View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.EXACTLY)
        )
        root.layout(0, 0, widthPx, heightPx)

        // 1. Default IDLE startup: NO WebView instantiated & NO Simulation running automatically!
        assertFalse("WebView must remain lazy/uninstantiated outside isolated Web Preview", containsWebView(root))
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.idleDashboardContainer).visibility)
        assertEquals(View.GONE, activity.findViewById<View>(R.id.activeWorkspaceContainer).visibility)
        val simBanner = activity.findViewById<TextView>(R.id.tvSimulationBanner)
        assertEquals(View.GONE, simBanner.visibility)

        // Top bar controls fit cleanly inside viewport width without right-edge clipping
        val btnSettings = activity.findViewById<View>(R.id.btnSettings)
        val settingsLoc = IntArray(2)
        btnSettings.getLocationInWindow(settingsLoc)
        assertTrue(
            "Settings button right edge (${settingsLoc[0] + btnSettings.width}) must fit within $widthPx",
            settingsLoc[0] + btnSettings.width <= widthPx + 1
        )

        // 2. Open Companion stage without live telemetry -> calm waiting card, AA button hidden on Maps-first stage!
        activity.findViewById<View>(R.id.btnIdleOpenCompanion).performClick()
        ShadowLooper.idleMainLooper()
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.cardTelemetryWaiting).visibility)
        assertEquals(View.GONE, activity.findViewById<View>(R.id.cardNextTurn).visibility)
        assertEquals(View.GONE, activity.findViewById<View>(R.id.btnStageAaSelfMode).visibility)

        // Return to idle, then explicitly choose Dev Simulation PoC -> permanent red banner visible
        activity.findViewById<View>(R.id.btnEndNavigation).performClick()
        activity.findViewById<View>(R.id.btnSimToggle).performClick()
        ShadowLooper.idleMainLooper()
        root.measure(
            View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.EXACTLY)
        )
        root.layout(0, 0, widthPx, heightPx)

        assertEquals(View.VISIBLE, simBanner.visibility)
        assertTrue(
            "Expected banner '${simBanner.text}' to contain '$expectedSimMarker'",
            simBanner.text.toString().contains(expectedSimMarker)
        )

        // 3. Assert default 65% left stage / 35% right guidance split on landscape >=640dp
        val guideline = activity.findViewById<Guideline>(R.id.guidelineSplit)
        val lp = guideline.layoutParams as ConstraintLayout.LayoutParams
        assertEquals(0.65f, lp.guidePercent, 0.01f)

        val mapView = activity.findViewById<YuaNavMapView>(R.id.mapView)
        assertTrue("Map width must be ~65% of $widthPx", mapView.width in (widthPx * 0.60).toInt()..(widthPx * 0.68).toInt())

        // 4. Verify 150% -> 200% font cycling + long road names render cleanly
        val appearance = YuaNavAppearanceStore(activity)
        appearance.headunitPanelFontScale = UiFontScaleOption.EXTRA_LARGE
        activity.findViewById<View>(R.id.btnCycleFont).performClick()
        assertEquals(UiFontScaleOption.SUPER_LARGE, appearance.headunitPanelFontScale)
        val nextRoadTv = activity.findViewById<TextView>(R.id.tvNextTurnRoad)
        nextRoadTv.text = longRoadName
        assertTrue(nextRoadTv.maxLines in 2..3)

        // 5. Assert right guidance panel prioritizes Next Turn -> Trip Summary cleanly vertically
        val cardNext = activity.findViewById<View>(R.id.cardNextTurn)
        val cardSummary = activity.findViewById<View>(R.id.cardTripSummary)
        assertTrue(cardNext.top < cardSummary.top)

        // 6. Render map frames to real Canvas and verify metrics tracked without error
        val bmp = Bitmap.createBitmap(mapView.width.coerceAtLeast(100), mapView.height.coerceAtLeast(100), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        repeat(5) { mapView.draw(canvas) }
        assertTrue(mapView.metricsTracker.snapshot().totalFrames >= 5)

        // 7. Test adjustable split ratio toggle (65/35 -> 70/30)
        activity.findViewById<View>(R.id.btnSplitRatio).performClick()
        val updatedLp = guideline.layoutParams as ConstraintLayout.LayoutParams
        assertNotEquals(0.65f, updatedLp.guidePercent)
        assertEquals(HeadunitLayoutOption.SPLIT_70_30, YuaNavAppearanceStore(activity).headunitLayout)

        appearance.resetToDefaults()
        controller.pause().stop().destroy()
    }

    private fun verifySplitRightPaneNoScrollFirstTurn(widthPx: Int, heightPx: Int, expectThirdTurnVisible: Boolean) {
        HeadunitSessionStateHolder.resetToIdle()
        HeadunitSessionStateHolder.startNewSession(1L)
        val intent = Intent(HeadunitMainActivity.ACTION_OPEN_COMPANION)
        val controller = Robolectric.buildActivity(HeadunitMainActivity::class.java, intent).setup()
        val activity = controller.get()

        val root = activity.findViewById<ViewGroup>(R.id.rootContainer)
        root.measure(
            View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.EXACTLY)
        )
        root.layout(0, 0, widthPx, heightPx)

        // Push authentic 3-turn fused guidance observation
        val nowMono = SystemClock.elapsedRealtime()
        HeadunitSessionStateHolder.ingestGuidanceObservation(
            GuidanceObservation(
                sessionId = "gen-1",
                source = GuidanceSourceKind.GOOGLE_MAPS_ACCESSIBILITY,
                observedMonotonicMs = nowMono,
                ttlMs = GuidanceCapabilityMatrix.ACCESSIBILITY_TTL_MS,
                trustState = GuidanceTrustState.VERIFIED_LIVE,
                maneuvers = listOf(
                    UpcomingManeuver(0, ManeuverType.LEFT, "市民大道高架道路往信義計畫區", null, 320, ManeuverDistanceBasis.FROM_CURRENT_POSITION, source = GuidanceSourceKind.GOOGLE_MAPS_ACCESSIBILITY, observedMonotonicMs = nowMono),
                    UpcomingManeuver(1, ManeuverType.RIGHT, "建國南路一段", null, 450, ManeuverDistanceBasis.FROM_PREVIOUS_TURN, source = GuidanceSourceKind.GOOGLE_MAPS_ACCESSIBILITY, observedMonotonicMs = nowMono),
                    UpcomingManeuver(2, ManeuverType.SLIGHT_LEFT, "忠孝東路四段", null, 600, ManeuverDistanceBasis.FROM_PREVIOUS_TURN, source = GuidanceSourceKind.GOOGLE_MAPS_ACCESSIBILITY, observedMonotonicMs = nowMono)
                ),
                currentRoad = "復興南路一段",
                etaText = "15:42",
                remainingDistanceMeters = 4200,
                remainingDurationSeconds = 720
            )
        )
        ShadowLooper.idleMainLooper()
        root.measure(
            View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.EXACTLY)
        )
        root.layout(0, 0, widthPx, heightPx)

        // In narrow split pane (<640dp), left mapContainer MUST be GONE so right pane takes 100% width!
        assertEquals(View.GONE, activity.findViewById<View>(R.id.mapContainer).visibility)
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.panelQuickActionsRow).visibility)
        val cardNext = activity.findViewById<View>(R.id.cardNextTurn)
        assertEquals(View.VISIBLE, cardNext.visibility)
        assertEquals("320 公尺", activity.findViewById<TextView>(R.id.tvNextTurnDistance).text.toString())

        // CRITICAL Section 5 check: 1st maneuver hero card MUST be visible inside viewport WITHOUT scrolling!
        val loc = IntArray(2)
        cardNext.getLocationInWindow(loc)
        assertTrue(
            "1st maneuver card bottom (${loc[1] + cardNext.height}) must fit inside viewport height $heightPx without scrolling",
            loc[1] >= 0 && (loc[1] + cardNext.height) <= heightPx
        )

        if (expectThirdTurnVisible) {
            assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.cardFollowingTurn).visibility)
            assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.cardThirdTurn).visibility)
            assertEquals("建國南路一段", activity.findViewById<TextView>(R.id.tvFollowingTurnRoad).text.toString())
            assertEquals("忠孝東路四段", activity.findViewById<TextView>(R.id.tvThirdTurnRoad).text.toString())
        }

        // Rerouting MUST immediately clear 2nd & 3rd turns!
        ShadowSystemClock.advanceBy(Duration.ofMillis(1000L))
        HeadunitSessionStateHolder.ingestGuidanceObservation(
            GuidanceObservation(
                sessionId = "gen-1",
                source = GuidanceSourceKind.GOOGLE_MAPS_NOTIFICATION,
                observedMonotonicMs = SystemClock.elapsedRealtime(),
                ttlMs = GuidanceCapabilityMatrix.NOTIFICATION_TTL_MS,
                trustState = GuidanceTrustState.PARTIAL_LIVE,
                isRerouting = true
            )
        )
        ShadowLooper.idleMainLooper()
        assertEquals(View.GONE, activity.findViewById<View>(R.id.cardFollowingTurn).visibility)
        assertEquals(View.GONE, activity.findViewById<View>(R.id.cardThirdTurn).visibility)

        controller.pause().stop().destroy()
    }

    @Test
    @Config(sdk = [29], qualifiers = "zh-rTW-w800dp-h480dp-land-mdpi")
    fun headunitUiAdaptsTo800x480SmallHeadunitWithoutClipping() {
        verifyLandscapeViewport(800, 480, "模擬導航", "市民大道高架橋往信義區方向（800×480 測試）")
    }

    @Test
    @Config(sdk = [29], qualifiers = "zh-rTW-w1024dp-h600dp-land-mdpi")
    fun headunitUiAdaptsTo1024x600TraditionalChineseOnAndroid10() {
        verifyLandscapeViewport(1024, 600, "模擬導航", "市民大道高架橋往建國南路出口匝道（長路名測試）")
    }

    @Test
    @Config(sdk = [29], qualifiers = "zh-rTW-w1280dp-h720dp-land-mdpi")
    fun headunitUiAdaptsTo1280x720TraditionalChineseOnAndroid10() {
        verifyLandscapeViewport(1280, 720, "模擬導航", "忠孝東路四段與光復南路交會口（大字體不裁切測試）")
    }

    @Test
    @Config(sdk = [29], qualifiers = "zh-rCN-w1280dp-h800dp-land-mdpi")
    fun headunitUiAdaptsToTabS9LandscapeSimplifiedChineseOnAndroid10() {
        verifyLandscapeViewport(1280, 800, "模拟导航", "复兴南路一段与市民大道高架桥交叉口（简体中文测试）")
    }

    @Test
    @Config(sdk = [29], qualifiers = "en-w1920dp-h720dp-land-mdpi")
    fun headunitUiAdaptsTo1920x720UltrawideEnglishOnAndroid10() {
        verifyLandscapeViewport(1920, 720, "SIMULATED NAVIGATION", "Zhongxiao East Road Section 4 / Jianguo South Viaduct Ramp")
    }

    @Test
    @Config(sdk = [29], qualifiers = "zh-rTW-w1920dp-h1080dp-land-mdpi")
    fun headunitUiAdaptsTo1920x1080FullHdTraditionalChinese() {
        verifyLandscapeViewport(1920, 1080, "模擬導航", "新生高架道路往士林北投交流道方向（1080p 測試）")
    }

    @Test
    @Config(sdk = [29], qualifiers = "zh-rTW-w915dp-h412dp-land-mdpi")
    fun headunitUiAdaptsToS25UltraPhoneLandscapeShortHeightWithoutClipping() {
        verifyLandscapeViewport(915, 412, "模擬導航", "市民大道高架道路往信義計畫區（S25 Ultra 橫向短高度）")
    }

    @Test
    @Config(sdk = [29], qualifiers = "zh-rTW-w448dp-h720dp-port-mdpi")
    fun splitScreenRightPane35PctOf1280x720RendersThreeTurnsWithoutScrollingFirstTurn() {
        verifySplitRightPaneNoScrollFirstTurn(448, 720, expectThirdTurnVisible = true)
    }

    @Test
    @Config(sdk = [29], qualifiers = "zh-rTW-w512dp-h800dp-port-mdpi")
    fun splitScreenRightPane40PctOfTabS9RendersThreeTurnsWithoutScrollingFirstTurn() {
        verifySplitRightPaneNoScrollFirstTurn(512, 800, expectThirdTurnVisible = true)
    }

    @Test
    @Config(sdk = [29], qualifiers = "zh-rTW-w320dp-h480dp-port-mdpi")
    fun crampedNarrowSplitPaneOf800x480AlwaysKeepsFirstTurnVisibleWithoutScrolling() {
        verifySplitRightPaneNoScrollFirstTurn(320, 480, expectThirdTurnVisible = false)
    }

    @Test
    @Config(sdk = [29], qualifiers = "zh-rTW-w412dp-h915dp-port-mdpi")
    fun headunitUiAndSettingsSwitchToVerticalStackOnPhonePortraitWithoutClipping() {
        HeadunitSessionStateHolder.resetToIdle()
        val controller = Robolectric.buildActivity(HeadunitMainActivity::class.java).setup()
        val activity = controller.get()

        val root = activity.findViewById<ViewGroup>(R.id.rootContainer)
        root.measure(
            View.MeasureSpec.makeMeasureSpec(412, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(915, View.MeasureSpec.EXACTLY)
        )
        root.layout(0, 0, 412, 915)

        assertEquals(LinearLayout.VERTICAL, activity.findViewById<LinearLayout>(R.id.topAutomotiveBarContainer).orientation)
        assertEquals(LinearLayout.VERTICAL, activity.findViewById<LinearLayout>(R.id.idleColumnsContainer).orientation)

        val btnSettings = activity.findViewById<View>(R.id.btnSettings)
        assertTrue("Settings button must fit inside 412px width", btnSettings.right <= 412)

        // Enter Native Maps Companion workspace on narrow portrait -> dedicated full-width guidance panel (1st turn at top!)
        activity.findViewById<View>(R.id.btnIdleOpenCompanion).performClick()
        ShadowLooper.idleMainLooper()
        root.measure(
            View.MeasureSpec.makeMeasureSpec(412, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(915, View.MeasureSpec.EXACTLY)
        )
        root.layout(0, 0, 412, 915)

        assertEquals(View.GONE, activity.findViewById<View>(R.id.mapContainer).visibility)
        assertEquals(412, activity.findViewById<View>(R.id.guidanceScroll).width)

        controller.pause().stop().destroy()

        // Verify HeadunitSettingsActivity stacks single-column AND keeps experimental AA collapsed by default!
        val settingsCtrl = Robolectric.buildActivity(HeadunitSettingsActivity::class.java).setup()
        val settingsAct = settingsCtrl.get()
        assertEquals(LinearLayout.VERTICAL, settingsAct.findViewById<LinearLayout>(R.id.settingsColumnsContainer).orientation)
        assertEquals(View.GONE, settingsAct.findViewById<View>(R.id.experimentalAaContentContainer).visibility)
        settingsCtrl.pause().stop().destroy()
    }

    @Test
    @Config(sdk = [29], qualifiers = "zh-rTW-w1280dp-h720dp-land-mdpi")
    fun headunitReceivesLiveAaChannel10TelemetryAndClearsOnStop() {
        HeadunitSessionStateHolder.resetToIdle()
        val intent = Intent(HeadunitMainActivity.ACTION_OPEN_AA_BRIDGE)
        val controller = Robolectric.buildActivity(HeadunitMainActivity::class.java, intent).setup()
        val activity = controller.get()

        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.cardTelemetryWaiting).visibility)
        assertEquals(View.GONE, activity.findViewById<View>(R.id.cardNextTurn).visibility)

        val navIntent = Intent(OpenHeadunitNavContract.ACTION_NAVIGATION_UPDATE).apply {
            putExtra(OpenHeadunitNavContract.EXTRA_DISTANCE_METERS, 420)
            putExtra(OpenHeadunitNavContract.EXTRA_ROAD, "忠孝東路四段")
            putExtra(OpenHeadunitNavContract.EXTRA_CURRENT_ROAD, "復興南路一段")
            putExtra(OpenHeadunitNavContract.EXTRA_DESTINATION, "台北 101")
            putExtra(OpenHeadunitNavContract.EXTRA_NEXT_EVENT_TYPE, OpenHeadunitNavContract.EVENT_TURN)
            putExtra(OpenHeadunitNavContract.EXTRA_TURN_SIDE, OpenHeadunitNavContract.TURN_SIDE_RIGHT)
            putExtra(OpenHeadunitNavContract.EXTRA_TOTAL_DISTANCE_METERS, 3200)
            putExtra(OpenHeadunitNavContract.EXTRA_TOTAL_TIME_SECONDS, 480L)
            putExtra(OpenHeadunitNavContract.EXTRA_ESTIMATED_ARRIVAL, "16:25")
        }
        activity.sendBroadcast(navIntent)
        ShadowLooper.idleMainLooper()

        assertEquals(View.GONE, activity.findViewById<View>(R.id.cardTelemetryWaiting).visibility)
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.cardNextTurn).visibility)
        assertEquals("420 公尺", activity.findViewById<TextView>(R.id.tvNextTurnDistance).text.toString())
        assertEquals("忠孝東路四段", activity.findViewById<TextView>(R.id.tvNextTurnRoad).text.toString())
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.cardCurrentRoad).visibility)
        assertEquals("復興南路一段", activity.findViewById<TextView>(R.id.tvCurrentRoadValue).text.toString())
        assertEquals("16:25", activity.findViewById<TextView>(R.id.tvEta).text.toString())
        assertEquals(View.GONE, activity.findViewById<View>(R.id.cardFollowingTurn).visibility)

        val stopIntent = Intent(OpenHeadunitNavContract.ACTION_NAVIGATION_UPDATE).apply {
            putExtra(OpenHeadunitNavContract.EXTRA_DISTANCE_METERS, -1)
            putExtra(OpenHeadunitNavContract.EXTRA_NEXT_EVENT_TYPE, OpenHeadunitNavContract.EVENT_UNKNOWN)
        }
        activity.sendBroadcast(stopIntent)
        ShadowLooper.idleMainLooper()
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.cardTelemetryWaiting).visibility)
        assertEquals(View.GONE, activity.findViewById<View>(R.id.cardNextTurn).visibility)

        controller.pause().stop().destroy()
    }

    private fun containsWebView(view: View): Boolean {
        if (view is WebView) return true
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                if (containsWebView(view.getChildAt(i))) return true
            }
        }
        return false
    }
}
