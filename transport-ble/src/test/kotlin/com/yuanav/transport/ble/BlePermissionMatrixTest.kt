/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.transport.ble

import android.Manifest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BlePermissionMatrixTest {
    @Test
    fun selectsCorrectPermissionsAcrossAndroid10AndAndroid17() {
        val api29Central = BleCapabilityInspector.requiredPermissionsForCentral(29)
        assertTrue(api29Central.contains(Manifest.permission.ACCESS_FINE_LOCATION))
        assertTrue(api29Central.contains(Manifest.permission.BLUETOOTH))
        assertFalse(api29Central.contains(Manifest.permission.BLUETOOTH_SCAN))

        val api37Central = BleCapabilityInspector.requiredPermissionsForCentral(37)
        assertTrue(api37Central.contains(Manifest.permission.BLUETOOTH_SCAN))
        assertTrue(api37Central.contains(Manifest.permission.BLUETOOTH_CONNECT))
        assertFalse(api37Central.contains(Manifest.permission.ACCESS_FINE_LOCATION))

        val api29Peripheral = BleCapabilityInspector.requiredPermissionsForPeripheral(29)
        assertTrue(api29Peripheral.contains(Manifest.permission.BLUETOOTH_ADMIN))

        val api37Peripheral = BleCapabilityInspector.requiredPermissionsForPeripheral(37)
        assertTrue(api37Peripheral.contains(Manifest.permission.BLUETOOTH_ADVERTISE))
        assertTrue(api37Peripheral.contains(Manifest.permission.BLUETOOTH_CONNECT))
    }
}
