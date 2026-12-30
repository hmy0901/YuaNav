/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.mobile

import android.content.Context
import android.os.Build
import com.yuanav.protocol.BoundedPendingShareQueue
import com.yuanav.transport.ble.AndroidKeystorePeerStore
import com.yuanav.transport.ble.BleMobileGattClient
import com.yuanav.transport.ble.BleRadioState
import com.yuanav.transport.ble.LocalDeviceIdentityStore
import com.yuanav.transport.ble.LocalDisplayNameStore
import com.yuanav.transport.ble.LocalDisplayProfile
import com.yuanav.protocol.PeerCapabilities
import com.yuanav.protocol.SessionAuthTrailingExtension
import com.yuanav.transport.lan.LanMobileFallbackClient

/**
 * Process-scoped holder ensuring that switching per-app language or theme (Activity recreation)
 * NEVER drops an active BLE pairing, pending share queue, or recent transfer state.
 */
object MobileTransferStateHolder {
    val pendingQueue = BoundedPendingShareQueue(maxItems = 5, ttlMs = 10 * 60_000L)

    @Volatile
    var lastRadioState: BleRadioState = BleRadioState.OFF

    @Volatile
    var recentDeliverySummary: String? = null

    @Volatile
    private var bleClientInstance: BleMobileGattClient? = null

    @Volatile
    private var lanClientInstance: LanMobileFallbackClient? = null

    @Volatile
    private var displayNameStoreInstance: LocalDisplayNameStore? = null

    @Synchronized
    fun localDisplayNameStore(context: Context): LocalDisplayNameStore {
        displayNameStoreInstance?.let { return it }
        val appCtx = context.applicationContext
        return LocalDisplayNameStore(
            appCtx,
            defaultNameProvider = { Build.MODEL },
            fallbackName = "YuaNav Phone"
        ).also { displayNameStoreInstance = it }
    }

    fun notifyLocalDisplayNameChanged(context: Context) {
        bleClient(context).notifyLocalDisplayNameChanged()
    }

    @Synchronized
    fun bleClient(context: Context): BleMobileGattClient {
        bleClientInstance?.let { return it }
        val appCtx = context.applicationContext
        val localId = LocalDeviceIdentityStore(appCtx, "YN-MOB").getOrCreateIdentityId()
        val peerStore = AndroidKeystorePeerStore(appCtx)
        val store = localDisplayNameStore(appCtx)
        return BleMobileGattClient(
            appCtx, localId, store.profile().displayName, peerStore,
            localDisplayProfileProvider = { store.profile() }
        ).also {
            bleClientInstance = it
        }
    }

    @Synchronized
    fun lanClient(context: Context): LanMobileFallbackClient {
        lanClientInstance?.let { return it }
        val appCtx = context.applicationContext
        val localId = LocalDeviceIdentityStore(appCtx, "YN-MOB").getOrCreateIdentityId()
        val store = localDisplayNameStore(appCtx)
        val peerStore = AndroidKeystorePeerStore(appCtx)
        return LanMobileFallbackClient(
            localId,
            store.profile().displayName,
            localDisplayNameProvider = { store.profile().displayName },
            localMetadataProvider = {
                store.profile().let { profile ->
                    SessionAuthTrailingExtension(
                        PeerCapabilities.LOCAL_MASK,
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
        ).also {
            lanClientInstance = it
        }
    }
}
