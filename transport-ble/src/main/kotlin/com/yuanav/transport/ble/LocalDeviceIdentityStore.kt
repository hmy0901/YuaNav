/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.transport.ble

import android.content.Context
import com.yuanav.protocol.ProtocolCrypto
import java.util.UUID

/**
 * Persists a stable, application-layer 128-bit device identity UUID independent of
 * rotating BLE Resolvable Private Addresses (RPA) and spoofable device names.
 */
class LocalDeviceIdentityStore(
    private val context: Context,
    private val prefix: String,
    private val prefsName: String = "yuanav_device_identity_v2"
) {
    private val prefs get() = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)

    @Synchronized
    fun getOrCreateIdentityId(): String {
        val existing = prefs.getString("identity_id", null)
        if (!existing.isNullOrBlank()) return existing
        val created = "$prefix-${UUID.randomUUID()}"
        prefs.edit().putString("identity_id", created).commit()
        return created
    }

    fun getIdentityHint6(): ByteArray =
        ProtocolCrypto.computeIdentityHint6(getOrCreateIdentityId())

    fun getIdentityHintHex(): String =
        ProtocolCrypto.bytesToHex(getIdentityHint6())
}
