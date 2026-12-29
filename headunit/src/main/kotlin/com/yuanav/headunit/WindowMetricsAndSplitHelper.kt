/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.headunit

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Point
import android.net.Uri
import android.os.Build
import android.util.DisplayMetrics
import android.view.View
import android.view.WindowManager
import com.yuanav.backend.GoogleMapsIntentHandoffProvider
import com.yuanav.linkresolver.ResolvedDestination
import com.yuanav.navigation.web.LocalMapsEmbeddingProbe
import kotlin.math.roundToInt

enum class SplitPanePosition {
    FULLSCREEN,
    RIGHT,
    LEFT,
    TOP,
    BOTTOM,
    UNKNOWN
}

data class WindowSplitReport(
    val isInMultiWindowMode: Boolean,
    val windowWidthPx: Int,
    val windowHeightPx: Int,
    val windowWidthDp: Int,
    val windowHeightDp: Int,
    val displayWidthPx: Int,
    val displayHeightPx: Int,
    val yuaNavWidthPercent: Int,
    val estimatedAdjacentPercent: Int,
    val panePosition: SplitPanePosition,
    val canControlSystemSplitDivider: Boolean = false
)

enum class MapsLaunchOutcome {
    LAUNCHED_ADJACENT_IN_SPLIT,
    LAUNCHED_ADJACENT_REQUESTED_FROM_FULLSCREEN,
    LAUNCHED_FULLSCREEN_FALLBACK,
    MAPS_NOT_INSTALLED,
    FAILED_BAL_OR_SECURITY
}

/**
 * Official public Android API helper for real window metrics measurement and compliant
 * Google Maps split-screen launch (Section 3 & 5).
 *
 * Strictly uses public SDK APIs:
 * - API 30+: `WindowManager.currentWindowMetrics` & `maximumWindowMetrics`
 * - API 29: `Display.getRealSize` + actual root view / configuration window bounds
 * - ZERO hidden APIs, ZERO private Binder calls, ZERO pretending to move the OS split divider.
 */
object WindowMetricsAndSplitHelper {

    fun measure(activity: Activity, rootView: View? = null): WindowSplitReport {
        val density = activity.resources.displayMetrics.density.coerceAtLeast(0.75f)
        val inMultiWindow = activity.isInMultiWindowMode

        var winW: Int
        var winH: Int
        var dispW: Int
        var dispH: Int

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val wm = activity.windowManager
            val cur = wm.currentWindowMetrics.bounds
            val max = wm.maximumWindowMetrics.bounds
            winW = cur.width()
            winH = cur.height()
            dispW = max.width().coerceAtLeast(winW)
            dispH = max.height().coerceAtLeast(winH)
        } else {
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION")
            activity.windowManager.defaultDisplay?.getMetrics(dm)
            val real = Point()
            @Suppress("DEPRECATION")
            activity.windowManager.defaultDisplay?.getRealSize(real)
            val fallbackW = (activity.resources.configuration.screenWidthDp * density).roundToInt()
            val fallbackH = (activity.resources.configuration.screenHeightDp * density).roundToInt()
            winW = when {
                rootView != null && rootView.width > 0 -> rootView.width
                dm.widthPixels > 0 -> dm.widthPixels
                else -> fallbackW
            }
            winH = when {
                rootView != null && rootView.height > 0 -> rootView.height
                dm.heightPixels > 0 -> dm.heightPixels
                else -> fallbackH
            }
            dispW = if (real.x > 0) real.x else maxOf(winW, dm.widthPixels, fallbackW)
            dispH = if (real.y > 0) real.y else maxOf(winH, dm.heightPixels, fallbackH)
        }

        // Prefer measured rootView when already laid out (also works cleanly under Robolectric tests!)
        if (rootView != null && rootView.width > 0 && rootView.height > 0) {
            winW = rootView.width
            winH = rootView.height
        }

        val widthDp = (winW / density).roundToInt().coerceAtLeast(200)
        val heightDp = (winH / density).roundToInt().coerceAtLeast(200)

