/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.transport.ble

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build

enum class BleRadioState {
    OFF,
    TURNING_OFF,
    TURNING_ON,
    ON,
    UNAVAILABLE
}

enum class BleLinkUiState {
    RADIO_OFF,
    RECOVERING,
    PERMISSION_REQUIRED,
    READY_STANDBY,
    CONNECTING,
    CONNECTED,
    SENDING,
    DELIVERED,
    PENDING_QUEUE,
    ERROR
}

/**
 * Observes Android [BluetoothAdapter.ACTION_STATE_CHANGED] safely across API 29-37.
 * Never logs sensitive peer/location/credential material.
 */
class BluetoothRadioLifecycleMonitor(
    private val context: Context,
    private val onRadioStateChanged: (BleRadioState) -> Unit
) {
    private var registered = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (intent?.action != BluetoothAdapter.ACTION_STATE_CHANGED) return
            val rawState = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
            onRadioStateChanged(mapAdapterState(rawState))
        }
    }

    fun currentRadioState(): BleRadioState {
        val btManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = btManager?.adapter ?: return BleRadioState.UNAVAILABLE
        return mapAdapterState(adapter.state)
    }

    fun register() {
        if (registered) return
        val filter = IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            context.registerReceiver(receiver, filter)
        }
        registered = true
        onRadioStateChanged(currentRadioState())
    }

    fun unregister() {
        if (!registered) return
        try {
            context.unregisterReceiver(receiver)
        } catch (_: Exception) {
        }
        registered = false
    }

    companion object {
        fun mapAdapterState(adapterState: Int): BleRadioState = when (adapterState) {
            BluetoothAdapter.STATE_ON -> BleRadioState.ON
            BluetoothAdapter.STATE_TURNING_ON -> BleRadioState.TURNING_ON
            BluetoothAdapter.STATE_TURNING_OFF -> BleRadioState.TURNING_OFF
            BluetoothAdapter.STATE_OFF -> BleRadioState.OFF
            else -> BleRadioState.UNAVAILABLE
        }
    }
}
