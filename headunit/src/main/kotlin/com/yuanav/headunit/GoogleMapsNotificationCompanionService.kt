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
 * R3-B Optional "Google Maps 輔助模式" (NOT built-in YuaNav navigation).
 * Listens for both posted and removed notifications from `com.google.android.apps.maps`
 * so stale guidance is cleared immediately when Maps navigation ends.
 */
class GoogleMapsNotificationCompanionService : NotificationListenerService() {
    companion object {
        @Volatile
        var onCompanionGuidance: ((GoogleMapsNotificationParser.ParsedNotificationGuidance?) -> Unit)? = null
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val pkg = sbn?.packageName ?: return
        if (pkg != GoogleMapsIntentHandoffProvider.GOOGLE_MAPS_PACKAGE) return
        val extras = sbn.notification?.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
        val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()
        if (title.isNullOrBlank() && text.isNullOrBlank()) return

        val parsed = GoogleMapsNotificationParser.parse(title, text, subText, System.currentTimeMillis())
        onCompanionGuidance?.invoke(parsed)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        if (sbn?.packageName == GoogleMapsIntentHandoffProvider.GOOGLE_MAPS_PACKAGE) {
            onCompanionGuidance?.invoke(null)
        }
    }
}
