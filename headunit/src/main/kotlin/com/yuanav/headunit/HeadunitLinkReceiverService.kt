/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.headunit

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.yuanav.protocol.SessionKeys
import com.yuanav.protocol.ShareLinkPayload
import com.yuanav.transport.ble.AndroidKeystorePeerStore
import com.yuanav.transport.ble.AuthorizedPeerRecord
import com.yuanav.transport.ble.BleHeadunitGattServer
import com.yuanav.transport.lan.LanFallbackInfo
import com.yuanav.transport.lan.LanHeadunitFallbackServer

/**
 * Foreground service hosting Headunit BLE GATT Peripheral (primary) and optional LAN fallback.
 * Respects Android 10-17 Background Activity Launch (BAL) restrictions: when a share link arrives
 * in background, posts a high-priority confirmation notification instead of attempting BAL bypass.
 */
class HeadunitLinkReceiverService : Service() {
    companion object {
        const val ACTION_START_BLE = "com.yuanav.headunit.START_BLE"
        const val ACTION_START_LAN_FALLBACK = "com.yuanav.headunit.START_LAN_FALLBACK"
        const val ACTION_STOP_LAN_FALLBACK = "com.yuanav.headunit.STOP_LAN_FALLBACK"
        const val ACTION_INCOMING_SHARE_LINK = "com.yuanav.headunit.INCOMING_SHARE_LINK"
        const val EXTRA_RAW_TEXT = "raw_text"
        const val EXTRA_RAW_URL = "raw_url"
        const val EXTRA_PEER_ID = "peer_id"

        private const val CHANNEL_SERVICE = "yuanav_receiver_service"
        private const val CHANNEL_LINKS = "yuanav_incoming_links"
        private const val NOTIF_SERVICE_ID = 1001
        private const val NOTIF_LINK_ID = 1002

        @Volatile
        var isForegroundUiVisible: Boolean = false

        @Volatile
        var currentTransportStatus: String = "待命"

        @Volatile
        var onLinkEventListener: ((rawText: String, rawUrl: String?, peerId: String) -> Unit)? = null

        @Volatile
        var onPairingRequestListener: ((peerId: String, peerName: String, sasCode: String, approve: () -> Unit) -> Unit)? = null

        @Volatile
        var onTransportStatusListener: ((String) -> Unit)? = null
    }

    private lateinit var peerStore: AndroidKeystorePeerStore
    private var bleServer: BleHeadunitGattServer? = null
    private var lanServer: LanHeadunitFallbackServer? = null

    override fun onCreate() {
        super.onCreate()
        peerStore = AndroidKeystorePeerStore(this)
        ensureChannels()
        ensureForegroundNotification()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureForegroundNotification()
        when (intent?.action) {
            ACTION_START_LAN_FALLBACK -> startLanFallback()
            ACTION_STOP_LAN_FALLBACK -> stopLanFallback()
            else -> startBleServer()
        }
        return START_STICKY
    }

    private fun ensureForegroundNotification() {
        try {
            startForeground(
                NOTIF_SERVICE_ID,
                NotificationCompat.Builder(this, CHANNEL_SERVICE)
                    .setSmallIcon(R.drawable.ic_yuanav_launcher)
                    .setContentTitle(getString(R.string.app_name))
                    .setContentText("YuaNav BLE GATT 接收服務運行中（不影響通話/音樂）")
                    .setOngoing(true)
                    .build()
            )
        } catch (_: SecurityException) {
            // On Android 14+ if connectedDevice permission is not yet granted, keep running safely without crashing.
        }
    }

