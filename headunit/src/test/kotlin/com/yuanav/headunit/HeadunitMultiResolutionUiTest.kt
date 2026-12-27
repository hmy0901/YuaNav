/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.headunit

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.TextView
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.constraintlayout.widget.Guideline
import com.yuanav.renderer.YuaNavMapView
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
        val controller = Robolectric.buildActivity(HeadunitMainActivity::class.java).setup()
        val activity = controller.get()

        val root = activity.findViewById<ViewGroup>(R.id.rootContainer)
        root.measure(
            View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.EXACTLY)
        )
        root.layout(0, 0, widthPx, heightPx)

        // 1. Assert ZERO WebView anywhere in view hierarchy
        assertFalse("WebView MUST NOT be used as native UI", containsWebView(root))

        // 2. Assert default 65% left map / 35% right guidance split
        val guideline = activity.findViewById<Guideline>(R.id.guidelineSplit)
        val lp = guideline.layoutParams as ConstraintLayout.LayoutParams
        assertEquals(0.65f, lp.guidePercent, 0.01f)

        val mapView = activity.findViewById<YuaNavMapView>(R.id.mapView)
        assertTrue("Map width must be ~65% of $widthPx", mapView.width in (widthPx * 0.62).toInt()..(widthPx * 0.68).toInt())

        // 3. P0-D Rule: Startup MUST be IDLE — simulation MUST NOT start until explicitly chosen!
        val simBanner = activity.findViewById<TextView>(R.id.tvSimulationBanner)
        assertEquals("Simulation must NOT start automatically without user selection", View.GONE, simBanner.visibility)

        // 4. Explicitly choose Simulation PoC -> permanent banner becomes VISIBLE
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

        // 5. Verify long road names & extra-large text render cleanly with zero clipping crash
        val currentRoadTv = activity.findViewById<TextView>(R.id.tvCurrentRoadValue)
        currentRoadTv.textSize = 19f * 1.4f
        currentRoadTv.text = longRoadName
        assertEquals(2, currentRoadTv.maxLines)

        // 6. Assert right guidance panel elements are strictly ordered vertically
        val cardCurrent = activity.findViewById<View>(R.id.cardCurrentRoad)
        val cardNext = activity.findViewById<View>(R.id.cardNextTurn)
        val cardFollow = activity.findViewById<View>(R.id.cardFollowingTurn)
        val cardSummary = activity.findViewById<View>(R.id.cardTripSummary)
        assertTrue(cardCurrent.top < cardNext.top)
        assertTrue(cardNext.top < cardFollow.top)
        assertTrue(cardFollow.top < cardSummary.top)

        // 7. Render map frames to real Canvas and verify metrics tracked without error
        val bmp = Bitmap.createBitmap(mapView.width.coerceAtLeast(100), mapView.height.coerceAtLeast(100), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        repeat(5) { mapView.draw(canvas) }
        assertTrue(mapView.metricsTracker.snapshot().totalFrames >= 5)

        // 8. Test adjustable split ratio toggle
        activity.findViewById<View>(R.id.btnSplitRatio).performClick()
        val updatedLp = guideline.layoutParams as ConstraintLayout.LayoutParams
        assertNotEquals(0.65f, updatedLp.guidePercent)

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
    @Config(sdk = [29], qualifiers = "en-w1920dp-h720dp-land-mdpi")
    fun headunitUiAdaptsTo1920x720UltrawideEnglishOnAndroid10() {
        verifyLayoutAtViewport(1920, 720, "SIMULATED NAVIGATION", "Zhongxiao East Road Section 4 / Jianguo South Viaduct Ramp")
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
