/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.headunit

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.constraintlayout.widget.Guideline
import com.yuanav.backend.OpenHeadunitNavContract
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
import org.robolectric.shadows.ShadowLooper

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

        // Verify top bar controls fit cleanly inside viewport width without right-edge clipping
        val btnSettings = activity.findViewById<View>(R.id.btnSettings)
        val settingsLoc = IntArray(2)
        btnSettings.getLocationInWindow(settingsLoc)
        assertTrue(
            "Settings button right edge (${settingsLoc[0] + btnSettings.width}) must fit within $widthPx",
            settingsLoc[0] + btnSettings.width <= widthPx + 1
        )

        // 2. Open Route D / Companion stage without live telemetry -> calm waiting card
        activity.findViewById<View>(R.id.btnIdleOpenCompanion).performClick()
        ShadowLooper.idleMainLooper()
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.cardTelemetryWaiting).visibility)
        assertEquals(View.GONE, activity.findViewById<View>(R.id.cardNextTurn).visibility)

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

        // 4. Verify 150% -> 200% font cycling + long road names render cleanly with maxLines=3 anti-clipping
        val appearance = YuaNavAppearanceStore(activity)
        appearance.headunitPanelFontScale = UiFontScaleOption.EXTRA_LARGE
        activity.findViewById<View>(R.id.btnCycleFont).performClick()
        assertEquals(UiFontScaleOption.SUPER_LARGE, appearance.headunitPanelFontScale)
        val nextRoadTv = activity.findViewById<TextView>(R.id.tvNextTurnRoad)
        nextRoadTv.text = longRoadName
        assertEquals(3, nextRoadTv.maxLines)

        // 5. Assert right guidance panel prioritizes Next Turn -> Trip Summary cleanly vertically
        val cardNext = activity.findViewById<View>(R.id.cardNextTurn)
        val cardSummary = activity.findViewById<View>(R.id.cardTripSummary)
        assertTrue(cardNext.top < cardSummary.top)

        // 6. Render map frames to real Canvas and verify metrics tracked without error
        val bmp = Bitmap.createBitmap(mapView.width.coerceAtLeast(100), mapView.height.coerceAtLeast(100), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        repeat(5) { mapView.draw(canvas) }
        assertTrue(mapView.metricsTracker.snapshot().totalFrames >= 5)

        // 7. Test adjustable split ratio toggle (65/35 -> 60/40 -> 70/30 -> 100%)
        activity.findViewById<View>(R.id.btnSplitRatio).performClick()
        val updatedLp = guideline.layoutParams as ConstraintLayout.LayoutParams
        assertNotEquals(0.65f, updatedLp.guidePercent)
        assertEquals(HeadunitLayoutOption.SPLIT_60_40, YuaNavAppearanceStore(activity).headunitLayout)

        appearance.resetToDefaults()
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

        // Top bar wraps to 2 rows, Idle dashboard stacks vertically -> ZERO horizontal clipping!
        assertEquals(LinearLayout.VERTICAL, activity.findViewById<LinearLayout>(R.id.topAutomotiveBarContainer).orientation)
        assertEquals(LinearLayout.VERTICAL, activity.findViewById<LinearLayout>(R.id.idleColumnsContainer).orientation)

        val btnSettings = activity.findViewById<View>(R.id.btnSettings)
        assertTrue("Settings button must fit inside 412px width", btnSettings.right <= 412)

        // Enter AA Bridge workspace -> stacked vertically (mapContainer above guidanceScroll, both full width!)
        activity.findViewById<View>(R.id.btnIdleOpenCompanion).performClick()
        ShadowLooper.idleMainLooper()
        root.measure(
            View.MeasureSpec.makeMeasureSpec(412, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(915, View.MeasureSpec.EXACTLY)
        )
        root.layout(0, 0, 412, 915)

        val mapContainer = activity.findViewById<View>(R.id.mapContainer)
        val guidanceScroll = activity.findViewById<View>(R.id.guidanceScroll)
        assertEquals(412, mapContainer.width)
        assertEquals(412, guidanceScroll.width)
        assertTrue("Guidance panel must sit below stage on narrow portrait phone", guidanceScroll.top >= mapContainer.bottom)

        controller.pause().stop().destroy()

        // Also verify HeadunitSettingsActivity switches to single-column stack on portrait phone
        val settingsCtrl = Robolectric.buildActivity(HeadunitSettingsActivity::class.java).setup()
        val settingsAct = settingsCtrl.get()
        assertEquals(LinearLayout.VERTICAL, settingsAct.findViewById<LinearLayout>(R.id.settingsColumnsContainer).orientation)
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
