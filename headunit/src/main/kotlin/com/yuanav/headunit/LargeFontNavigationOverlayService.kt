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
import android.os.SystemClock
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
import com.yuanav.navigation.FusedGuidanceState
import com.yuanav.navigation.GuidanceSourceKind
import com.yuanav.navigation.ManeuverDistanceBasis
import com.yuanav.navigation.ManeuverType
import com.yuanav.ui.FollowTurnDisplayLimit
import com.yuanav.ui.YuaNavAppearanceStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

/**
 * Backup Optional Large-Font Companion Overlay Service (user-consented SYSTEM_ALERT_WINDOW).
 * NOT a substitute for native Google Maps split-screen; retained as a reliable backup when a device
 * does not support multi-window or when Google Maps runs fullscreen.
 *
 * v0.1.0-alpha.7 upgrades:
 * - Renders STRICTLY from authoritative [FusedGuidanceState] (ZERO legacy raw snapshot fallbacks that
 *   could bypass reroute clearing, conflict suppression, or turn-limit settings).
 * - Respects [FollowTurnDisplayLimit] (hides 2nd turn when limit is ONE).
 * - Avoids duplicating AA broadcast ingestion when `HeadunitMainActivity` already owns the AA receiver.
 * - Tags user-tapped return button with manual-user flag & active session generation.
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

        fun pushFusedGuidance(fused: FusedGuidanceState?) {
            mainHandler.post { instance?.renderFusedGuidanceNow(fused ?: HeadunitSessionStateHolder.evaluateFreshGuidance()) }
        }

        // Legacy entry points routed strictly through authoritative FusedGuidanceState (no raw snapshot replay!)
        fun pushGuidanceUpdate(@Suppress("UNUSED_PARAMETER") guidance: GoogleMapsNotificationParser.ParsedNotificationGuidance?) {
            mainHandler.post { instance?.renderFusedGuidanceNow(HeadunitSessionStateHolder.evaluateFreshGuidance()) }
        }

        fun pushAaTelemetryUpdate(@Suppress("UNUSED_PARAMETER") telemetry: OpenHeadunitNavContract.StructuredAaTelemetry?) {
            mainHandler.post { instance?.renderFusedGuidanceNow(HeadunitSessionStateHolder.evaluateFreshGuidance()) }
        }
    }

    private var windowManager: WindowManager? = null
    private var overlayView: View? = null
    private var overlayParams: WindowManager.LayoutParams? = null
    private var aaReceiver: BroadcastReceiver? = null
    private lateinit var appearanceStore: YuaNavAppearanceStore
    private val etaFormatter = SimpleDateFormat("HH:mm", Locale.getDefault())

    private val watchdogRunnable = object : Runnable {
        override fun run() {
            if (!Settings.canDrawOverlays(this@LargeFontNavigationOverlayService)) {
                Log.w(TAG, "Overlay permission revoked; removing overlay cleanly")
                removeOverlay()
                HeadunitSessionStateHolder.overlayActive = false
                stopSelf()
                return
            }
            val evaluated = HeadunitSessionStateHolder.evaluateFreshGuidance()
            renderFusedGuidanceNow(evaluated)
            mainHandler.postDelayed(this, WATCHDOG_INTERVAL_MS)
        }
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        appearanceStore = YuaNavAppearanceStore(this)
        ensureOverlayForeground()
        // Register passive AA listener ONLY if user selected experimental AA mode AND MainActivity doesn't own it
        if (!HeadunitSessionStateHolder.isAaReceiverOwnedByMainActivity &&
            (appearanceStore.defaultNavigationModeName == "AA_SELF_MODE" ||
                HeadunitSessionStateHolder.displayMode == HeadunitDisplayMode.ANDROID_AUTO_SELF_MODE)
        ) {
            aaReceiver = OpenHeadunitBridge.registerTelemetryReceiver(
                context = this,
                onTelemetry = { telemetry ->
                    if (HeadunitSessionStateHolder.isAaReceiverOwnedByMainActivity) return@registerTelemetryReceiver
                    if (HeadunitSessionStateHolder.displayMode != HeadunitDisplayMode.ANDROID_AUTO_SELF_MODE &&
                        appearanceStore.defaultNavigationModeName != "AA_SELF_MODE"
                    ) return@registerTelemetryReceiver
                    val token = HeadunitSessionStateHolder.captureSessionToken()
                    if (!token.accepting) return@registerTelemetryReceiver

                    val active = telemetry?.takeIf { !it.isStopSignal }
                    HeadunitSessionStateHolder.latestAaTelemetry = active
                    if (telemetry != null) {
                        val obs = OpenHeadunitNavContract.toGuidanceObservation(
                            telemetry = telemetry,
                            sessionId = token.sessionId,
                            observedMonotonicMs = SystemClock.elapsedRealtime()
                        )
                        HeadunitSessionStateHolder.ingestGuidanceObservation(obs, capturedToken = token)
                    }
                },
                onSessionState = { payload ->
                    if (HeadunitSessionStateHolder.isAaReceiverOwnedByMainActivity) return@registerTelemetryReceiver
                    HeadunitSessionStateHolder.aaBridgeSessionState = payload.state
                    if (payload.state.equals("disconnected", ignoreCase = true) ||
                        payload.state.equals("failed", ignoreCase = true)
                    ) {
                        HeadunitSessionStateHolder.onDataSourceDisconnected(GuidanceSourceKind.ANDROID_AUTO_CHANNEL_10)
                    }
                }
            )
        }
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
                renderFusedGuidanceNow(HeadunitSessionStateHolder.evaluateFreshGuidance())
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
                putExtra(HeadunitMainActivity.EXTRA_RETURN_MANUAL_USER, true)
                putExtra(
                    HeadunitMainActivity.EXTRA_RETURN_GENERATION,
                    HeadunitSessionStateHolder.coordinator.snapshot().sessionGeneration
                )
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            try {
                startActivity(returnIntent)
            } catch (e: Exception) {
                Log.w(TAG, "Overlay return startActivity failed: ${e.message}")
            }
        }

        val maxCardWidthPx = minOf(dpToPx(340f), (resources.displayMetrics.widthPixels * 0.42f).toInt().coerceAtLeast(dpToPx(240f)))
        val params = WindowManager.LayoutParams(
            maxCardWidthPx,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = dpToPx(12f)
            y = dpToPx(44f)
        }

        attachDragSupport(view, params, wm)

        try {
            wm.addView(view, params)
            overlayView = view
            overlayParams = params
            HeadunitSessionStateHolder.overlayActive = true
            HeadunitSessionStateHolder.lastOverlayError = null
            Log.i(TAG, "Large-font backup overlay attached cleanly")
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
                    val dx = (downX - event.rawX).toInt()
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

    private fun renderFusedGuidanceNow(fused: FusedGuidanceState?) {
        val root = overlayView ?: return
        val lctx = appearanceStore.localizedContext(this)
        val scale = appearanceStore.headunitPanelFontScale.multiplier.coerceAtMost(1.75f)
        val turnLimit = appearanceStore.followTurnDisplayLimit

        val tvBadge = root.findViewById<TextView>(R.id.tvOverlayModeBadge)
        val ivArrow = root.findViewById<ManeuverArrowView?>(R.id.ivOverlayArrow)
        val tvDistance = root.findViewById<TextView>(R.id.tvOverlayDistance)
        val tvRoad = root.findViewById<TextView>(R.id.tvOverlayRoad)
        val tvNextStep = root.findViewById<TextView?>(R.id.tvOverlayNextStep)
        val tvMeta = root.findViewById<TextView>(R.id.tvOverlayMeta)

        tvDistance.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f * scale)
        tvRoad.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f * scale)
        tvMeta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f * scale.coerceAtMost(1.35f))

        // Strictly read authoritative FusedGuidanceState (NO legacy raw snapshot fallback!)
        if (fused != null && (fused.isRerouting || (fused.primarySource != null && fused.firstManeuver != null))) {
            tvBadge.text = when (fused.primarySource) {
                GuidanceSourceKind.GOOGLE_MAPS_NOTIFICATION -> lctx.getString(R.string.telemetry_source_notif)
                GuidanceSourceKind.GOOGLE_MAPS_ACCESSIBILITY -> lctx.getString(R.string.telemetry_source_a11y)
                GuidanceSourceKind.ANDROID_AUTO_CHANNEL_10 -> lctx.getString(R.string.telemetry_source_aa)
                else -> lctx.getString(R.string.mode_companion_short)
            }
            if (fused.isRerouting) {
                ivArrow?.maneuver = ManeuverType.UNKNOWN
                tvDistance.text = lctx.getString(R.string.state_rerouting_short)
                tvRoad.text = lctx.getString(R.string.state_rerouting_body)
                tvNextStep?.visibility = View.GONE
                tvMeta.text = lctx.getString(R.string.companion_waiting_meta)
                return
            }
            val first = fused.firstManeuver
            if (first != null) {
                ivArrow?.maneuver = first.maneuver
                tvDistance.text = first.distanceMeters?.let { formatMeters(it, lctx) }
                    ?: lctx.getString(R.string.value_unknown)
                tvRoad.text = first.roadName ?: first.instructionText ?: lctx.getString(R.string.value_unknown)

                val second = fused.secondManeuver
                if (turnLimit != FollowTurnDisplayLimit.ONE &&
                    second != null &&
                    (!second.roadName.isNullOrBlank() || second.maneuver != ManeuverType.UNKNOWN)
                ) {
                    tvNextStep?.visibility = View.VISIBLE
                    val distPart = second.distanceMeters?.let { m ->
                        val basis = if (second.distanceBasis == ManeuverDistanceBasis.FROM_PREVIOUS_TURN) {
                            lctx.getString(R.string.basis_from_next_turn)
                        } else ""
                        "$basis ${formatMeters(m, lctx)}".trim()
                    }
                    tvNextStep?.text = listOfNotNull(
                        lctx.getString(R.string.label_then_prefix),
                        distPart,
                        second.roadName ?: second.instructionText
                    ).joinToString(" ")
                } else {
                    tvNextStep?.visibility = View.GONE
                }

                val etaDisplay = fused.etaText?.value
                    ?: fused.etaEpochMs?.value?.let { etaFormatter.format(Date(it)) }
                val metaParts = listOfNotNull(
                    etaDisplay?.let { "ETA $it" },
                    fused.remainingDistanceMeters?.value?.let { formatMeters(it, lctx) },
                    fused.remainingDurationSeconds?.value?.let { "${(it / 60).coerceAtLeast(1)} ${lctx.getString(R.string.unit_min)}" },
                    fused.currentRoad?.value
                )
                tvMeta.text = metaParts.joinToString(" · ").ifBlank { lctx.getString(R.string.companion_waiting_meta) }
                return
            }
        }

        // Waiting / Cleared / Conflicted without verified turn
        tvBadge.text = lctx.getString(R.string.mode_companion_short)
        ivArrow?.maneuver = ManeuverType.UNKNOWN
        tvDistance.text = lctx.getString(R.string.value_unknown)
        tvRoad.text = lctx.getString(R.string.companion_waiting_short)
        tvNextStep?.visibility = View.GONE
        tvMeta.text = lctx.getString(R.string.companion_stale_note)
    }

    private fun formatMeters(m: Int, lctx: Context): String = when {
        m >= 1000 -> String.format(Locale.US, "%.1f %s", m / 1000.0, lctx.getString(R.string.unit_km))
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
