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

    private fun verifyLayoutAtViewport(widthPx: Int, heightPx: Int, expectedSimMarker: String, longRoadName: String) {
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

        // 2. Open Route D / Companion stage without live telemetry -> calm waiting card (no noisy Unknown hero)
        activity.findViewById<View>(R.id.btnIdleOpenCompanion).performClick()
        ShadowLooper.idleMainLooper()
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.cardTelemetryWaiting).visibility)
        assertEquals(View.GONE, activity.findViewById<View>(R.id.cardNextTurn).visibility)

        // Return to idle, then explicitly choose Dev Simulation PoC -> permanent red banner becomes VISIBLE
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

        // 3. Assert default 65% left stage / 35% right guidance split
        val guideline = activity.findViewById<Guideline>(R.id.guidelineSplit)
        val lp = guideline.layoutParams as ConstraintLayout.LayoutParams
        assertEquals(0.65f, lp.guidePercent, 0.01f)

        val mapView = activity.findViewById<YuaNavMapView>(R.id.mapView)
        assertTrue("Map width must be ~65% of $widthPx", mapView.width in (widthPx * 0.62).toInt()..(widthPx * 0.68).toInt())

        // 4. Verify 150% extra-large font scale + long road names render cleanly with maxLines=2 anti-clipping
        val appearance = YuaNavAppearanceStore(activity)
        appearance.headunitPanelFontScale = UiFontScaleOption.EXTRA_LARGE
        activity.findViewById<View>(R.id.btnCycleFont).performClick()
        val nextRoadTv = activity.findViewById<TextView>(R.id.tvNextTurnRoad)
        nextRoadTv.text = longRoadName
        assertEquals(2, nextRoadTv.maxLines)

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
    @Config(sdk = [29], qualifiers = "zh-rTW-w1024dp-h600dp-land-mdpi")
    fun headunitUiAdaptsTo1024x600TraditionalChineseOnAndroid10() {
        verifyLayoutAtViewport(1024, 600, "模擬導航", "市民大道高架橋往建國南路出口匝道（長路名測試）")
    }

    @Test
    @Config(sdk = [29], qualifiers = "zh-rTW-w1280dp-h720dp-land-mdpi")
    fun headunitUiAdaptsTo1280x720TraditionalChineseOnAndroid10() {
        verifyLayoutAtViewport(1280, 720, "模擬導航", "忠孝東路四段與光復南路交會口（大字體不裁切測試）")
    }

    @Test
    @Config(sdk = [29], qualifiers = "zh-rCN-w1280dp-h800dp-land-mdpi")
    fun headunitUiAdaptsToTabS9LandscapeSimplifiedChineseOnAndroid10() {
        verifyLayoutAtViewport(1280, 800, "模拟导航", "复兴南路一段与市民大道高架桥交叉口（简体中文测试）")
    }

    @Test
    @Config(sdk = [29], qualifiers = "en-w1920dp-h720dp-land-mdpi")
    fun headunitUiAdaptsTo1920x720UltrawideEnglishOnAndroid10() {
        verifyLayoutAtViewport(1920, 720, "SIMULATED NAVIGATION", "Zhongxiao East Road Section 4 / Jianguo South Viaduct Ramp")
    }

    @Test
    @Config(sdk = [29], qualifiers = "zh-rTW-w1280dp-h720dp-land-mdpi")
    fun headunitReceivesLiveAaChannel10TelemetryAndClearsOnStop() {
        HeadunitSessionStateHolder.resetToIdle()
        val intent = Intent(HeadunitMainActivity.ACTION_OPEN_AA_BRIDGE)
        val controller = Robolectric.buildActivity(HeadunitMainActivity::class.java, intent).setup()
        val activity = controller.get()

        // Initially calm waiting card (no fabricated turns)
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.cardTelemetryWaiting).visibility)
        assertEquals(View.GONE, activity.findViewById<View>(R.id.cardNextTurn).visibility)

        // Deliver real-format Open Headunit Channel 10 NAVIGATION_UPDATE broadcast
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
        // Following turn is NOT provided by Open Headunit broadcast -> MUST remain GONE (never fabricated)
        assertEquals(View.GONE, activity.findViewById<View>(R.id.cardFollowingTurn).visibility)

        // Deliver STOP broadcast -> immediately clears back to calm waiting card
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
