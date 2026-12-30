/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.headunit

import android.app.ActivityOptions
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.yuanav.navigation.NavigationCoordinator
import com.yuanav.protocol.ProtocolCrypto
import com.yuanav.protocol.ShareLinkPayload
import com.yuanav.transport.ble.AndroidKeystorePeerStore
import com.yuanav.transport.ble.BleHeadunitGattServer
import com.yuanav.transport.ble.BleLinkUiState
import com.yuanav.transport.ble.LocalDeviceIdentityStore
import com.yuanav.transport.ble.LocalDisplayNameStore
import com.yuanav.transport.ble.TrustedPeerRecord
import com.yuanav.transport.lan.LanFallbackInfo
import com.yuanav.transport.lan.LanHeadunitFallbackServer
import com.yuanav.ui.YuaNavAppearanceStore

/**
 * Foreground service hosting Headunit BLE GATT Peripheral v2 (with alpha.3 BluetoothAdapter
 * radio OFF/ON auto-recovery & generation-token isolation) and optional LAN v2 fallback.
 */
class HeadunitLinkReceiverService : Service() {
    companion object {
        const val ACTION_START_BLE = "com.yuanav.headunit.START_BLE"
        const val ACTION_RETRY_BLE = "com.yuanav.headunit.RETRY_BLE"
        const val ACTION_START_LAN_FALLBACK = "com.yuanav.headunit.START_LAN_FALLBACK"
        const val ACTION_STOP_LAN_FALLBACK = "com.yuanav.headunit.STOP_LAN_FALLBACK"
        const val ACTION_REFRESH_LOCALE = "com.yuanav.headunit.REFRESH_LOCALE"
        const val ACTION_LOCAL_DISPLAY_NAME_CHANGED = "com.yuanav.headunit.LOCAL_DISPLAY_NAME_CHANGED"
        const val ACTION_INCOMING_SHARE_LINK = "com.yuanav.headunit.INCOMING_SHARE_LINK"
        const val ACTION_RETURN_HOME = "com.yuanav.headunit.RETURN_HOME"
        const val EXTRA_RAW_TEXT = "raw_text"
        const val EXTRA_RAW_URL = "raw_url"
        const val EXTRA_PEER_ID = "peer_id"
        const val EXTRA_MESSAGE_ID = "message_id"

        private const val CHANNEL_SERVICE = "yuanav_receiver_service"
        private const val CHANNEL_LINKS = "yuanav_incoming_links"
        private const val NOTIF_SERVICE_ID = 1001
        private const val NOTIF_LINK_ID = 1002
        private const val NOTIF_RETURN_ID = 1003
        private const val NOTIF_LAUNCH_ACTION_ID = 1005

        @Volatile
        var isForegroundUiVisible: Boolean = false

        @Volatile
        var currentLifecycleState: BleLinkUiState = BleLinkUiState.READY_STANDBY

        @Volatile
        var currentTransportStatus: String = "BLE v2"

        @Volatile
        var onLinkEventListener: ((messageId: String, rawText: String, rawUrl: String?, peerIdentityId: String) -> Unit)? = null

        @Volatile
        var onPairingRequestListener: ((peerIdentityId: String, peerName: String, sasCode: String, decide: (Boolean) -> Unit) -> Unit)? = null

        @Volatile
        var onTransportStatusListener: ((BleLinkUiState, String) -> Unit)? = null

        fun notifyLocalDisplayNameChanged(context: Context) {
            val intent = Intent(context, HeadunitLinkReceiverService::class.java).apply {
                action = ACTION_LOCAL_DISPLAY_NAME_CHANGED
            }
            androidx.core.content.ContextCompat.startForegroundService(context, intent)
        }

        /**
         * Posts a BAL-compliant notification allowing safe 1-tap return to YuaNav standby when
         * Android 10-17 restricts background Activity launch from external Google Maps / AA.
         */
        fun postReturnToYuaNavNotification(context: Context, reason: NavigationCoordinator.ReturnReason) {
            val store = YuaNavAppearanceStore(context)
            val lctx = store.localizedContext(context)
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_LINKS,
                    lctx.getString(R.string.notif_channel_links),
                    NotificationManager.IMPORTANCE_HIGH
                )
            )
            val returnIntent = Intent(context, HeadunitMainActivity::class.java).apply {
                action = ACTION_RETURN_HOME
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            val pendingIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val opts = ActivityOptions.makeBasic()
                    .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                    .toBundle()
                PendingIntent.getActivity(context, 2003, returnIntent, piFlags, opts)
            } else {
                PendingIntent.getActivity(context, 2003, returnIntent, piFlags)
            }
            val title = if (reason == NavigationCoordinator.ReturnReason.ARRIVED) {
                lctx.getString(R.string.notif_arrived_title)
            } else {
                lctx.getString(R.string.notif_return_title)
            }
            val body = lctx.getString(R.string.notif_return_body)
            val notif = NotificationCompat.Builder(context, CHANNEL_LINKS)
                .setSmallIcon(R.drawable.ic_yuanav_launcher)
                .setContentTitle(title)
                .setContentText(body)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(pendingIntent)
                .build()
            nm.notify(NOTIF_RETURN_ID, notif)
        }

        /**
         * Posts a BAL-compliant actionable notification when Android 10-17 prevents automatic
         * background launch of Google Maps or YuaNav (no relaunch loops, no full-screen-intent abuse).
         */
        fun postLaunchActionNotification(
            context: Context,
            destinationLabel: String,
            reason: String
        ) {
            val store = YuaNavAppearanceStore(context)
            val lctx = store.localizedContext(context)
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_LINKS,
                    lctx.getString(R.string.notif_channel_links),
                    NotificationManager.IMPORTANCE_HIGH
                )
            )
            val openIntent = Intent(context, HeadunitMainActivity::class.java).apply {
                action = HeadunitMainActivity.ACTION_OPEN_COMPANION
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            val pendingIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val opts = ActivityOptions.makeBasic()
                    .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                    .toBundle()
                PendingIntent.getActivity(context, 2005, openIntent, piFlags, opts)
            } else {
                PendingIntent.getActivity(context, 2005, openIntent, piFlags)
            }
            val notif = NotificationCompat.Builder(context, CHANNEL_LINKS)
                .setSmallIcon(R.drawable.ic_yuanav_launcher)
                .setContentTitle(lctx.getString(R.string.notif_launch_action_title_fmt, destinationLabel))
                .setContentText(reason)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(pendingIntent)
                .build()
            nm.notify(NOTIF_LAUNCH_ACTION_ID, notif)
        }
    }

    private lateinit var identityStore: LocalDeviceIdentityStore
    private lateinit var displayNameStore: LocalDisplayNameStore
    private lateinit var peerStore: AndroidKeystorePeerStore
    private lateinit var appearanceStore: YuaNavAppearanceStore
    private var bleServer: BleHeadunitGattServer? = null
    private var lanServer: LanHeadunitFallbackServer? = null

    override fun onCreate() {
        super.onCreate()
        identityStore = LocalDeviceIdentityStore(this, "YN-HU")
        displayNameStore = LocalDisplayNameStore(
            this,
            defaultNameProvider = { "YuaNav (${Build.MODEL})" },
            fallbackName = "YuaNav Headunit"
        )
        peerStore = AndroidKeystorePeerStore(this)
        appearanceStore = YuaNavAppearanceStore(this)
        ensureChannels()
        ensureForegroundNotification()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureForegroundNotification()
        when (intent?.action) {
            ACTION_START_LAN_FALLBACK -> startLanFallback()
            ACTION_STOP_LAN_FALLBACK -> stopLanFallback()
            ACTION_RETRY_BLE -> {
                if (bleServer == null) startBleServer() else bleServer?.retryAfterPermissionGranted()
            }
            ACTION_REFRESH_LOCALE -> {
                ensureChannels()
                ensureForegroundNotification()
            }
            ACTION_LOCAL_DISPLAY_NAME_CHANGED -> {
                bleServer?.pushLocalDisplayNameIfConnected()
                lanServer?.pushLocalDisplayNameIfConnected()
            }
            else -> startBleServer()
        }
        return START_STICKY
    }

    private fun localizedCtx(): Context = appearanceStore.localizedContext(this)

    private fun ensureForegroundNotification() {
        val lctx = localizedCtx()
        try {
            startForeground(
                NOTIF_SERVICE_ID,
                NotificationCompat.Builder(this, CHANNEL_SERVICE)
                    .setSmallIcon(R.drawable.ic_yuanav_launcher)
                    .setContentTitle(lctx.getString(R.string.app_name))
                    .setContentText(lctx.getString(R.string.notif_service_running))
                    .setOngoing(true)
                    .build()
            )
        } catch (_: SecurityException) {
            // Keep running gracefully on API 34+ if connectedDevice permission isn't granted yet
        }
    }

    private fun startBleServer() {
        if (bleServer != null) {
            bleServer?.retryAfterPermissionGranted()
            return
        }
        val identityId = identityStore.getOrCreateIdentityId()
        val server = BleHeadunitGattServer(
            context = this,
            headunitIdentityId = identityId,
            headunitDisplayName = displayNameStore.profile().displayName,
            peerStore = peerStore,
            onStateChanged = { status ->
                currentTransportStatus = status
                onTransportStatusListener?.invoke(currentLifecycleState, status)
            },
            onLifecycleStateChanged = { uiState, _ ->
                currentLifecycleState = uiState
                onTransportStatusListener?.invoke(uiState, currentTransportStatus)
            },
            onPairingPending = { peerId, peerName, sas, decide ->
                onPairingRequestListener?.invoke(peerId, peerName, sas, decide)
            },
            onShareLinkReceived = { peerId, payload, isDuplicate ->
                if (!isDuplicate) {
                    deliverIncomingShareLink(peerId, payload)
                }
            },
            localDisplayProfileProvider = { displayNameStore.profile() }
        )
        server.start()
        bleServer = server
    }

    private fun startLanFallback() {
        if (lanServer != null) return
        val identityId = identityStore.getOrCreateIdentityId()
        val server = LanHeadunitFallbackServer(
            headunitIdentityId = identityId,
            headunitDisplayName = displayNameStore.profile().displayName,
            port = LanFallbackInfo.DEFAULT_PORT,
            lookupTrustedPeer = { mobileId -> peerStore.findByIdentityId(mobileId)?.toCredential() },
            onPairingPending = { peerId, peerName, sas, masterPairKey, decide ->
                onPairingRequestListener?.invoke(peerId, peerName, sas) { approved ->
                    if (approved) {
                        val hintHex = ProtocolCrypto.bytesToHex(ProtocolCrypto.computeIdentityHint6(peerId))
                        peerStore.saveTrustedPeer(
                            TrustedPeerRecord(
                                peerIdentityId = peerId,
                                displayName = peerName,
                                transportType = "LAN",
                                lastKnownAddress = "LAN:$peerId",
                                identityHintHex = hintHex,
                                pairedAtEpochMs = System.currentTimeMillis(),
                                lastConnectedAtEpochMs = System.currentTimeMillis(),
                                isDefault = false,
                                masterPairKey = masterPairKey
                            )
                        )
                    }
                    decide(approved)
                }
            },
            onShareLinkReceived = { peerId, payload, isDuplicate ->
                if (!isDuplicate) {
                    deliverIncomingShareLink(peerId, payload)
                }
            },
            onStatus = { status ->
                currentTransportStatus = status
                onTransportStatusListener?.invoke(currentLifecycleState, status)
            },
            localDisplayNameProvider = { displayNameStore.profile().displayName },
            localMetadataProvider = {
                displayNameStore.profile().let { profile ->
                    com.yuanav.protocol.SessionAuthTrailingExtension(
                        com.yuanav.protocol.PeerCapabilities.LOCAL_MASK,
                        profile.nameRevision,
                        profile.updatedAtEpochMs,
                        profile.displayName
                    )
                }
            },
            onPeerMetadata = { peerId, metadata ->
                peerStore.updatePeerMetadata(
                    peerId, metadata.displayName, metadata.nameRevision,
                    metadata.updatedAtEpochMs, metadata.capabilityMask
                )
            }
        )
        try {
            server.start()
            lanServer = server
        } catch (e: Exception) {
            currentTransportStatus = "LAN fallback failed: ${e.message}"
            onTransportStatusListener?.invoke(BleLinkUiState.ERROR, currentTransportStatus)
        }
    }

    private fun stopLanFallback() {
        lanServer?.stop()
        lanServer = null
        currentTransportStatus = localizedCtx().getString(R.string.lan_stopped)
        onTransportStatusListener?.invoke(currentLifecycleState, currentTransportStatus)
    }

    private fun deliverIncomingShareLink(peerId: String, payload: ShareLinkPayload) {
        val messageId = "${peerId}:${payload.sentAtEpochMs}:${payload.rawUrl ?: payload.rawText.hashCode()}"
        if (isForegroundUiVisible && onLinkEventListener != null) {
            onLinkEventListener?.invoke(messageId, payload.rawText, payload.rawUrl, peerId)
        } else {
            postIncomingLinkNotification(messageId, peerId, payload)
        }
    }

    private fun postIncomingLinkNotification(messageId: String, peerId: String, payload: ShareLinkPayload) {
        val lctx = localizedCtx()
        val openIntent = Intent(this, HeadunitMainActivity::class.java).apply {
            action = ACTION_INCOMING_SHARE_LINK
            putExtra(EXTRA_MESSAGE_ID, messageId)
            putExtra(EXTRA_RAW_TEXT, payload.rawText)
            putExtra(EXTRA_RAW_URL, payload.rawUrl)
            putExtra(EXTRA_PEER_ID, peerId)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val pendingIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val opts = ActivityOptions.makeBasic()
                .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                .toBundle()
            PendingIntent.getActivity(this, 2001, openIntent, piFlags, opts)
        } else {
            PendingIntent.getActivity(this, 2001, openIntent, piFlags)
        }

        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val notif = NotificationCompat.Builder(this, CHANNEL_LINKS)
            .setSmallIcon(R.drawable.ic_yuanav_launcher)
            .setContentTitle(lctx.getString(R.string.incoming_link_title))
            .setContentText(payload.rawText.lines().firstOrNull()?.take(80) ?: payload.rawUrl ?: "")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()
        nm.notify(NOTIF_LINK_ID, notif)
    }

    private fun ensureChannels() {
        val lctx = localizedCtx()
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_SERVICE,
                lctx.getString(R.string.notif_channel_service),
                NotificationManager.IMPORTANCE_LOW
            )
        )
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_LINKS,
                lctx.getString(R.string.notif_channel_links),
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
