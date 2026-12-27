/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.headunit

import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import com.yuanav.backend.GoogleMapsNotificationParser
import com.yuanav.backend.OpenHeadunitNavContract
import com.yuanav.ui.YuaNavAppearanceStore

/**
 * Backup A4 Optional Legal Companion Overlay Service (user-consented SYSTEM_ALERT_WINDOW).
 *
 * v0.1.0-alpha.4 reliability fixes (not primary navigation line; retained as clean backup):
 * - Uses Material 3 ContextThemeWrapper so MaterialCardView/MaterialButton inflate reliably from a Service.
 * - Dispatches UI updates onto Main Looper (fixes CalledFromWrongThreadException from binder callbacks).
 * - Prefers real structured AA Channel 10 telemetry when fresh, falling back to Google Maps notification
 *   companion, and clears stale data cleanly without fabricating missing fields.
 */
class LargeFontNavigationOverlayService : Service() {
    companion object {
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
    private lateinit var appearanceStore: YuaNavAppearanceStore

    override fun onCreate() {
        super.onCreate()
        instance = this
        appearanceStore = YuaNavAppearanceStore(this)
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_HIDE -> {
                removeOverlay()
                HeadunitSessionStateHolder.overlayActive = false
                stopSelf()
            }
            ACTION_SHOW, ACTION_UPDATE -> {
                if (!Settings.canDrawOverlays(this)) {
                    HeadunitSessionStateHolder.overlayActive = false
                    stopSelf()
                    return START_NOT_STICKY
                }
                showOverlayIfNeeded()
                renderCurrentBestGuidance()
            }
        }
        return START_NOT_STICKY
    }

    private fun showOverlayIfNeeded() {
        if (overlayView != null) return
        val lctx = appearanceStore.localizedContext(this)
        val themedCtx = ContextThemeWrapper(lctx, R.style.Theme_YuaNav_Headunit)
        val view = LayoutInflater.from(themedCtx).inflate(R.layout.overlay_large_font_guidance, null)
        view.findViewById<View>(R.id.btnCloseOverlay).setOnClickListener {
            removeOverlay()
            HeadunitSessionStateHolder.overlayActive = false
            stopSelf()
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = 20
            y = 72
        }
        try {
            windowManager?.addView(view, params)
            overlayView = view
            HeadunitSessionStateHolder.overlayActive = true
        } catch (_: Exception) {
            HeadunitSessionStateHolder.overlayActive = false
        }
    }

    private fun renderCurrentBestGuidance(
        aaOverride: OpenHeadunitNavContract.StructuredAaTelemetry? = HeadunitSessionStateHolder.latestAaTelemetry,
        guidanceOverride: GoogleMapsNotificationParser.ParsedNotificationGuidance? = HeadunitSessionStateHolder.latestCompanionGuidance
    ) {
        val root = overlayView ?: return
        val lctx = appearanceStore.localizedContext(this)
        val scale = appearanceStore.headunitPanelFontScale.multiplier

        val tvBadge = root.findViewById<TextView>(R.id.tvOverlayModeBadge)
        val tvDistance = root.findViewById<TextView>(R.id.tvOverlayDistance)
        val tvRoad = root.findViewById<TextView>(R.id.tvOverlayRoad)
        val tvMeta = root.findViewById<TextView>(R.id.tvOverlayMeta)

        tvDistance.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f * scale)
        tvRoad.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f * scale)
        tvMeta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f * scale)

        val freshAa = aaOverride?.takeIf { !OpenHeadunitNavContract.isStale(it) }
        if (freshAa != null) {
            tvBadge.text = lctx.getString(R.string.mode_aa_bridge_short)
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

        tvBadge.text = lctx.getString(R.string.mode_companion_short)
        val isFreshNotif = guidanceOverride != null && !GoogleMapsNotificationParser.isStale(guidanceOverride)
        if (isFreshNotif) {
            tvDistance.text = guidanceOverride.distanceMeters?.let { formatMeters(it, lctx) }
                ?: lctx.getString(R.string.value_unknown)
            tvRoad.text = guidanceOverride.nextRoadOrTitle ?: guidanceOverride.rawTitle ?: lctx.getString(R.string.value_unknown)
            tvMeta.text = guidanceOverride.rawSubText ?: lctx.getString(R.string.companion_waiting_meta)
        } else {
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
        try {
            windowManager?.removeView(v)
        } catch (_: Exception) {
        }
    }

    override fun onDestroy() {
        removeOverlay()
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
