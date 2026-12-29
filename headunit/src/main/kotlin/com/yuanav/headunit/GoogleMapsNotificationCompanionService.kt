/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.headunit

import android.app.Notification
import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.RemoteViews
import android.widget.TextView
import com.yuanav.backend.GoogleMapsIntentHandoffProvider
import com.yuanav.backend.GoogleMapsNotificationParser
import com.yuanav.navigation.GuidanceSourceKind

/**
 * Primary Native Google Maps Guidance Listener (Section 4.1, user-authorized via Notification Access).
 *
 * v0.1.0-alpha.6 upgrades:
 * - Strictly scoped to `com.google.android.apps.maps` ONLY — NEVER reads or stores other apps' notifications.
 * - Scans `activeNotifications` on `onListenerConnected()` for cold-start / reconnect recovery.
 * - Extracts standard extras (`EXTRA_TITLE_BIG`, `EXTRA_TITLE`, `EXTRA_BIG_TEXT`, `EXTRA_TEXT`,
 *   `EXTRA_SUB_TEXT`, `EXTRA_INFO_TEXT`, `EXTRA_TEXT_LINES`, MessagingStyle messages) AND safely inspects
 *   public `RemoteViews` (`bigContentView` / `contentView`) via `apply()` only when standard extras are sparse.
 * - Feeds `NavigationGuidanceFusionEngine` with monotonic timestamps (`SystemClock.elapsedRealtime()`)
 *   and cleanly isolates disconnect/revocation from confirmed arrival.
 */
class GoogleMapsNotificationCompanionService : NotificationListenerService() {
    companion object {
        @Volatile
        var isConnected: Boolean = false

        @Volatile
        var activeNavNotificationKey: String? = null

        @Volatile
        var onCompanionGuidance: ((GoogleMapsNotificationParser.ParsedNotificationGuidance?) -> Unit)? = null

        @Volatile
        var onNavNotificationRemoved: (() -> Unit)? = null
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        isConnected = true
        // Cold-start / service-reconnect recovery: pick up any active Google Maps navigation notification immediately
        runCatching {
            activeNotifications?.forEach { sbn ->
                if (sbn.packageName == GoogleMapsIntentHandoffProvider.GOOGLE_MAPS_PACKAGE) {
                    processMapsNotification(sbn)
                }
            }
        }
    }

    override fun onListenerDisconnected() {
        isConnected = false
        activeNavNotificationKey = null
        HeadunitSessionStateHolder.onDataSourceDisconnected(GuidanceSourceKind.GOOGLE_MAPS_NOTIFICATION)
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        if (sbn.packageName != GoogleMapsIntentHandoffProvider.GOOGLE_MAPS_PACKAGE) return
        processMapsNotification(sbn)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        if (sbn?.packageName != GoogleMapsIntentHandoffProvider.GOOGLE_MAPS_PACKAGE) return
        val trackedKey = activeNavNotificationKey
        if (trackedKey != null && sbn.key != trackedKey) {
            return
        }
        activeNavNotificationKey = null
        HeadunitSessionStateHolder.latestCompanionGuidance = null
        HeadunitSessionStateHolder.onDataSourceDisconnected(GuidanceSourceKind.GOOGLE_MAPS_NOTIFICATION)
        LargeFontNavigationOverlayService.pushGuidanceUpdate(null)
        onCompanionGuidance?.invoke(null)
        onNavNotificationRemoved?.invoke()
    }

    private fun processMapsNotification(sbn: StatusBarNotification) {
        val notif = sbn.notification ?: return
        val extras = notif.extras

        var title = extras?.getCharSequence(Notification.EXTRA_TITLE_BIG)?.toString()
            ?: extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        var text = extras?.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
            ?: extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString()
        var subText = extras?.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()
            ?: extras?.getCharSequence(Notification.EXTRA_INFO_TEXT)?.toString()

        val extraLines = mutableListOf<String>()
        extras?.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.forEach { line ->
            line?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { extraLines.add(it) }
        }

        // Safely read public RemoteViews ONLY if standard extras lack title/text or subText
        if (title.isNullOrBlank() || text.isNullOrBlank() || subText.isNullOrBlank()) {
            val rvTexts = extractRemoteViewsTextsSafely(notif)
            if (rvTexts.isNotEmpty()) {
                if (title.isNullOrBlank()) title = rvTexts.getOrNull(0)
                if (text.isNullOrBlank()) text = rvTexts.getOrNull(1)
                if (subText.isNullOrBlank()) subText = rvTexts.drop(2).joinToString(" · ").takeIf { it.isNotBlank() }
                rvTexts.forEach { if (it !in extraLines) extraLines.add(it) }
            }
        }

        if (title.isNullOrBlank() && text.isNullOrBlank() && extraLines.isEmpty()) return

        val isOngoing = (notif.flags and Notification.FLAG_ONGOING_EVENT) != 0
        if (!GoogleMapsNotificationParser.isLikelyNavigationNotification(
                title = title,
                text = text,
                subText = subText,
                isOngoing = isOngoing,
                category = notif.category,
                extraLines = extraLines
            )
        ) {
            return
        }

        activeNavNotificationKey = sbn.key
        val nowEpoch = System.currentTimeMillis()
        val nowMono = SystemClock.elapsedRealtime()
        val parsed = GoogleMapsNotificationParser.parse(
            title = title,
            text = text,
            subText = subText,
            receivedAtEpochMs = nowEpoch,
            observedMonotonicMs = nowMono,
            extraLines = extraLines
        )
        HeadunitSessionStateHolder.latestCompanionGuidance = parsed
        val obs = GoogleMapsNotificationParser.toGuidanceObservation(
            parsed = parsed,
            sessionId = HeadunitSessionStateHolder.fusionEngine.activeSessionId(),
            observedMonotonicMs = nowMono
        )
        HeadunitSessionStateHolder.ingestGuidanceObservation(obs)
        LargeFontNavigationOverlayService.pushGuidanceUpdate(parsed)
        onCompanionGuidance?.invoke(parsed)
    }

    /**
     * Public-API-only RemoteViews text reader (NO hidden APIs, NO reflection).
     * Inflates Maps' public notification RemoteViews into an off-screen container safely inside `runCatching`.
     */
    private fun extractRemoteViewsTextsSafely(notif: Notification): List<String> {
        @Suppress("DEPRECATION")
        val rv: RemoteViews = notif.bigContentView ?: notif.contentView ?: return emptyList()
        return runCatching {
            val pkgCtx = createPackageContext(
                GoogleMapsIntentHandoffProvider.GOOGLE_MAPS_PACKAGE,
                Context.CONTEXT_IGNORE_SECURITY
            )
            val container = FrameLayout(pkgCtx)
            val inflated = rv.apply(pkgCtx, container)
            val collected = ArrayList<String>(8)
            collectTextViews(inflated, collected)
            collected.distinct()
        }.getOrElse { emptyList() }
    }

    private fun collectTextViews(view: View, out: MutableList<String>) {
        if (out.size >= 12) return
        if (view is TextView) {
            val s = view.text?.toString()?.trim()
            if (!s.isNullOrEmpty() && view.visibility == View.VISIBLE) {
                out.add(s)
            }
        } else if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                collectTextViews(view.getChildAt(i), out)
            }
        }
    }
}
