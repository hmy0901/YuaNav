/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.transport.ble

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import java.util.UUID

object BleProtocolUuids {
    val SERVICE_UUID: UUID = UUID.fromString("e7a10001-5975-614e-6176-000000000001")
    val CHAR_RX_WRITE_UUID: UUID = UUID.fromString("e7a10002-5975-614e-6176-000000000001")
    val CHAR_TX_NOTIFY_UUID: UUID = UUID.fromString("e7a10003-5975-614e-6176-000000000001")
    val CHAR_INFO_READ_UUID: UUID = UUID.fromString("e7a10004-5975-614e-6176-000000000001")
    val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
}

data class BleCapabilityReport(
    val hasBleFeature: Boolean,
    val bluetoothEnabled: Boolean,
    val supportsCentralScan: Boolean,
    val supportsPeripheralAdvertising: Boolean,
    val supportsMultipleAdvertisement: Boolean,
    val audioProfilesTouched: Boolean = false,
    val diagnosticSummary: String
)

/**
 * Probes BLE Central & Peripheral capabilities across Android 10 (API 29) through Android 17 (API 37).
 * Strictly NEVER touches HFP, A2DP, AVRCP, or SCO audio routing.
 */
object BleCapabilityInspector {
    fun requiredPermissionsForCentral(sdkInt: Int = Build.VERSION.SDK_INT): List<String> =
        if (sdkInt >= Build.VERSION_CODES.S) {
            listOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT
            )
        } else {
            listOf(
                Manifest.permission.BLUETOOTH,
                Manifest.permission.BLUETOOTH_ADMIN,
                Manifest.permission.ACCESS_FINE_LOCATION
            )
        }

    fun requiredPermissionsForPeripheral(sdkInt: Int = Build.VERSION.SDK_INT): List<String> =
        if (sdkInt >= Build.VERSION_CODES.S) {
            listOf(
                Manifest.permission.BLUETOOTH_ADVERTISE,
                Manifest.permission.BLUETOOTH_CONNECT
            )
        } else {
            listOf(
                Manifest.permission.BLUETOOTH,
                Manifest.permission.BLUETOOTH_ADMIN
            )
        }

    fun inspect(context: Context): BleCapabilityReport {
        val hasBle = context.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)
        val btManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter: BluetoothAdapter? = btManager?.adapter
        val enabled = adapter?.isEnabled == true
        val multiAdv = try {
            adapter?.isMultipleAdvertisementSupported == true
        } catch (_: SecurityException) {
            false
        }
        val hasAdvertiser = try {
            enabled && adapter?.bluetoothLeAdvertiser != null
        } catch (_: SecurityException) {
            false
        }
        val hasScanner = try {
            enabled && adapter?.bluetoothLeScanner != null
        } catch (_: SecurityException) {
            false
        }

        val summary = when {
            !hasBle -> "裝置未宣告 BLE 硬體功能，建議改用 LAN 備援模式（不符合 BLE 原始需求）"
            adapter == null -> "系統未提供 BluetoothAdapter（可能為車機獨立 MCU 未暴露至 Android HAL）"
            !enabled -> "藍牙尚未開啟"
            !hasAdvertiser || !multiAdv -> "此車機僅支援 BLE Central 或 MCU 不支援 BLE Peripheral 廣播；若無法連線請使用 LAN 備援模式"
            else -> "BLE GATT 可用（不接管 HFP/A2DP/AVRCP 音訊）"
        }

        return BleCapabilityReport(
            hasBleFeature = hasBle,
            bluetoothEnabled = enabled,
            supportsCentralScan = hasScanner,
            supportsPeripheralAdvertising = hasAdvertiser && multiAdv,
            supportsMultipleAdvertisement = multiAdv,
            audioProfilesTouched = false,
            diagnosticSummary = summary
        )
    }
}
