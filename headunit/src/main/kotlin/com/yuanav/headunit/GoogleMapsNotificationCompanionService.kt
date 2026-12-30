/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.headunit

import android.app.Notification
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import com.yuanav.backend.GoogleMapsIntentHandoffProvider
import com.yuanav.backend.GoogleMapsNotificationParser
import com.yuanav.navigation.GuidanceSourceKind

/**
 * Primary Native Google Maps Guidance Listener (v0.1.0-alpha.7, user-authorized via Notification Access).
 *
 * Strict Safety & Boundary Guarantees:
 * - Strictly scoped to `com.google.android.apps.maps` ONLY — NEVER reads or stores other apps' notifications.
 * - Reads ONLY standard public notification extras (`EXTRA_TITLE_BIG`, `EXTRA_TITLE`, `EXTRA_BIG_TEXT`,
 *   `EXTRA_TEXT`, `EXTRA_SUB_TEXT`, `EXTRA_INFO_TEXT`, `EXTRA_TEXT_LINES`), prioritizing non-blank values
 *   so empty big extras never shadow valid base fields. Uses ZERO cross-package `RemoteViews.apply()`
 *   or `CONTEXT_IGNORE_SECURITY`.
 * - Tracks notification `(key, userId, postTime)` alongside captured [GuidanceSessionToken] so cold-start /
 *   reconnect recovery NEVER re-attributes a stale session A arrival card into session B.
 * - Strictly matches the tracked notification key on removal (`tracked == null` never ends navigation),
 *   records API 26+ removal `reason` for diagnostics, and NEVER infers arrival from notification removal.
 */
class GoogleMapsNotificationCompanionService : NotificationListenerService() {

    data class TrackedNotificationMeta(
        val key: String,
        val userHash: Int,
        val postTime: Long,
        val sessionId: String,
        val coordinatorGeneration: Long,
        val telemetryEpoch: Long
    )

    companion object {
        private const val TAG = "YuaNavNotifListener"
        private const val MAX_EXTRA_LINES = 8
        private const val MAX_FIELD_CHARS = 200
        private const val RECONNECT_STALE_MARGIN_MS = 1_500L

        private val listenerLock = Any()
        private var listenerOwner: Any? = null

        @Volatile
        var isConnected: Boolean = false

        @Volatile
        var activeNavNotificationKey: String? = null

        @Volatile
        var trackedNotification: TrackedNotificationMeta? = null

        @Volatile
        var lastRemovalReason: Int? = null

        @Volatile
        var onCompanionGuidanceWithSession: ((GuidanceSessionToken, GoogleMapsNotificationParser.ParsedNotificationGuidance?, Boolean) -> Unit)? = null

        @Volatile
        var onNavNotificationRemovedWithSession: ((Long, Int) -> Unit)? = null

        // Legacy callbacks retained for compatibility; ownership-safe setters are preferred
        @Volatile
        var onCompanionGuidance: ((GoogleMapsNotificationParser.ParsedNotificationGuidance?) -> Unit)? = null

        @Volatile
        var onNavNotificationRemoved: (() -> Unit)? = null

        fun setListeners(
            owner: Any,
            onGuidance: (GuidanceSessionToken, GoogleMapsNotificationParser.ParsedNotificationGuidance?, Boolean) -> Unit,
            onRemoved: (Long, Int) -> Unit
        ) {
            synchronized(listenerLock) {
                listenerOwner = owner
                onCompanionGuidanceWithSession = onGuidance
                onNavNotificationRemovedWithSession = onRemoved
            }
        }

        fun clearListeners(owner: Any) {
            synchronized(listenerLock) {
                if (listenerOwner === owner) {
                    listenerOwner = null
                    onCompanionGuidanceWithSession = null
                    onNavNotificationRemovedWithSession = null
                }
            }
        }

        /**
         * Pure testable decision helper: determines whether a notification posted at [postTimeMs]
         * can belong to [token] for arrival/live ingestion, protecting session B against stale session A replays.
         */
        internal fun isPreSessionNotification(
            postTimeMs: Long,
            token: GuidanceSessionToken
        ): Boolean {
            if (postTimeMs <= 0L || token.startedWallClockMs <= 0L) return false
            return postTimeMs < (token.startedWallClockMs - RECONNECT_STALE_MARGIN_MS)
        }
    }

    // Tracks last processed (key, userHash) -> (postTime, sessionId) to prevent duplicate reconnect replays
    private val lastProcessedByNotifKey = LinkedHashMap<String, Pair<Long, String>>()

    override fun onListenerConnected() {
        super.onListenerConnected()
        isConnected = true
        // Cold-start / reconnect recovery: inspect active Maps notifications safely without re-triggering old arrivals
        runCatching {
            activeNotifications?.forEach { sbn ->
                if (sbn.packageName == GoogleMapsIntentHandoffProvider.GOOGLE_MAPS_PACKAGE) {
                    processMapsNotification(sbn, isReconnectScan = true)
                }
            }
        }
    }

    override fun onListenerDisconnected() {
        isConnected = false
        activeNavNotificationKey = null
        trackedNotification = null
        HeadunitSessionStateHolder.onDataSourceDisconnected(GuidanceSourceKind.GOOGLE_MAPS_NOTIFICATION)
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        if (sbn.packageName != GoogleMapsIntentHandoffProvider.GOOGLE_MAPS_PACKAGE) return
        processMapsNotification(sbn, isReconnectScan = false)
    }

