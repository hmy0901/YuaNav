/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.headunit

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Point
import android.net.Uri
import android.os.Build
import android.util.DisplayMetrics
import android.util.Log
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

/**
 * 真實視窗／螢幕量測快照（v0.1.0-alpha.7 補齊平台邊界註解）。
 *
 * 平台邊界（透明公開說明，避免被誤讀為 100% 保證）：
 * - [isInMultiWindowMode]：量測「當下」的平台多視窗狀態。於轉場、動畫或縮放過程中，
 *   此值可能落後於實際可見狀態（例如 Activity 已 paused 但仍滯留在分割對中），
 *   因此**不等於** 100% 保證目前畫面可見或確實處於分割模式。
 * - [canControlSystemSplitDivider]：Android 公開 SDK 未提供允許第三方 App 查詢或
 *   移動系統分割分隔線（divider）的 API——divider 由 OS／launcher 與 OEM App Pair 控制。
 *   此欄位依平台設計恆為 `false`，並非量測失敗或功能缺陷。
 */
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

/**
 * 原版 Google Maps 啟動結果分類。
 *
 * v0.1.0-alpha.7 細化（**未新增列舉值**，理由如下）：
 * - [FAILED_BAL_OR_SECURITY]：平台背景活動啟動（BAL）限制或安全原則拋出的 [SecurityException]。
 * - [MAPS_NOT_INSTALLED]：resolve 階段無可解析的 Maps Activity，或 start 階段拋出
 *   [ActivityNotFoundException]（Maps 於 resolve 與 start 之間被解除安裝、或套件可見性突發失效）
 *   ——本質等同「未安裝」，不再誤標為 BAL。
 * - 其他未預期例外：以 `Log.e` 完整記錄後仍映射至 [FAILED_BAL_OR_SECURITY]（最接近的既有分類）。
 *   不新增 `FAILED_UNKNOWN_ERROR` 的原因：[HeadunitMainActivity] 對本列舉有兩處 exhaustive `when`，
 *   新增值會直接破壞其編譯，而該檔不在本次改善任務的檔案所有權範圍內；例外細節完整保留於 logcat，
 *   避免「所有失敗都無法區分」。
 */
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

    private const val TAG = "WindowMetricsSplit"

    fun measure(activity: Activity, rootView: View? = null): WindowSplitReport {
        val density = activity.resources.displayMetrics.density.coerceAtLeast(0.75f)
        // 平台邊界：此值為量測當下的多視窗狀態，轉場／縮放期間可能落後實際可見狀態，
        // 不等於 100% 保證目前可見（詳見 WindowSplitReport KDoc）。
        val inMultiWindow = activity.isInMultiWindowMode

        var winW: Int
        var winH: Int
        var dispW: Int
        var dispH: Int

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // API 30+：官方 WindowMetrics API。currentWindowMetrics 反映呼叫當下的視窗邊界，
            // 轉場動畫期間可能尚未收斂至最終可見邊界。
            val wm = activity.windowManager
            val cur = wm.currentWindowMetrics.bounds
            val max = wm.maximumWindowMetrics.bounds
            winW = cur.width()
            winH = cur.height()
            dispW = max.width().coerceAtLeast(winW)
            dispH = max.height().coerceAtLeast(winH)
        } else {
            // API 29 fallback（v0.1.0-alpha.7 補齊分層說明與健壯性）：WindowMetrics 不可用，
            // 依序分層使用三種公開資料來源——三者均非 100% 精確，取最先可用且最貼近實測者：
            // 1. rootView（若已 layout）：實際視窗尺寸，最精確；
            // 2. defaultDisplay.getMetrics()/getRealSize()：已 deprecated 但為 API 29 僅有公開量測
            //    （getRealSize 含系統裝飾、getMetrics 在某些裝置可能略小）；
            // 3. configuration.screenWidthDp/HeightDp × density：視窗尚未 layout 時的最後防線估計值。
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION")
            activity.windowManager.defaultDisplay?.getMetrics(dm)
            val real = Point()
            @Suppress("DEPRECATION")
            activity.windowManager.defaultDisplay?.getRealSize(real)
            val fallbackW = (activity.resources.configuration.screenWidthDp * density).roundToInt().coerceAtLeast(1)
            val fallbackH = (activity.resources.configuration.screenHeightDp * density).roundToInt().coerceAtLeast(1)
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
            // 螢幕尺寸優先取 real（含系統裝飾）；失效時取各來源最大值，避免低估螢幕導致百分比失真
            dispW = if (real.x > 0) real.x else maxOf(winW, dm.widthPixels, fallbackW)
            dispH = if (real.y > 0) real.y else maxOf(winH, dm.heightPixels, fallbackH)
        }

        // Prefer measured rootView when already laid out (also works cleanly under Robolectric tests!)
        if (rootView != null && rootView.width > 0 && rootView.height > 0) {
            winW = rootView.width
            winH = rootView.height
        }
        // 健壯性守衛：杜絕 0／負值流入下游 dp 與百分比計算（API 29 fallback 尤為重要）
        winW = winW.coerceAtLeast(1)
        winH = winH.coerceAtLeast(1)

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
            // 平台邊界：公開 SDK 無法查詢／移動系統分割 divider，依設計恆為 false（見 KDoc）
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
     *
     * 錯誤分類（v0.1.0-alpha.7 細化，詳見 [MapsLaunchOutcome] KDoc）：
     * `SecurityException` → [MapsLaunchOutcome.FAILED_BAL_OR_SECURITY]；
     * `ActivityNotFoundException` → [MapsLaunchOutcome.MAPS_NOT_INSTALLED]；
     * 其他未預期例外經 `Log.e` 完整記錄後映射至 [MapsLaunchOutcome.FAILED_BAL_OR_SECURITY]。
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

        return launchAndClassify(
            preferAdjacentSplit = preferAdjacentSplit,
            isCurrentlyInMultiWindow = isCurrentlyInMultiWindow,
            isResolvable = { intent.resolveActivity(context.packageManager) != null },
            startAction = { context.startActivity(intent) }
        )
    }

    /**
     * 「resolve → start」序列的純分類 seam（internal，僅供單元測試）：讓 [MapsLaunchOutcome] 的
     * 錯誤分類可在純 JVM／Robolectric 環境下驗證，而無須安裝真實 Google Maps。
     *  production 入口為 [launchGoogleMaps]，兩者的分類行為完全一致。
     */
    internal fun launchAndClassify(
        preferAdjacentSplit: Boolean,
        isCurrentlyInMultiWindow: Boolean,
        isResolvable: () -> Boolean,
        startAction: () -> Unit
    ): MapsLaunchOutcome {
        val resolvable = try {
            isResolvable()
        } catch (_: Throwable) {
            false
        }
        if (!resolvable) {
            return MapsLaunchOutcome.MAPS_NOT_INSTALLED
        }

        return try {
            startAction()
            when {
                !preferAdjacentSplit -> MapsLaunchOutcome.LAUNCHED_FULLSCREEN_FALLBACK
                isCurrentlyInMultiWindow -> MapsLaunchOutcome.LAUNCHED_ADJACENT_IN_SPLIT
                else -> MapsLaunchOutcome.LAUNCHED_ADJACENT_REQUESTED_FROM_FULLSCREEN
            }
        } catch (e: SecurityException) {
            // 平台 BAL（Background Activity Launch）限制或安全原則攔截——唯一映射至此分類的受檢例外
            Log.w(TAG, "Google Maps launch blocked by security policy / BAL restriction", e)
            MapsLaunchOutcome.FAILED_BAL_OR_SECURITY
        } catch (e: ActivityNotFoundException) {
            // resolve 通過但啟動時已無接收 Activity（Maps 於 resolve 與 start 之間被解除安裝、
            // 或套件可見性突發失效）——本質等同「未安裝」，不應誤標為 BAL 安全攔截
            Log.w(TAG, "Google Maps activity vanished at launch time; treating as not installed", e)
            MapsLaunchOutcome.MAPS_NOT_INSTALLED
        } catch (e: Exception) {
            // 未預期例外（例如 OEM 自訂 ROM 拋出的 RuntimeException）：因 HeadunitMainActivity 對
            // MapsLaunchOutcome 有 exhaustive when（新增列舉值會破壞其編譯，且該檔不在本次任務
            // 檔案所有權範圍內），此處映射至最接近的既有分類 FAILED_BAL_OR_SECURITY，
            // 但完整記錄例外類型與堆疊，保留除錯可區分性。
            Log.e(TAG, "Unexpected error while launching Google Maps", e)
            MapsLaunchOutcome.FAILED_BAL_OR_SECURITY
        }
    }
}
