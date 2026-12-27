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

    @Synchronized
    fun bleClient(context: Context): BleMobileGattClient {
        bleClientInstance?.let { return it }
        val appCtx = context.applicationContext
        val localId = LocalDeviceIdentityStore(appCtx, "YN-MOB").getOrCreateIdentityId()
        val peerStore = AndroidKeystorePeerStore(appCtx)
        return BleMobileGattClient(appCtx, localId, Build.MODEL, peerStore).also {
            bleClientInstance = it
        }
    }

    @Synchronized
    fun lanClient(context: Context): LanMobileFallbackClient {
        lanClientInstance?.let { return it }
        val appCtx = context.applicationContext
        val localId = LocalDeviceIdentityStore(appCtx, "YN-MOB").getOrCreateIdentityId()
        return LanMobileFallbackClient(localId, Build.MODEL).also {
            lanClientInstance = it
        }
    }
}
