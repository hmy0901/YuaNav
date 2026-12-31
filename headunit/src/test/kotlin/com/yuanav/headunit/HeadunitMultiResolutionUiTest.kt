/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.headunit

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.SystemClock
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.yuanav.backend.GoogleMapsNotificationParser
import com.yuanav.backend.OpenHeadunitNavContract
import com.yuanav.navigation.FusedGuidanceState
import com.yuanav.navigation.GuidanceSourceKind
import com.yuanav.navigation.ManeuverDistanceBasis
import com.yuanav.navigation.ManeuverType
import com.yuanav.ui.FollowTurnDisplayLimit
import com.yuanav.ui.UiFontScaleOption
import com.yuanav.ui.YuaNavAppearanceStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], qualifiers = "zh-rTW-w448dp-h720dp-port-mdpi")
class HeadunitMultiResolutionUiTest {

    @Test
    fun standbyAndGuidanceFitAllViewportAndPanelScaleCombinations() {
        HeadunitSessionStateHolder.resetToIdle()
        val controller = Robolectric.buildActivity(HeadunitMainActivity::class.java).setup()
        val activity = controller.get()
        val root = activity.findViewById<ViewGroup>(R.id.rootContainer)
        val prefs = YuaNavAppearanceStore(activity)
        val sizes = listOf(
            320 to 480, 448 to 720, 512 to 800, 800 to 480, 1024 to 600,
            1280 to 720, 1920 to 720, 1920 to 1080
        )
        try {
            ViewCompat.dispatchApplyWindowInsets(root, WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.systemBars(), Insets.of(0, 20, 0, 24))
                .build())
            prefs.uiFontScale = UiFontScaleOption.SUPER_LARGE
            activity.onConfigurationChanged(activity.resources.configuration)
            for ((width, height) in sizes) {
                layout(root, width, height)
                assertTrue(activity.findViewById<View>(R.id.idleDashboardContainer).isShown)
                assertFalse(activity.findViewById<View>(R.id.tvSimulationBanner).isShown)
                assertFalse(containsWebView(root))
                assertInViewport(root, activity.findViewById(R.id.btnSettings))
                assertTextFits(activity.findViewById(R.id.tvIdleHeroTitle))
                assertTouchTargets(root, activity)
            }

            activity.findViewById<View>(R.id.btnIdleOpenCompanion).performClick()
            val guidance = ingestNotification(
                "350 公尺後左轉",
                "測試甲大道二段延伸段 · 隨後 200 公尺右轉測試乙路",
                "12 分鐘 · 4.2 公里 · 預計抵達 13:18"
            )
            assertEquals(2, guidance.maneuvers.size)
            for ((width, height) in sizes) {
                for (scale in listOf(UiFontScaleOption.STANDARD, UiFontScaleOption.EXTRA_LARGE, UiFontScaleOption.SUPER_LARGE)) {
                    prefs.headunitPanelFontScale = scale
                    activity.onConfigurationChanged(activity.resources.configuration)
                    layout(root, width, height)
                    val wide = width >= 600 && width >= height
                    assertEquals(if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL,
                        activity.findViewById<LinearLayout>(R.id.guidanceBody).orientation)
                    assertEquals(View.GONE, activity.findViewById<View>(R.id.mapContainer).visibility)
                    for (id in listOf(R.id.ivNextTurnArrow, R.id.tvNextTurnDistance, R.id.tvNextTurnRoad, R.id.tvEta,
                        R.id.btnSettings, R.id.btnEndNavigation)) {
                        assertInViewport(root, activity.findViewById(id))
                    }
                    assertEquals("350 公尺", activity.findViewById<TextView>(R.id.tvNextTurnDistance).text.toString())
                    assertEquals("13:18", activity.findViewById<TextView>(R.id.tvEta).text.toString())
                    assertTextFits(activity.findViewById(R.id.tvNextTurnDistance))
                    assertTextFits(activity.findViewById(R.id.tvNextTurnRoad), allowEllipsis = true)
                    assertTextFits(activity.findViewById(R.id.tvEta))
                    assertTouchTargets(root, activity)
                    assertEquals(View.GONE, activity.findViewById<View>(R.id.cardThirdTurn).visibility)
                }
            }
        } finally {
            prefs.resetToDefaults()
            controller.pause().stop().destroy()
            HeadunitSessionStateHolder.resetToIdle()
        }
    }

    @Test
    fun notificationSummaryAndTextOnlyOperationRetainEtaWithoutInventingAnArrow() {
        withCompanion { activity, root ->
            val etaOnly = ingestNotification("導航中", null, "預計抵達 13:18")
            assertTrue(etaOnly.firstTurnUnavailable)
            assertFalse(etaOnly.firstStepIsTextOnly)
            layout(root, 448, 720)
            assertEquals(activity.getString(R.string.guidance_turn_unavailable),
                activity.findViewById<TextView>(R.id.tvPrimaryMessage).text.toString())
            assertInViewport(root, activity.findViewById(R.id.tvPrimaryMessage))
            assertInViewport(root, activity.findViewById(R.id.tvEta))
            assertEquals("13:18", activity.findViewById<TextView>(R.id.tvEta).text.toString())
            for (id in listOf(R.id.ivNextTurnArrow, R.id.tvNextTurnDistance, R.id.tvNextTurnRoad,
                R.id.cardFollowingTurn, R.id.cardThirdTurn, R.id.tripTime, R.id.tripDistance)) {
                assertEquals(View.GONE, activity.findViewById<View>(id).visibility)
            }

            val textOnly = ingestNotification("導航中", "前往測試甲路", "預計抵達 13:18")
            assertTrue(textOnly.firstStepIsTextOnly)
            layout(root, 448, 720)
            assertEquals("前往測試甲路", activity.findViewById<TextView>(R.id.tvNextTurnRoad).text.toString())
            assertInViewport(root, activity.findViewById(R.id.tvNextTurnRoad))
            assertInViewport(root, activity.findViewById(R.id.tvEta))
            assertFalse(activity.findViewById<View>(R.id.ivNextTurnArrow).isShown)
            assertFalse(activity.findViewById<View>(R.id.tvNextTurnDistance).isShown)
            assertFalse(activity.findViewById<View>(R.id.tvPrimaryMessage).isShown)

            ingestNotification("正在重新規劃路線", null, null)
            assertTrue(activity.findViewById<TextView>(R.id.tvPrimaryMessage).text
                .contains(activity.getString(R.string.state_rerouting_short)))
            assertFalse(activity.findViewById<View>(R.id.ivNextTurnArrow).isShown)
            assertFalse(activity.findViewById<View>(R.id.cardTripSummary).isShown)
        }
    }

    @Test
    fun followTurnLimitAndHeightBudgetPreserveSegmentLegendAndDropThirdFirst() {
        withCompanion { activity, root ->
            val prefs = YuaNavAppearanceStore(activity)
            val real = ingestNotification(
                "350 公尺後左轉",
                "測試甲路 · 隨後 200 公尺右轉測試乙路",
                "預計抵達 13:18"
            )
            layout(root, 448, 720)
            assertTrue(activity.findViewById<View>(R.id.cardFollowingTurn).isShown)
            assertTrue(activity.findViewById<View>(R.id.tvSegmentDistanceLegend).isShown)
            assertTrue(activity.findViewById<TextView>(R.id.tvFollowingDistanceBasis).text.endsWith("*"))

            // This synthetic panel fixture represents a source capable of supplying three verified steps.
            val aa = GuidanceSourceKind.ANDROID_AUTO_CHANNEL_10
            val structured = real.copy(primarySource = aa, contributingSources = setOf(aa), maneuvers =
                real.maneuvers.map { it.copy(source = aa) } + real.secondManeuver!!.copy(
                    sequenceIndex = 2, roadName = "測試丙路", source = aa,
                    distanceBasis = ManeuverDistanceBasis.FROM_PREVIOUS_TURN
                )
            )
            prefs.followTurnDisplayLimit = FollowTurnDisplayLimit.THREE
            activity.renderFusedGuidance(structured)
            layout(root, 448, 720)
            assertTrue(activity.findViewById<View>(R.id.cardThirdTurn).isShown)

            prefs.headunitPanelFontScale = UiFontScaleOption.SUPER_LARGE
            activity.onConfigurationChanged(activity.resources.configuration)
            activity.renderFusedGuidance(structured)
            layout(root, 320, 480)
            assertFalse(activity.findViewById<View>(R.id.cardThirdTurn).isShown)
            assertInViewport(root, activity.findViewById(R.id.ivNextTurnArrow))
            assertInViewport(root, activity.findViewById(R.id.tvEta))

            prefs.followTurnDisplayLimit = FollowTurnDisplayLimit.ONE
            activity.renderFusedGuidance(structured)
            layout(root, 448, 720)
            assertFalse(activity.findViewById<View>(R.id.cardFollowingTurn).isShown)
            assertFalse(activity.findViewById<View>(R.id.tvSegmentDistanceLegend).isShown)
        }
    }

    @Test
    @Config(qualifiers = "en-w800dp-h480dp-land-mdpi")
    fun englishLongRoadAndSettingsStayReadableAtLargeFont() {
        withCompanion { activity, root ->
            val prefs = YuaNavAppearanceStore(activity)
            prefs.headunitPanelFontScale = UiFontScaleOption.SUPER_LARGE
            activity.onConfigurationChanged(activity.resources.configuration)
            ingestNotification(
                "Turn left in 350 m",
                "Test Road Alpha Extension and Connector to Test Avenue Beta",
                "ETA 13:18"
            )
            layout(root, 800, 480)
            assertTextFits(activity.findViewById(R.id.tvNextTurnRoad), allowEllipsis = true)
            assertInViewport(root, activity.findViewById(R.id.tvEta))
        }

        val controller = Robolectric.buildActivity(HeadunitSettingsActivity::class.java).setup()
        val settings = controller.get()
        val prefs = YuaNavAppearanceStore(settings)
        try {
            prefs.uiFontScale = UiFontScaleOption.SUPER_LARGE
            controller.pause().resume()
            val root = settings.findViewById<ViewGroup>(R.id.settingsRootContainer)
            layout(root, 320, 480)
            assertEquals(LinearLayout.VERTICAL, settings.findViewById<LinearLayout>(R.id.settingsColumnsContainer).orientation)
            assertEquals(View.GONE, settings.findViewById<View>(R.id.experimentalAaContentContainer).visibility)
            assertInViewport(root, settings.findViewById(R.id.btnHuSettingsBack))
            assertTouchTargets(root, settings)
        } finally {
            prefs.resetToDefaults()
            controller.pause().stop().destroy()
        }
    }

    @Test
    @Config(qualifiers = "zh-rCN-w512dp-h800dp-port-mdpi")
    fun simplifiedChineseEtaOnlyKeepsItsLocalizedMessage() {
        withCompanion { activity, root ->
            ingestNotification("导航中", null, "预计到达 13:18")
            layout(root, 512, 800)
            assertEquals("尚未获取转弯信息", activity.findViewById<TextView>(R.id.tvPrimaryMessage).text.toString())
            assertInViewport(root, activity.findViewById(R.id.tvEta))
        }
    }

    @Test
    fun unknownManeuverDrawsNothingAndOverlayButtonsMeetTouchMinimum() {
        val controller = Robolectric.buildActivity(HeadunitSettingsActivity::class.java).setup()
        try {
            val activity = controller.get()
            val arrow = ManeuverArrowView(activity).apply {
                maneuver = ManeuverType.UNKNOWN
                arrowColor = Color.WHITE
            }
            val bitmap = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
            layout(arrow, 96, 96)
            arrow.draw(Canvas(bitmap))
            val pixels = IntArray(96 * 96)
            bitmap.getPixels(pixels, 0, 96, 0, 0, 96, 96)
            assertTrue(pixels.all { it == Color.TRANSPARENT })

            val overlay = LayoutInflater.from(activity).inflate(R.layout.overlay_large_font_guidance, null)
            for (id in listOf(R.id.btnOverlayReturn, R.id.btnCloseOverlay)) {
                overlay.findViewById<View>(id).setOnClickListener { }
            }
            layout(overlay, 320, 196)
            assertTouchTargets(overlay, activity)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun aaBridgeRendersAnonymousChannel10TelemetryAndClearsOnStop() {
        HeadunitSessionStateHolder.resetToIdle()
        val intent = Intent(HeadunitMainActivity.ACTION_OPEN_AA_BRIDGE)
        val controller = Robolectric.buildActivity(HeadunitMainActivity::class.java, intent).setup()
        val activity = controller.get()
        try {
            assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.cardTelemetryWaiting).visibility)
            activity.sendBroadcast(Intent(OpenHeadunitNavContract.ACTION_NAVIGATION_UPDATE).apply {
                putExtra(OpenHeadunitNavContract.EXTRA_DISTANCE_METERS, 420)
                putExtra(OpenHeadunitNavContract.EXTRA_ROAD, "測試甲路")
                putExtra(OpenHeadunitNavContract.EXTRA_NEXT_EVENT_TYPE, OpenHeadunitNavContract.EVENT_TURN)
                putExtra(OpenHeadunitNavContract.EXTRA_TURN_SIDE, OpenHeadunitNavContract.TURN_SIDE_RIGHT)
                putExtra(OpenHeadunitNavContract.EXTRA_ESTIMATED_ARRIVAL, "16:25")
            })
            ShadowLooper.idleMainLooper()
            assertEquals("420 公尺", activity.findViewById<TextView>(R.id.tvNextTurnDistance).text.toString())
            assertEquals("測試甲路", activity.findViewById<TextView>(R.id.tvNextTurnRoad).text.toString())
            assertEquals("16:25", activity.findViewById<TextView>(R.id.tvEta).text.toString())

            activity.sendBroadcast(Intent(OpenHeadunitNavContract.ACTION_NAVIGATION_UPDATE).apply {
                putExtra(OpenHeadunitNavContract.EXTRA_DISTANCE_METERS, -1)
                putExtra(OpenHeadunitNavContract.EXTRA_NEXT_EVENT_TYPE, OpenHeadunitNavContract.EVENT_UNKNOWN)
            })
            ShadowLooper.idleMainLooper()
            assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.cardTelemetryWaiting).visibility)
            assertEquals(View.GONE, activity.findViewById<View>(R.id.cardNextTurn).visibility)
        } finally {
            controller.pause().stop().destroy()
            HeadunitSessionStateHolder.resetToIdle()
        }
    }

    private fun withCompanion(test: (HeadunitMainActivity, ViewGroup) -> Unit) {
        HeadunitSessionStateHolder.resetToIdle()
        val intent = Intent(HeadunitMainActivity.ACTION_OPEN_COMPANION)
        val controller = Robolectric.buildActivity(HeadunitMainActivity::class.java, intent).setup()
        val activity = controller.get()
        try {
            test(activity, activity.findViewById(R.id.rootContainer))
        } finally {
            YuaNavAppearanceStore(activity).resetToDefaults()
            controller.pause().stop().destroy()
            HeadunitSessionStateHolder.resetToIdle()
        }
    }

    private fun ingestNotification(title: String, text: String?, subText: String?): FusedGuidanceState {
        val observed = SystemClock.elapsedRealtime()
        val token = HeadunitSessionStateHolder.captureSessionToken()
        val parsed = GoogleMapsNotificationParser.parse(
            title, text, subText, observedMonotonicMs = observed
        )
        val fused = HeadunitSessionStateHolder.ingestGuidanceObservation(
            GoogleMapsNotificationParser.toGuidanceObservation(parsed, token.sessionId, observed),
            capturedToken = token
        )
        ShadowLooper.idleMainLooper()
        return fused
    }

    private fun layout(view: View, width: Int, height: Int) {
        repeat(2) {
            view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
            view.layout(0, 0, width, height)
        }
    }

    private fun assertInViewport(root: View, view: View) {
        val loc = IntArray(2)
        val origin = IntArray(2)
        root.getLocationInWindow(origin)
        view.getLocationInWindow(loc)
        val name = view.resources.getResourceEntryName(view.id)
        assertTrue("$name should be visible and measured", view.isShown && view.width > 0 && view.height > 0)
        assertTrue("$name clipped horizontally at ${root.width}dp",
            loc[0] >= origin[0] && loc[0] + view.width <= origin[0] + root.width)
        assertTrue("$name clipped vertically at ${root.height}dp",
            loc[1] >= origin[1] && loc[1] + view.height <= origin[1] + root.height)
    }

    private fun assertTextFits(view: TextView, allowEllipsis: Boolean = false) {
        val text = checkNotNull(view.layout)
        assertTrue(text.height <= view.height - view.compoundPaddingTop - view.compoundPaddingBottom)
        for (i in 0 until text.lineCount) {
            val innerWidth = view.width - view.compoundPaddingLeft - view.compoundPaddingRight
            assertTrue(text.getLineMax(i) <= innerWidth + 1)
            if (!allowEllipsis) assertEquals(0, text.getEllipsisCount(i))
        }
    }

    private fun assertTouchTargets(view: View, activity: android.app.Activity) {
        if (view.visibility != View.VISIBLE) return
        if (view.isClickable && view !is android.widget.ScrollView) {
            val minSize = activity.resources.getDimensionPixelSize(R.dimen.hu_touch_target)
            assertTrue("Clickable view ${view.id} is ${view.width}×${view.height}",
                view.width >= minSize && view.height >= minSize)
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) assertTouchTargets(view.getChildAt(i), activity)
        }
    }

    private fun containsWebView(view: View): Boolean =
        view is WebView || view is ViewGroup && (0 until view.childCount).any { containsWebView(view.getChildAt(it)) }
}
