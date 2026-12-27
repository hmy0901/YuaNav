/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.headunit

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.util.TypedValue
import android.view.ContextThemeWrapper
import android.view.Display
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import com.yuanav.backend.GoogleMapsNotificationParser
import com.yuanav.backend.OpenHeadunitNavContract
import com.yuanav.ui.YuaNavAppearanceStore
import kotlin.math.abs

/**
 * Backup Optional Large-Font Companion Overlay Service (user-consented SYSTEM_ALERT_WINDOW).
 * NOT a substitute for same-screen integrated navigation; retained as a rock-solid backup when
 * external AA / Google Maps runs full-screen on single-window headunits.
 *
 * v0.1.0-alpha.5 Root-Cause Fixes for Tab S9 (Android 14-17) failure:
 * 1. Promotes itself to a `specialUse` Foreground Service so Android 14-17 NEVER kills or blocks
 *    the overlay service when Google Maps or Open Headunit takes foreground.
 * 2. On API 30+ creates a proper visual WindowContext (`createDisplayContext` +
 *    `createWindowContext(TYPE_APPLICATION_OVERLAY, null)`) wrapped with Material 3 theme and
 *    obtains `WindowManager` from that WindowContext (fixes non-visual Service context failures).
 * 3. Registers its OWN Open Headunit AA Channel 10 receiver + 5s staleness/permission watchdog so
 *    it updates live even while `HeadunitMainActivity` is paused/backgrounded, and clears safely
 *    on STOP, arrival, expiry, or revoked overlay permission.
 * 4. Converts position/max-width from dp to px (prevents clipping under high-DPI status bars),
 *    supports dragging, 100/125/150/200% font, 1-tap Return to YuaNav, and surfaces real errors
 *    instead of swallowing exceptions silently.
 */
class LargeFontNavigationOverlayService : Service() {
    companion object {
        private const val TAG = "YuaNavOverlay"
        private const val CHANNEL_OVERLAY = "yuanav_overlay_service"
        private const val NOTIF_OVERLAY_ID = 1004
        private const val WATCHDOG_INTERVAL_MS = 5_000L

        const val ACTION_SHOW = "com.yuanav.headunit.OVERLAY_SHOW"
        const val ACTION_HIDE = "com.yuanav.headunit.OVERLAY_HIDE"
        const val ACTION_UPDATE = "com.yuanav.headunit.OVERLAY_UPDATE"

        private val mainHandler = Handler(Looper.getMainLooper())

        @Volatile
        private var instance: LargeFontNavigationOverlayService? = null

        fun pushGuidanceUpdate(guidance: GoogleMapsNotificationParser.ParsedNotificationGuidance?) {
            mainHandler.post { instance?.renderCurrentBestGuidance(guidanceOverride = guidance) }
        }

        fun pushAaTelemetryUpdate(telemetry: OpenHeadunitNavContract.StructuredAaTelemetry?) {
            mainHandler.post { instance?.renderCurrentBestGuidance(aaOverride = telemetry) }
        }
    }

    private var windowManager: WindowManager? = null
    private var overlayView: View? = null
    private var overlayParams: WindowManager.LayoutParams? = null
    private var aaReceiver: BroadcastReceiver? = null
    private lateinit var appearanceStore: YuaNavAppearanceStore