    private fun startBleServer() {
        if (bleServer != null) return
        val deviceId = "HU-${Build.MODEL.replace(" ", "_")}"
        val server = BleHeadunitGattServer(
            context = this,
            headunitDeviceId = deviceId,
            headunitDisplayName = "YuaNav 車機 (${Build.MODEL})",
            peerStore = peerStore,
            onStateChanged = { status ->
                currentTransportStatus = status
                onTransportStatusListener?.invoke(status)
            },
            onPairingPending = { peerId, peerName, sas, approve ->
                onPairingRequestListener?.invoke(peerId, peerName, sas, approve)
            },
            onShareLinkReceived = { peerId, payload, isDuplicate ->
                if (!isDuplicate) {
                    deliverIncomingShareLink(peerId, payload)
                }
            }
        )
        server.start()
        bleServer = server
    }

    private fun startLanFallback() {
        if (lanServer != null) return
        val deviceId = "HU-${Build.MODEL.replace(" ", "_")}"
        val server = LanHeadunitFallbackServer(
            headunitDeviceId = deviceId,
            headunitDisplayName = "YuaNav 車機 (${Build.MODEL})",
            port = LanFallbackInfo.DEFAULT_PORT,
            resolveAuthorizedPeerKeys = { peerId -> peerStore.findPeer(peerId)?.sessionKeys },
            onPairingPending = { peerId, peerName, sas, keys ->
                val approve = {
                    peerStore.saveAuthorizedPeer(
                        AuthorizedPeerRecord(
                            peerId = peerId,
                            displayName = peerName,
                            transportHint = "LAN:$peerId",
                            sasCode = sas,
                            pairedAtEpochMs = System.currentTimeMillis(),
                            sessionKeys = keys
                        )
                    )
                }
                onPairingRequestListener?.invoke(peerId, peerName, sas, approve)
            },
            onShareLinkReceived = { peerId, payload, isDuplicate ->
                if (!isDuplicate) {
                    deliverIncomingShareLink(peerId, payload)
                }
            },
            onStatus = { status ->
                currentTransportStatus = status
                onTransportStatusListener?.invoke(status)
            }
        )
        try {
            server.start()
            lanServer = server
        } catch (e: Exception) {
            currentTransportStatus = "LAN 備援啟動失敗：${e.message}"
            onTransportStatusListener?.invoke(currentTransportStatus)
        }
    }

    private fun stopLanFallback() {
        lanServer?.stop()
        lanServer = null
        currentTransportStatus = "LAN 備援已停用"
        onTransportStatusListener?.invoke(currentTransportStatus)
    }

    private fun deliverIncomingShareLink(peerId: String, payload: ShareLinkPayload) {
        if (isForegroundUiVisible && onLinkEventListener != null) {
            onLinkEventListener?.invoke(payload.rawText, payload.rawUrl, peerId)
        } else {
            // Respect Android 10+ / Android 17 BAL restrictions: notify user to tap & confirm.
            postIncomingLinkNotification(peerId, payload)
        }
    }

    private fun postIncomingLinkNotification(peerId: String, payload: ShareLinkPayload) {
        val openIntent = Intent(this, HeadunitMainActivity::class.java).apply {
            action = ACTION_INCOMING_SHARE_LINK
            putExtra(EXTRA_RAW_TEXT, payload.rawText)
            putExtra(EXTRA_RAW_URL, payload.rawUrl)
            putExtra(EXTRA_PEER_ID, peerId)
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val pendingIntent = PendingIntent.getActivity(this, 2001, openIntent, piFlags)

        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val notif = NotificationCompat.Builder(this, CHANNEL_LINKS)
            .setSmallIcon(R.drawable.ic_yuanav_launcher)
            .setContentTitle(getString(R.string.incoming_link_title))
            .setContentText(payload.rawText.lines().firstOrNull()?.take(80) ?: payload.rawUrl ?: "")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()
        nm.notify(NOTIF_LINK_ID, notif)
    }

    private fun ensureChannels() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_SERVICE,
                getString(R.string.notif_channel_service),
                NotificationManager.IMPORTANCE_LOW
            )
        )
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_LINKS,
                getString(R.string.notif_channel_links),
                NotificationManager.IMPORTANCE_HIGH
            )
        )
    }

    override fun onDestroy() {
        bleServer?.stop()
        lanServer?.stop()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