    override fun onNotificationRemoved(
        sbn: StatusBarNotification?,
        rankingMap: RankingMap?,
        reason: Int
    ) {
        handleNotificationRemoved(sbn, reason)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        handleNotificationRemoved(sbn, -1)
    }

    private fun handleNotificationRemoved(sbn: StatusBarNotification?, reason: Int) {
        if (sbn?.packageName != GoogleMapsIntentHandoffProvider.GOOGLE_MAPS_PACKAGE) return

        // Strict guard (P0-3): if no Maps navigation notification is currently tracked, NEVER end navigation!
        val tracked = trackedNotification ?: return
        val sbnUserHash = sbn.user?.hashCode() ?: 0
        if (sbn.key != tracked.key || sbnUserHash != tracked.userHash) {
            return
        }

        lastRemovalReason = reason
        Log.d(TAG, "Tracked Maps navigation notification removed (reason=$reason, gen=${tracked.coordinatorGeneration})")
        activeNavNotificationKey = null
        trackedNotification = null

        HeadunitSessionStateHolder.onDataSourceDisconnected(GuidanceSourceKind.GOOGLE_MAPS_NOTIFICATION)
        onCompanionGuidance?.invoke(null)
        onNavNotificationRemovedWithSession?.invoke(tracked.coordinatorGeneration, reason)
        onNavNotificationRemoved?.invoke()
    }

    private fun processMapsNotification(sbn: StatusBarNotification, isReconnectScan: Boolean) {
        // Capture active session token UP FRONT before parsing or emitting!
        val token = HeadunitSessionStateHolder.captureSessionToken()
        if (!token.accepting) return

        val notif = sbn.notification ?: return
        val extras = notif.extras ?: return

        // Prefer non-blank values so an empty EXTRA_TITLE_BIG / EXTRA_BIG_TEXT never shadows valid base extras
        val title = firstNonBlank(
            extras.getCharSequence(Notification.EXTRA_TITLE_BIG),
            extras.getCharSequence(Notification.EXTRA_TITLE)
        )
        val text = firstNonBlank(
            extras.getCharSequence(Notification.EXTRA_BIG_TEXT),
            extras.getCharSequence(Notification.EXTRA_TEXT)
        )
        val subText = firstNonBlank(
            extras.getCharSequence(Notification.EXTRA_SUB_TEXT),
            extras.getCharSequence(Notification.EXTRA_INFO_TEXT)
        )

        val extraLines = mutableListOf<String>()
        extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.forEach { line ->
            if (extraLines.size >= MAX_EXTRA_LINES) return@forEach
            val cleaned = line?.toString()?.trim()?.take(MAX_FIELD_CHARS)?.takeIf { it.isNotEmpty() }
            if (cleaned != null) extraLines.add(cleaned)
        }

        if (title == null && text == null && extraLines.isEmpty()) return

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

        val userHash = sbn.user?.hashCode() ?: 0
        val dedupKey = "${sbn.key}#$userHash"
        val postTime = sbn.postTime
        val prevSeen = lastProcessedByNotifKey[dedupKey]
        val preSession = isPreSessionNotification(postTime, token)

        // On reconnect, ignore exact notifications already consumed by a previous session or posted before this session
        if (isReconnectScan && prevSeen != null && prevSeen.first == postTime && prevSeen.second != token.sessionId) {
            return
        }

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

        // P0-1 Guard: A pre-session or reconnect-replayed arrival notification MUST NEVER trigger arrival in session B!
        val treatedAsReplay = isReconnectScan || preSession
        if (treatedAsReplay && parsed.isExplicitFinalArrival) {
            Log.i(TAG, "Ignored stale/replayed arrival notification (postTime=$postTime, session=${token.sessionId})")
            return
        }
        // On reconnect with a pre-session notification, wait for fresh post-session evidence rather than re-attributing
        if (isReconnectScan && preSession) {
            return
        }

        lastProcessedByNotifKey[dedupKey] = postTime to token.sessionId
        while (lastProcessedByNotifKey.size > 32) {
            val oldest = lastProcessedByNotifKey.keys.firstOrNull() ?: break
            lastProcessedByNotifKey.remove(oldest)
        }

        activeNavNotificationKey = sbn.key
        trackedNotification = TrackedNotificationMeta(
            key = sbn.key,
            userHash = userHash,
            postTime = postTime,
            sessionId = token.sessionId,
            coordinatorGeneration = token.coordinatorGeneration,
            telemetryEpoch = token.telemetryEpoch
        )

        val obs = GoogleMapsNotificationParser.toGuidanceObservation(
            parsed = parsed,
            sessionId = token.sessionId,
            observedMonotonicMs = nowMono,
            isReplayedOnReconnect = treatedAsReplay
        )
        HeadunitSessionStateHolder.latestCompanionGuidance = parsed
        HeadunitSessionStateHolder.ingestGuidanceObservation(obs, capturedToken = token)
        onCompanionGuidanceWithSession?.invoke(token, parsed, treatedAsReplay)
        onCompanionGuidance?.invoke(parsed)
    }

    private fun firstNonBlank(vararg values: CharSequence?): String? {
        for (v in values) {
            val s = v?.toString()?.trim()?.take(MAX_FIELD_CHARS)
            if (!s.isNullOrEmpty()) return s
        }
        return null
    }
}