    private val watchdogRunnable = object : Runnable {
        override fun run() {
            if (!Settings.canDrawOverlays(this@LargeFontNavigationOverlayService)) {
                Log.w(TAG, "Overlay permission revoked; removing overlay cleanly")
                removeOverlay()
                HeadunitSessionStateHolder.overlayActive = false
                stopSelf()
                return
            }
            val aa = HeadunitSessionStateHolder.latestAaTelemetry
            if (aa != null && OpenHeadunitNavContract.isStale(aa)) {
                HeadunitSessionStateHolder.latestAaTelemetry = null
            }
            val comp = HeadunitSessionStateHolder.latestCompanionGuidance
            if (comp != null && GoogleMapsNotificationParser.isStale(comp)) {
                HeadunitSessionStateHolder.latestCompanionGuidance = null
            }
            renderCurrentBestGuidance()
            mainHandler.postDelayed(this, WATCHDOG_INTERVAL_MS)
        }
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        appearanceStore = YuaNavAppearanceStore(this)
        ensureOverlayForeground()
        aaReceiver = OpenHeadunitBridge.registerTelemetryReceiver(
            context = this,
            onTelemetry = { telemetry ->
                val active = telemetry?.takeIf { !it.isStopSignal }
                HeadunitSessionStateHolder.latestAaTelemetry = active
                mainHandler.post { renderCurrentBestGuidance(aaOverride = active) }
            },
            onSessionState = { payload ->
                HeadunitSessionStateHolder.aaBridgeSessionState = payload.state
                if (payload.state.equals("disconnected", ignoreCase = true) ||
                    payload.state.equals("failed", ignoreCase = true)
                ) {
                    HeadunitSessionStateHolder.latestAaTelemetry = null
                    mainHandler.post { renderCurrentBestGuidance(aaOverride = null) }
                }
            }
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureOverlayForeground()
        when (intent?.action) {
            ACTION_HIDE -> {
                mainHandler.removeCallbacks(watchdogRunnable)
                removeOverlay()
                HeadunitSessionStateHolder.overlayActive = false
                stopSelf()
            }
            ACTION_SHOW, ACTION_UPDATE, null -> {
                if (!Settings.canDrawOverlays(this)) {
                    HeadunitSessionStateHolder.overlayActive = false
                    HeadunitSessionStateHolder.lastOverlayError = "SYSTEM_ALERT_WINDOW permission not granted"
                    stopSelf()
                    return START_NOT_STICKY
                }
                showOverlayIfNeeded()
                renderCurrentBestGuidance()
                mainHandler.removeCallbacks(watchdogRunnable)
                mainHandler.postDelayed(watchdogRunnable, WATCHDOG_INTERVAL_MS)
            }
        }
        return START_NOT_STICKY
    }

    private fun ensureOverlayForeground() {
        val lctx = appearanceStore.localizedContext(this)
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_OVERLAY,
                lctx.getString(R.string.notif_channel_overlay),
                NotificationManager.IMPORTANCE_LOW
            )
        )
        val hidePending = PendingIntent.getService(
            this,
            2004,
            Intent(this, LargeFontNavigationOverlayService::class.java).apply { action = ACTION_HIDE },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif = NotificationCompat.Builder(this, CHANNEL_OVERLAY)
            .setSmallIcon(R.drawable.ic_yuanav_launcher)
            .setContentTitle(lctx.getString(R.string.overlay_notif_title))
            .setContentText(lctx.getString(R.string.overlay_notif_body))
            .setOngoing(true)
            .addAction(0, lctx.getString(R.string.btn_toggle_overlay_off), hidePending)
            .build()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(NOTIF_OVERLAY_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIF_OVERLAY_ID, notif)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Overlay startForeground warning: ${e.message}")
        }
    }

    private fun createVisualOverlayContext(): Context {
        val base = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val dm = getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
            val defaultDisplay = dm.getDisplay(Display.DEFAULT_DISPLAY)
            if (defaultDisplay != null) {
                createDisplayContext(defaultDisplay)
                    .createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
            } else {
                this
            }
        } else {
            this
        }
        val localized = appearanceStore.localizedContext(base)
        return ContextThemeWrapper(localized, R.style.Theme_YuaNav_Headunit)
    }

    private fun dpToPx(dp: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp, resources.displayMetrics).toInt()

    private fun showOverlayIfNeeded() {
        if (overlayView != null) return
        val themedCtx = createVisualOverlayContext()
        val wm = themedCtx.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
            ?: (getSystemService(Context.WINDOW_SERVICE) as WindowManager)
        windowManager = wm

        val view = LayoutInflater.from(themedCtx).inflate(R.layout.overlay_large_font_guidance, null)
        view.findViewById<View>(R.id.btnCloseOverlay).setOnClickListener {
            mainHandler.removeCallbacks(watchdogRunnable)
            removeOverlay()
            HeadunitSessionStateHolder.overlayActive = false
            stopSelf()
        }
        view.findViewById<View>(R.id.btnOverlayReturn).setOnClickListener {
            val returnIntent = Intent(this, HeadunitMainActivity::class.java).apply {
                action = HeadunitLinkReceiverService.ACTION_RETURN_HOME
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            try {
                startActivity(returnIntent)
            } catch (e: Exception) {
                Log.w(TAG, "Overlay return startActivity failed: ${e.message}")
            }
        }

        val maxCardWidthPx = minOf(dpToPx(360f), (resources.displayMetrics.widthPixels * 0.86f).toInt())
        val params = WindowManager.LayoutParams(
            maxCardWidthPx,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = dpToPx(14f)
            y = dpToPx(42f) // Clears status bar across 160-560 dpi screens
        }

        attachDragSupport(view, params, wm)

        try {
            wm.addView(view, params)
            overlayView = view
            overlayParams = params
            HeadunitSessionStateHolder.overlayActive = true
            HeadunitSessionStateHolder.lastOverlayError = null
            Log.i(TAG, "Large-font companion overlay attached cleanly")
        } catch (e: Exception) {
            val err = "${e.javaClass.simpleName}: ${e.message}"
            Log.e(TAG, "Failed to attach large-font overlay: $err", e)
            HeadunitSessionStateHolder.overlayActive = false
            HeadunitSessionStateHolder.lastOverlayError = err
            Toast.makeText(themedCtx, themedCtx.getString(R.string.msg_overlay_failed_fmt, err), Toast.LENGTH_LONG).show()
            stopSelf()
        }
    }

    private fun attachDragSupport(view: View, params: WindowManager.LayoutParams, wm: WindowManager) {
        var initX = 0
        var initY = 0
        var downX = 0f
        var downY = 0f
        var dragging = false
        val slop = dpToPx(6f)
        view.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initX = params.x
                    initY = params.y
                    downX = event.rawX
                    downY = event.rawY
                    dragging = false
                    false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (downX - event.rawX).toInt() // Gravity.END -> drag left increases x
                    val dy = (event.rawY - downY).toInt()
                    if (abs(dx) > slop || abs(dy) > slop) dragging = true
                    if (dragging) {
                        params.x = (initX + dx).coerceAtLeast(0)
                        params.y = (initY + dy).coerceAtLeast(dpToPx(24f))
                        runCatching { wm.updateViewLayout(view, params) }
                        true
                    } else false
                }
                else -> dragging
            }
        }
    }

    private fun renderCurrentBestGuidance(
        aaOverride: OpenHeadunitNavContract.StructuredAaTelemetry? = HeadunitSessionStateHolder.latestAaTelemetry,
        guidanceOverride: GoogleMapsNotificationParser.ParsedNotificationGuidance? = HeadunitSessionStateHolder.latestCompanionGuidance
    ) {
        val root = overlayView ?: return
        val lctx = appearanceStore.localizedContext(this)
        val scale = appearanceStore.headunitPanelFontScale.multiplier.coerceAtMost(1.85f)

        val tvBadge = root.findViewById<TextView>(R.id.tvOverlayModeBadge)
        val tvDistance = root.findViewById<TextView>(R.id.tvOverlayDistance)
        val tvRoad = root.findViewById<TextView>(R.id.tvOverlayRoad)
        val tvMeta = root.findViewById<TextView>(R.id.tvOverlayMeta)

        tvDistance.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f * scale)
        tvRoad.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f * scale)
        tvMeta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f * scale.coerceAtMost(1.4f))

        val freshAa = aaOverride?.takeIf { !OpenHeadunitNavContract.isStale(it) }
        if (freshAa != null) {
            tvBadge.text = lctx.getString(R.string.telemetry_source_aa)
            tvDistance.text = freshAa.distanceMeters?.let { formatMeters(it, lctx) }
                ?: lctx.getString(R.string.value_unknown)
            tvRoad.text = freshAa.nextRoad ?: freshAa.actionText ?: lctx.getString(R.string.value_unknown)
            val metaParts = listOfNotNull(
                freshAa.estimatedArrivalText?.let { "ETA $it" },
                freshAa.remainingDistanceMeters?.let { formatMeters(it, lctx) },
                freshAa.currentRoad
            )
            tvMeta.text = metaParts.joinToString(" · ").ifBlank { lctx.getString(R.string.value_unknown) }
            return
        }

        val isFreshNotif = guidanceOverride != null && !GoogleMapsNotificationParser.isStale(guidanceOverride)
        if (isFreshNotif) {
            tvBadge.text = lctx.getString(R.string.telemetry_source_notif)
            tvDistance.text = guidanceOverride.distanceMeters?.let { formatMeters(it, lctx) }
                ?: lctx.getString(R.string.value_unknown)
            tvRoad.text = guidanceOverride.nextRoadOrTitle ?: guidanceOverride.rawTitle ?: lctx.getString(R.string.value_unknown)
            tvMeta.text = guidanceOverride.rawSubText ?: lctx.getString(R.string.companion_waiting_meta)
        } else {
            tvBadge.text = lctx.getString(R.string.mode_companion_short)
            tvDistance.text = lctx.getString(R.string.value_unknown)
            tvRoad.text = lctx.getString(R.string.companion_waiting_short)
            tvMeta.text = lctx.getString(R.string.companion_stale_note)
        }
    }

    private fun formatMeters(m: Int, lctx: Context): String = when {
        m >= 1000 -> String.format("%.1f %s", m / 1000.0, lctx.getString(R.string.unit_km))
        else -> "$m ${lctx.getString(R.string.unit_m)}"
    }

    private fun removeOverlay() {
        val v = overlayView ?: return
        overlayView = null
        overlayParams = null
        try {
            windowManager?.removeViewImmediate(v)
        } catch (_: Exception) {
            runCatching { windowManager?.removeView(v) }
        }
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(watchdogRunnable)
        aaReceiver?.let { runCatching { unregisterReceiver(it) } }
        aaReceiver = null
        removeOverlay()
        HeadunitSessionStateHolder.overlayActive = false
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
