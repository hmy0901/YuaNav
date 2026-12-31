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
import android.content.res.Configuration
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
import androidx.core.view.isVisible
import com.yuanav.backend.GoogleMapsNotificationParser
import com.yuanav.backend.OpenHeadunitNavContract
import com.yuanav.navigation.FusedGuidanceState
import com.yuanav.navigation.GuidanceSourceKind
import com.yuanav.navigation.ManeuverDistanceBasis
import com.yuanav.navigation.ManeuverType
import com.yuanav.navigation.NavigationCoordinator
import com.yuanav.ui.AppThemeOption
import com.yuanav.ui.YuaNavAppearanceStore
import java.text.SimpleDateFormat
import java.util.Locale
import kotlin.math.abs

/** Floating native guidance for fullscreen Maps and other layouts. */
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

        fun pushFusedGuidance(@Suppress("UNUSED_PARAMETER") fused: FusedGuidanceState?) {
            // Always evaluate the authoritative current state on the main thread so queued stale snapshots
            // can never overwrite a newer navigation state (P2-8).
            mainHandler.post { instance?.renderFusedGuidanceNow(HeadunitSessionStateHolder.evaluateFreshGuidance()) }
        }

        // Legacy entry points routed strictly through authoritative FusedGuidanceState (no raw snapshot replay!)
        fun pushGuidanceUpdate(@Suppress("UNUSED_PARAMETER") guidance: GoogleMapsNotificationParser.ParsedNotificationGuidance?) {
            mainHandler.post { instance?.renderFusedGuidanceNow(HeadunitSessionStateHolder.evaluateFreshGuidance()) }
        }

        fun pushAaTelemetryUpdate(@Suppress("UNUSED_PARAMETER") telemetry: OpenHeadunitNavContract.StructuredAaTelemetry?) {
            mainHandler.post { instance?.renderFusedGuidanceNow(HeadunitSessionStateHolder.evaluateFreshGuidance()) }
        }
    }

    private var overlayTheme: AppThemeOption? = null
    private var lastDiagnosticDisplay: Triple<Boolean, Boolean, String>? = null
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
            if (overlayTheme != appearanceStore.theme) recreateVisualOverlay()
            val evaluated = HeadunitSessionStateHolder.evaluateFreshGuidance()
            renderFusedGuidanceNow(evaluated)
            mainHandler.postDelayed(this, WATCHDOG_INTERVAL_MS)
        }
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        appearanceStore = YuaNavAppearanceStore(this)
        appearanceStore.runAlpha6UpgradeMigrationIfNeeded()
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
        return ContextThemeWrapper(localized, R.style.Theme_YuaNav_Headunit).apply {
            val nightMode = when (appearanceStore.theme) {
                AppThemeOption.FOLLOW_SYSTEM -> null
                AppThemeOption.LIGHT -> Configuration.UI_MODE_NIGHT_NO
                AppThemeOption.DARK -> Configuration.UI_MODE_NIGHT_YES
            }
            if (nightMode != null) {
                val config = Configuration(localized.resources.configuration)
                config.uiMode = (config.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or nightMode
                applyOverrideConfiguration(config)
            }
        }
    }

    private fun dpToPx(dp: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp, resources.displayMetrics).toInt()

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        recreateVisualOverlay()
        renderFusedGuidanceNow(HeadunitSessionStateHolder.evaluateFreshGuidance())
    }

    private fun recreateVisualOverlay() {
        if (overlayView != null && Settings.canDrawOverlays(this)) {
            removeOverlay()
            showOverlayIfNeeded()
        }
    }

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

        val availableWidth = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            wm.currentWindowMetrics.bounds.width()
        } else {
            themedCtx.resources.displayMetrics.widthPixels
        }
        val maxCardWidthPx = (availableWidth * 0.42f).toInt().coerceIn(dpToPx(240f), dpToPx(420f))
            .coerceAtMost((availableWidth - dpToPx(24f)).coerceAtLeast(dpToPx(48f)))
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
            overlayTheme = appearanceStore.theme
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
        val context = root.context
        val scale = appearanceStore.headunitPanelFontScale.multiplier
        val display = fused.toGuidanceDisplay(
            etaFormatter, HeadunitSessionStateHolder.coordinator.snapshot().state == NavigationCoordinator.State.ARRIVED
        )
        val badge = root.findViewById<TextView>(R.id.tvOverlayModeBadge)
        val arrow = root.findViewById<ManeuverArrowView>(R.id.ivOverlayArrow)
        val direction = root.findViewById<TextView>(R.id.tvOverlayDirection)
        val distance = root.findViewById<HeadunitFittingTextView>(R.id.tvOverlayDistance)
        val road = root.findViewById<HeadunitFittingTextView>(R.id.tvOverlayRoad)
        val next = root.findViewById<TextView>(R.id.tvOverlayNextStep)
        val eta = root.findViewById<TextView>(R.id.tvOverlayEta)
        val meta = root.findViewById<TextView>(R.id.tvOverlayMeta)

        val source = when (fused?.primarySource) {
            GuidanceSourceKind.GOOGLE_MAPS_NOTIFICATION -> R.string.telemetry_source_notif
            GuidanceSourceKind.ANDROID_AUTO_CHANNEL_10 -> R.string.telemetry_source_aa
            else -> null
        }
        val largeText = scale * context.resources.configuration.fontScale >= 1.5f
        badge.text = source?.let(context::getString)
        badge.isVisible = display.first != null && !largeText && source != null

        arrow.maneuver = display.maneuver ?: ManeuverType.UNKNOWN
        arrow.isVisible = display.maneuver != null
        direction.text = display.maneuver?.displayDirection(context, display.first?.roundaboutExitNumber)
        direction.isVisible = !direction.text.isNullOrBlank()
        distance.setPreferredSizeSp(26f * scale)
        distance.text = display.distanceMeters?.let { formatMeters(it, context) }
        distance.isVisible = !distance.text.isNullOrBlank()
        road.text = display.message?.let(context::getString) ?: display.road
            ?: if (display.waiting) context.getString(R.string.companion_waiting_short) else null
        road.isVisible = !road.text.isNullOrBlank()
        road.maxLines = if (display.road == null) Int.MAX_VALUE else 2
        road.setPreferredSizeSp(17f * scale)

        val second = fused?.secondManeuver?.takeIf {
            display.first != null && !largeText && appearanceStore.followTurnDisplayLimit.maxManeuvers >= 2 &&
                it.isDisplayable()
        }
        next.text = second?.let { step ->
            val distanceLabel = step.distanceMeters?.let { meters ->
                val basis = when (step.distanceBasis) {
                    ManeuverDistanceBasis.FROM_PREVIOUS_TURN -> R.string.basis_from_next_turn
                    ManeuverDistanceBasis.FROM_CURRENT_POSITION -> R.string.basis_from_vehicle
                    ManeuverDistanceBasis.UNKNOWN -> null
                }
                basis?.let { "${context.getString(it)} ${formatMeters(meters, context)}" }
            }
            listOfNotNull(
                context.getString(R.string.label_then_prefix),
                step.maneuver.displayDirection(context, step.roundaboutExitNumber),
                step.displayRoad(), distanceLabel
            ).joinToString(" · ")
        }
        next.isVisible = second != null
        eta.text = display.eta?.let { context.getString(R.string.guidance_eta_value, it) }
        eta.isVisible = display.eta != null
        eta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 23f * scale)
        meta.text = listOfNotNull(
            display.remainingSeconds?.let { "${(it / 60).coerceAtLeast(1)} ${context.getString(R.string.unit_min)}" },
            display.remainingMeters?.let { formatMeters(it, context) }
        ).joinToString(" · ")
        meta.isVisible = !meta.text.isNullOrBlank()
        meta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f * scale)

        if (NotificationDiagnosticsStore.isEnabled() &&
            HeadunitSessionStateHolder.displayMode == HeadunitDisplayMode.COMPANION_SPLIT_OR_ASSIST
        ) {
            val diagnostic = Triple(eta.isVisible, arrow.isVisible && arrow.maneuver != ManeuverType.ARRIVE, display.messageCode)
            if (lastDiagnosticDisplay != diagnostic) {
                lastDiagnosticDisplay = diagnostic
                root.post {
                    if (overlayView === root && root.isShown && lastDiagnosticDisplay == diagnostic) {
                        NotificationDiagnosticsStore.recordDisplayState(
                            diagnostic.first && eta.isShown, diagnostic.second && arrow.isShown, diagnostic.third
                        )
                    }
                }
            }
        } else {
            lastDiagnosticDisplay = null
        }
    }

    private fun formatMeters(m: Int, lctx: Context): String = when {
        m >= 1000 -> String.format(Locale.US, "%.1f %s", m / 1000.0, lctx.getString(R.string.unit_km))
        else -> "$m ${lctx.getString(R.string.unit_m)}"
    }

    private fun removeOverlay() {
        val v = overlayView ?: return
        overlayView = null
        lastDiagnosticDisplay = null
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
