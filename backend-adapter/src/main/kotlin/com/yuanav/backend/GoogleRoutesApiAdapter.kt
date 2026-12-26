/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.backend

import com.yuanav.linkresolver.ResolvedDestination
import com.yuanav.navigation.DataMode
import com.yuanav.navigation.GeoPoint

/**
 * Optional, BYO-API-Key official Google Maps Platform Routes API v2 adapter skeleton.
 *
 * STRICT COMPLIANCE GUARDRAILS:
 * - Ships with NO embedded API key and NO billing activation.
 * - Remains BLOCKED unless the user explicitly provides their own key AND confirms ToS §3.2.3 compliance.
 * - Explicitly forbids rendering Google Routes results on a non-Google custom map canvas
 *   (Google Maps Platform ToS §3.2.3 "No Use of Content Without a Google Map").
 */
class GoogleRoutesApiAdapter(
    private val userApiKeyProvider: () -> String? = { null },
    private val hasCompliantGoogleMapHost: () -> Boolean = { false }
) : NavigationBackendProvider {

    override val capabilities = BackendCapabilities(
        providerId = "google_routes_api_v2_byok",
        displayNameZhTw = "Google Routes API v2（需自備 API Key 與帳單）",
        displayNameEn = "Google Routes API v2 (BYO API Key & Billing)",
        dataMode = DataMode.OFFICIAL_GOOGLE_ROUTES_API,
        isSimulated = false,
        requiresApiKey = true,
        requiresBillingAccount = true,
        requiresOriginalGoogleMaps = false,
        providesRawVectorTopology = false,
        providesRealTimeTraffic = true,
        providesTurnByTurnSteps = true,
        licenseNotice = "須自備已綁定帳單之 Google Cloud API Key，且受 Google Maps Platform ToS §3.2.3 約束：禁止離線快取、禁止脫離 Google 地圖重繪於非 Google 地圖畫布。"
    )

    override suspend fun requestRoute(
        origin: GeoPoint?,
        destination: ResolvedDestination
    ): BackendRouteOutcome {
        val key = userApiKeyProvider()?.trim()
        if (key.isNullOrEmpty()) {
            return BackendRouteOutcome.BlockedByLicensingOrConfig(
                reason = "未設定使用者自備 Google Maps Platform API Key；YuaNav 不會自動開通付費服務或規避計費。"
            )
        }
        if (!hasCompliantGoogleMapHost()) {
            return BackendRouteOutcome.BlockedByLicensingOrConfig(
                reason = "受 Google Maps Platform ToS §3.2.3 限制，Routes API 路線不得繪製於非 Google 自製地圖畫布；請改用原版 Google Maps 移交或取得合法車用向量授權。"
            )
        }
        return BackendRouteOutcome.BlockedByLicensingOrConfig(
            reason = "已檢查金鑰與合規狀態；此 PoC 版本未打包專有 Google Maps SDK 以維持 AGPL-3.0-only 授權純淨性。"
        )
    }

    companion object {
        /**
         * Standard Google Encoded Polyline Algorithm Format decoder (public algorithm).
         */
        fun decodeEncodedPolyline(encoded: String): List<GeoPoint> {
            val poly = ArrayList<GeoPoint>()
            var index = 0
            val len = encoded.length
            var lat = 0
            var lng = 0

            while (index < len) {
                var b: Int
                var shift = 0
                var result = 0
                do {
                    b = encoded[index++].code - 63
                    result = result or ((b and 0x1f) shl shift)
                    shift += 5
                } while (b >= 0x20 && index < len)
                val dLat = if ((result and 1) != 0) (result shr 1).inv() else (result shr 1)
                lat += dLat

                shift = 0
                result = 0
                while (index < len) {
                    b = encoded[index++].code - 63
                    result = result or ((b and 0x1f) shl shift)
                    shift += 5
                    if (b < 0x20) break
                }
                val dLng = if ((result and 1) != 0) (result shr 1).inv() else (result shr 1)
                lng += dLng

                poly.add(GeoPoint(lat / 1E5, lng / 1E5))
            }
            return poly
        }
    }
}
