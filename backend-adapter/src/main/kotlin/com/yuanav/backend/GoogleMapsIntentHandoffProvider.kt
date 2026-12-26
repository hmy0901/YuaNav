/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.backend

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.yuanav.linkresolver.ResolvedDestination
import com.yuanav.linkresolver.TravelMode
import com.yuanav.navigation.DataMode
import com.yuanav.navigation.GeoPoint
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * Official, zero-cost, zero-API-key Google Maps handoff provider.
 * Uses documented Android `google.navigation:` Intent or Universal Maps URLs.
 * Clearly declares that this launches original Google Maps rather than custom re-rendering.
 */
class GoogleMapsIntentHandoffProvider : NavigationBackendProvider {
    override val capabilities = BackendCapabilities(
        providerId = "google_maps_intent_handoff",
        displayNameZhTw = "原版 Google Maps 官方導航移交（備案）",
        displayNameEn = "Official Google Maps Intent Handoff (Fallback)",
        dataMode = DataMode.GOOGLE_MAPS_HANDOFF,
        isSimulated = false,
        requiresApiKey = false,
        requiresBillingAccount = false,
        requiresOriginalGoogleMaps = true,
        providesRawVectorTopology = false,
        providesRealTimeTraffic = true,
        providesTurnByTurnSteps = true,
        licenseNotice = "使用 Google 官方公開 Android Intent / Maps URLs，零付費、免 API Key；由原版 Google Maps 前景導航，非 YuaNav 自繪。"
    )

    override suspend fun requestRoute(
        origin: GeoPoint?,
        destination: ResolvedDestination
    ): BackendRouteOutcome {
        val uri = buildNavigationUri(destination)
        return BackendRouteOutcome.HandoffRequired(
            intentUri = uri,
            targetPackage = GOOGLE_MAPS_PACKAGE,
            explanation = "透過官方 Google Maps Intent 啟動原版導航（不修改 APK、不需 API Key）"
        )
    }

    companion object {
        const val GOOGLE_MAPS_PACKAGE = "com.google.android.apps.maps"

        fun buildNavigationUri(destination: ResolvedDestination): String {
            val pin = destination.pinCoordinate
            if (destination.isRouteShare && !destination.waypoints.isEmpty()) {
                val destParam = pin?.let { "${it.lat},${it.lng}" }
                    ?: urlEncode(destination.query ?: destination.label ?: "")
                val wpParam = destination.waypoints.joinToString("|") { urlEncode(it) }
                val mode = when (destination.travelMode) {
                    TravelMode.WALKING -> "walking"
                    TravelMode.BICYCLING -> "bicycling"
                    TravelMode.TRANSIT -> "transit"
                    TravelMode.TWO_WHEELER -> "two-wheeler"
                    else -> "driving"
                }
                return "https://www.google.com/maps/dir/?api=1&destination=$destParam&waypoints=$wpParam&travelmode=$mode"
            }

            if (pin != null) {
                return "google.navigation:q=${pin.lat},${pin.lng}&mode=d"
            }
            val queryText = destination.query ?: destination.label ?: ""
            return "google.navigation:q=${urlEncode(queryText)}&mode=d"
        }

        fun launchInGoogleMaps(context: Context, uriString: String): Boolean {
            val uri = Uri.parse(uriString)
            val targeted = Intent(Intent.ACTION_VIEW, uri).apply {
                setPackage(GOOGLE_MAPS_PACKAGE)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            return try {
                if (targeted.resolveActivity(context.packageManager) != null) {
                    context.startActivity(targeted)
                    true
                } else {
                    val fallback = Intent(Intent.ACTION_VIEW, uri).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(fallback)
                    true
                }
            } catch (_: Exception) {
                false
            }
        }

        private fun urlEncode(value: String): String =
            URLEncoder.encode(value, StandardCharsets.UTF_8.name())
    }
}
