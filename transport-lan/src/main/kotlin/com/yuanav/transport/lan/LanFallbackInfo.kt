/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.transport.lan

import android.os.Build

/**
 * Explicit metadata for optional LAN Fallback transport.
 * Per project requirements, LAN fallback MUST clearly disclose that it does NOT satisfy
 * the original BLE GATT requirement and is only for headunits whose MCU lacks BLE Peripheral support.
 */
object LanFallbackInfo {
    const val DEFAULT_PORT = 49173
    const val IS_FALLBACK_NON_BLE = true
    const val ANDROID_17_LOCAL_NETWORK_PERMISSION = "android.permission.ACCESS_LOCAL_NETWORK"
    const val DISCLOSURE_ZH_TW = "LAN 備援模式（不符合 BLE 原始需求，僅供車機不支援 BLE Peripheral 時使用）"
    const val DISCLOSURE_EN = "LAN Fallback Mode (does NOT satisfy original BLE requirement; use only if headunit lacks BLE Peripheral)"

    fun requiresLocalNetworkRuntimePermission(sdkInt: Int = Build.VERSION.SDK_INT): Boolean =
        sdkInt >= 37
}