        val widthPct = if (dispW > 0) ((winW * 100f) / dispW).roundToInt().coerceIn(10, 100) else 100
        val heightPct = if (dispH > 0) ((winH * 100f) / dispH).roundToInt().coerceIn(10, 100) else 100

        val position = if (!inMultiWindow && widthPct >= 92 && heightPct >= 90) {
            SplitPanePosition.FULLSCREEN
        } else {
            val loc = IntArray(2)
            val targetView = rootView ?: activity.window?.decorView
            if (targetView != null) {
                targetView.getLocationOnScreen(loc)
            }
            when {
                widthPct < 88 -> {
                    if (loc[0] > dispW * 0.12f) SplitPanePosition.RIGHT else SplitPanePosition.LEFT
                }
                heightPct < 88 -> {
                    if (loc[1] > dispH * 0.12f) SplitPanePosition.BOTTOM else SplitPanePosition.TOP
                }
                else -> if (inMultiWindow) SplitPanePosition.UNKNOWN else SplitPanePosition.FULLSCREEN
            }
        }

        val adjPct = if (widthPct < 92) (100 - widthPct).coerceIn(0, 90) else 0

        return WindowSplitReport(
            isInMultiWindowMode = inMultiWindow,
            windowWidthPx = winW,
            windowHeightPx = winH,
            windowWidthDp = widthDp,
            windowHeightDp = heightDp,
            displayWidthPx = dispW,
            displayHeightPx = dispH,
            yuaNavWidthPercent = widthPct,
            estimatedAdjacentPercent = adjPct,
            panePosition = position,
            canControlSystemSplitDivider = false
        )
    }

    /**
     * Launches official Google Maps navigation with safe non-duplicating split flags.
     *
     * Note on Android platform semantics (documented transparently to user):
     * - API 29-31: `FLAG_ACTIVITY_LAUNCH_ADJACENT` targets the adjacent split task once the device
     *   is in split-screen; from fullscreen, Android opens Google Maps fullscreen until split is initiated once.
     * - API 32+ (incl. Android 17 / One UI large screens): `FLAG_ACTIVITY_LAUNCH_ADJACENT` can enter
     *   split-screen automatically from fullscreen on supported launchers/OEMs, while side order and
     *   divider ratio remain controlled by the OS / One UI App Pair.
     */
    fun launchGoogleMaps(
        context: Context,
        destination: ResolvedDestination?,
        preferAdjacentSplit: Boolean,
        isCurrentlyInMultiWindow: Boolean
    ): MapsLaunchOutcome {
        val uriStr = if (destination != null) {
            GoogleMapsIntentHandoffProvider.buildNavigationUri(destination)
        } else {
            "https://www.google.com/maps/"
        }
        val uri = Uri.parse(uriStr)

        val intent = if (preferAdjacentSplit) {
            LocalMapsEmbeddingProbe.buildSplitScreenGoogleMapsIntent(uri)
        } else {
            Intent(Intent.ACTION_VIEW, uri).apply {
                setPackage(GoogleMapsIntentHandoffProvider.GOOGLE_MAPS_PACKAGE)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
        }

        val resolvable = try {
            intent.resolveActivity(context.packageManager) != null
        } catch (_: Throwable) {
            false
        }
        if (!resolvable) {
            return MapsLaunchOutcome.MAPS_NOT_INSTALLED
        }

        return try {
            context.startActivity(intent)
            when {
                !preferAdjacentSplit -> MapsLaunchOutcome.LAUNCHED_FULLSCREEN_FALLBACK
                isCurrentlyInMultiWindow -> MapsLaunchOutcome.LAUNCHED_ADJACENT_IN_SPLIT
                else -> MapsLaunchOutcome.LAUNCHED_ADJACENT_REQUESTED_FROM_FULLSCREEN
            }
        } catch (_: SecurityException) {
            MapsLaunchOutcome.FAILED_BAL_OR_SECURITY
        } catch (_: Exception) {
            MapsLaunchOutcome.FAILED_BAL_OR_SECURITY
        }
    }
}
