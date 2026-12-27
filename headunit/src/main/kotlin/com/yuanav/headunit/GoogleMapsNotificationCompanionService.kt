/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.headunit

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.yuanav.backend.GoogleMapsIntentHandoffProvider
import com.yuanav.backend.GoogleMapsNotificationParser

/**
 * R3-B Optional "Google Maps 輔助模式" & Native Google Maps Arrival Listener (user opt-in).
 *
 * v0.1.0-alpha.5 reliability upgrades:
 * - Reads EXTRA_TITLE / EXTRA_TITLE_BIG / EXTRA_TEXT / EXTRA_BIG_TEXT / EXTRA_SUB_TEXT for
 *   compatibility with modern Google Maps notifications on Android 10-17.
 * - Filters strictly for actual navigation notifications via [GoogleMapsNotificationParser.isLikelyNavigationNotification]
 *   so non-navigation Maps notifications (offline map updates, rate prompts, location sharing)
 *   NEVER overwrite or prematurely wipe active guidance.
 * - Tracks the active navigation notification key so `onNotificationRemoved` only triggers when
 *   that specific navigation notification ends.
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
    }

    override fun onListenerDisconnected() {
        isConnected = false
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val pkg = sbn?.packageName ?: return
        if (pkg != GoogleMapsIntentHandoffProvider.GOOGLE_MAPS_PACKAGE) return
        val notif = sbn.notification ?: return
        val extras = notif.extras ?: return

        val title = extras.getCharSequence(Notification.EXTRA_TITLE_BIG)?.toString()
            ?: extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val text = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
            ?: extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
        val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()
        if (title.isNullOrBlank() && text.isNullOrBlank()) return

        val isOngoing = (notif.flags and Notification.FLAG_ONGOING_EVENT) != 0
        if (!GoogleMapsNotificationParser.isLikelyNavigationNotification(
                title = title,
                text = text,
                subText = subText,
                isOngoing = isOngoing,
                category = notif.category
            )
        ) {
            return
        }

        activeNavNotificationKey = sbn.key
        val parsed = GoogleMapsNotificationParser.parse(title, text, subText, System.currentTimeMillis())
        HeadunitSessionStateHolder.latestCompanionGuidance = parsed
        LargeFontNavigationOverlayService.pushGuidanceUpdate(parsed)
        onCompanionGuidance?.invoke(parsed)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        if (sbn?.packageName != GoogleMapsIntentHandoffProvider.GOOGLE_MAPS_PACKAGE) return
        val trackedKey = activeNavNotificationKey
        if (trackedKey != null && sbn.key != trackedKey) {
            // Ignore removal of unrelated Google Maps notifications!
            return
        }
        activeNavNotificationKey = null
        HeadunitSessionStateHolder.latestCompanionGuidance = null
        LargeFontNavigationOverlayService.pushGuidanceUpdate(null)
        onCompanionGuidance?.invoke(null)
        onNavNotificationRemoved?.invoke()
    }
}
