/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.linkresolver

data class GeoCoordinate(
    val lat: Double,
    val lng: Double
) {
    fun isValid(): Boolean =
        lat.isFinite() && lng.isFinite() &&
            lat in -90.0..90.0 && lng in -180.0..180.0 &&
            !(lat == 0.0 && lng == 0.0)
}

enum class TravelMode {
    DRIVING,
    WALKING,
    BICYCLING,
    TRANSIT,
    TWO_WHEELER,
    UNKNOWN
}

enum class ResolutionConfidence {
    EXACT_PIN,
    PLACE_QUERY,
    ROUTE_SPEC,
    VIEWPORT_ONLY_AMBIGUOUS,
    UNRESOLVABLE
}

data class ResolvedDestination(
    val label: String?,
    val pinCoordinate: GeoCoordinate?,
    val viewportHint: GeoCoordinate?,
    val placeId: String?,
    val query: String?,
    val origin: String?,
    val waypoints: List<String> = emptyList(),
    val travelMode: TravelMode = TravelMode.UNKNOWN,
    val isRouteShare: Boolean = false
)

sealed class LinkResolutionResult {
    data class Resolved(
        val destination: ResolvedDestination,
        val confidence: ResolutionConfidence,
        val originalUrl: String,
        val finalUrl: String,
        val redirectCount: Int
    ) : LinkResolutionResult()

    data class NeedsConfirmation(
        val reason: String,
        val destination: ResolvedDestination?,
        val originalUrl: String,
        val finalUrl: String,
        val fallbackOpenInGoogleMapsUrl: String
    ) : LinkResolutionResult()

    data class RejectedSecurity(
        val reason: String,
        val blockedUrl: String
    ) : LinkResolutionResult()

    data class Failed(
        val reason: String,
        val originalInput: String,
        val fallbackOpenInGoogleMapsUrl: String?
    ) : LinkResolutionResult()
}
