/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.navigation.web

import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

enum class WebNavigationDecision {
    ALLOW_IN_WEBVIEW,
    EXTERNAL_APP_JUMP_ATTEMPT,
    BLOCK_UNTRUSTED
}

enum class WebLayoutPreference {
    MOBILE_DEFAULT,
    DESKTOP_WIDE
}

data class WebHostUrlSpec(
    val url: String,
    val isDirectionsPreview: Boolean,
    val appliedLanguageTag: String?
)

/**
 * Strict security & official-domain allowlist for the isolated Google Maps WebView module.
 *
 * Security invariants:
 * - HTTPS only (blocks http://, file://, content://, javascript:, data: top-level navigations).
 * - Top-level pages restricted strictly to official Google Maps web origins.
 * - Geolocation origin permission restricted strictly to verified Google Maps HTTPS origins.
 * - External app jumps (intent://, google.navigation:, geo:, market://) are detected explicitly
 *   and surfaced honestly so WebView NEVER silently fails or falsely claims embedded turn-by-turn.
 * - Zero JS bridge, zero credential/cookie extraction, zero scraping, zero API key billing.
 */
object GoogleMapsWebSecurityPolicy {

    private val ALLOWED_PAGE_HOSTS = setOf(
        "www.google.com",
        "www.google.com.tw",
        "maps.google.com",
        "maps.google.com.tw",
        "google.com",
        "google.com.tw",
        "maps.app.goo.gl",
        "goo.gl",
        "consent.google.com",
        "consent.google.com.tw"
    )

    private val ALLOWED_GEOLOCATION_ORIGINS = setOf(
        "https://www.google.com",
        "https://www.google.com.tw",
        "https://maps.google.com",
        "https://maps.google.com.tw",
        "https://google.com",
        "https://google.com.tw"
    )

    private val ALLOWED_SUBRESOURCE_SUFFIXES = listOf(
        ".google.com",
        ".gstatic.com",
        ".googleapis.com",
        ".ggpht.com",
        ".googleusercontent.com"
    )

    private val EXTERNAL_APP_SCHEMES = setOf(
        "intent",
        "google.navigation",
        "geo",
        "market",
        "comgooglemaps"
    )

    fun evaluateTopLevelNavigation(rawUrl: String?): WebNavigationDecision {
        if (rawUrl.isNullOrBlank() || rawUrl.length > 4096) return WebNavigationDecision.BLOCK_UNTRUSTED
        val trimmed = rawUrl.trim()
        val schemeEnd = trimmed.indexOf(':')
        if (schemeEnd <= 0) return WebNavigationDecision.BLOCK_UNTRUSTED
        val scheme = trimmed.substring(0, schemeEnd).lowercase()

        if (scheme in EXTERNAL_APP_SCHEMES) {
            return WebNavigationDecision.EXTERNAL_APP_JUMP_ATTEMPT
        }
        if (scheme != "https") {
            return WebNavigationDecision.BLOCK_UNTRUSTED
        }

        val uri = try {
            URI(trimmed)
        } catch (_: Exception) {
            return WebNavigationDecision.BLOCK_UNTRUSTED
        }
        val host = uri.host?.lowercase() ?: return WebNavigationDecision.BLOCK_UNTRUSTED
        if (host !in ALLOWED_PAGE_HOSTS) {
            return WebNavigationDecision.BLOCK_UNTRUSTED
        }

        val path = uri.rawPath.orEmpty()
        // For general google.com / google.com.tw / goo.gl, restrict strictly to Maps or consent paths
        if (host == "www.google.com" || host == "google.com" ||
            host == "www.google.com.tw" || host == "google.com.tw"
        ) {
            val allowedPath = path.startsWith("/maps") ||
                path == "/" ||
                path.startsWith("/sorry") ||
                path.startsWith("/consent")
            if (!allowedPath) return WebNavigationDecision.BLOCK_UNTRUSTED
        }
        if (host == "goo.gl" && !path.startsWith("/maps")) {
            return WebNavigationDecision.BLOCK_UNTRUSTED
        }
        return WebNavigationDecision.ALLOW_IN_WEBVIEW
    }

    fun isAllowedSubresourceUrl(rawUrl: String?): Boolean {
        if (rawUrl.isNullOrBlank()) return false
        val uri = try {
            URI(rawUrl.trim())
        } catch (_: Exception) {
            return false
        }
        if (uri.scheme?.lowercase() != "https") return false
        val host = uri.host?.lowercase() ?: return false
        return host in ALLOWED_PAGE_HOSTS || ALLOWED_SUBRESOURCE_SUFFIXES.any { host.endsWith(it) }
    }

    fun isTrustedGeolocationOrigin(origin: String?): Boolean {
        if (origin.isNullOrBlank()) return false
        val normalized = origin.trim().trimEnd('/').lowercase()
        return normalized in ALLOWED_GEOLOCATION_ORIGINS
    }

    /**
     * Maps YuaNav's per-app language tag to Google Maps' official public `hl` query parameter.
     */
    fun toOfficialGoogleMapsHl(appLanguageTag: String?): String? = when (appLanguageTag?.lowercase()) {
        "zh-tw", "zh-hant", "zh-hant-tw" -> "zh-TW"
        "zh-cn", "zh-hans", "zh-hans-cn" -> "zh-CN"
        "en", "en-us", "en-gb" -> "en"
        else -> null
    }

    /**
     * Builds an official Google Maps Directions URL (Maps URLs universal standard, free, no API key).
     * Note: Official Google docs specify `dir_action=navigate` falls back to interactive route preview
     * inside mobile WebView / desktop web rather than native turn-by-turn guidance.
     */
    fun buildDirectionsUrl(
        destinationQuery: String,
        originLatLng: Pair<Double, Double>? = null,
        appLanguageTag: String? = null
    ): WebHostUrlSpec {
        val encDest = URLEncoder.encode(destinationQuery.trim(), StandardCharsets.UTF_8.name())
        val sb = StringBuilder("https://www.google.com/maps/dir/?api=1&destination=").append(encDest)
        if (originLatLng != null) {
            sb.append("&origin=").append(originLatLng.first).append(",").append(originLatLng.second)
        }
        sb.append("&travelmode=driving&dir_action=navigate")
        val hl = toOfficialGoogleMapsHl(appLanguageTag)
        if (hl != null) {
            sb.append("&hl=").append(hl)
        }
        return WebHostUrlSpec(
            url = sb.toString(),
            isDirectionsPreview = true,
            appliedLanguageTag = hl
        )
    }

    /**
     * Builds an official Google Maps search/place overview URL (free, no API key).
     */
    fun buildDefaultOverviewUrl(appLanguageTag: String? = null): WebHostUrlSpec {
        val hl = toOfficialGoogleMapsHl(appLanguageTag)
        val url = if (hl != null) {
            "https://www.google.com/maps/?hl=$hl"
        } else {
            "https://www.google.com/maps/"
        }
        return WebHostUrlSpec(url = url, isDirectionsPreview = false, appliedLanguageTag = hl)
    }

    /**
     * Clamps WebView HTML textZoom to the three verified presets (100%, 125%, 150%).
     * Important honest limitation: scales Google Maps HTML UI controls & step lists, NOT WebGL tile road labels.
     */
    fun clampWebTextZoom(percent: Int): Int = when {
        percent >= 140 -> 150
        percent >= 115 -> 125
        else -> 100
    }
}
