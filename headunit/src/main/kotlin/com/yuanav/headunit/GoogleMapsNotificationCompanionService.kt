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
import com.yuanav.navigation.NavigationSnapshot

/**
 * Optional, opt-in experimental companion listener reading public Android notifications from
 * original Google Maps when user grants Notification Access.
 * Strictly displays "未知" for unexposed fields; never fabricates turns or speed limits.
 */
class GoogleMapsNotificationCompanionService : NotificationListenerService() {
    companion object {
        @Volatile
        var onCompanionSnapshot: ((NavigationSnapshot) -> Unit)? = null
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val pkg = sbn?.packageName ?: return
        if (pkg != GoogleMapsIntentHandoffProvider.GOOGLE_MAPS_PACKAGE) return
        val extras = sbn.notification?.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
        val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()
        if (title.isNullOrBlank() && text.isNullOrBlank()) return

        val parsed = GoogleMapsNotificationParser.parse(title, text, subText)
        onCompanionSnapshot?.invoke(GoogleMapsNotificationParser.toSnapshot(parsed))
    }
}
