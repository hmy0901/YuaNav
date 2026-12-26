/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.linkresolver

import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.TimeUnit

sealed class RedirectStep {
    data class Redirect(val location: String, val statusCode: Int) : RedirectStep()
    data class FinalResponse(val statusCode: Int) : RedirectStep()
    data class NetworkError(val message: String) : RedirectStep()
}

interface HttpRedirectClient {
    suspend fun probeRedirect(url: String): RedirectStep
}

/**
 * Safe OkHttp redirect prober: disables automatic redirects, applies strict timeouts,
 * and never downloads full response bodies.
 */
class OkHttpRedirectClient(
    timeoutSeconds: Long = 5L
) : HttpRedirectClient {
    private val client = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(timeoutSeconds, TimeUnit.SECONDS)
        .readTimeout(timeoutSeconds, TimeUnit.SECONDS)
        .writeTimeout(timeoutSeconds, TimeUnit.SECONDS)
        .callTimeout(timeoutSeconds + 2L, TimeUnit.SECONDS)
        .build()

    override suspend fun probeRedirect(url: String): RedirectStep {
        return try {
            val headReq = Request.Builder()
                .url(url)
                .head()
                .header("User-Agent", "YuaNav/0.1 (Android Headunit LinkResolver)")
                .build()
            client.newCall(headReq).execute().use { resp ->
                if (resp.code in 300..399) {
                    val loc = resp.header("Location")
                    if (!loc.isNullOrBlank()) return RedirectStep.Redirect(loc, resp.code)
                }
                if (resp.code != 405 && resp.code != 400) {
                    return RedirectStep.FinalResponse(resp.code)
                }
            }
            // Some shorteners reject HEAD; fallback to minimal ranged GET without reading body.
            val getReq = Request.Builder()
                .url(url)
                .get()
                .header("Range", "bytes=0-0")
                .header("User-Agent", "YuaNav/0.1 (Android Headunit LinkResolver)")
                .build()
            client.newCall(getReq).execute().use { resp ->
                if (resp.code in 300..399) {
                    val loc = resp.header("Location")
                    if (!loc.isNullOrBlank()) return RedirectStep.Redirect(loc, resp.code)
                }
                RedirectStep.FinalResponse(resp.code)
            }
        } catch (e: IOException) {
            RedirectStep.NetworkError(e.message ?: "Network error")
        }
    }
}

/**
 * Resolves raw Android ACTION_SEND Google Maps text & URLs on the Headunit.
 * Strictly avoids mistaking viewport center (@lat,lng,z) for destination coordinates.
 */
class GoogleMapsLinkResolver(
    private val redirectClient: HttpRedirectClient = OkHttpRedirectClient()
) {
    companion object {
        private val URL_EXTRACT_REGEX = Regex("""https?://[^\s<>"'()]+""", RegexOption.IGNORE_CASE)
        private val PIN_3D_4D_REGEX = Regex("""!3d(-?\d+(?:\.\d+)?)!4d(-?\d+(?:\.\d+)?)""")
        private val VIEWPORT_AT_REGEX = Regex("""@(-?\d+(?:\.\d+)?),(-?\d+(?:\.\d+)?)(?:,[\d.]+[a-zA-Z]*)?""")
        private val COORD_PAIR_REGEX = Regex("""^\s*(-?\d+(?:\.\d+)?)\s*,\s*(-?\d+(?:\.\d+)?)\s*$""")
        private val PLACE_PATH_REGEX = Regex("""/maps/place/([^/?#]+)""")
        private val DIR_PATH_REGEX = Regex("""/maps/dir/([^?#]+)""")
        private val SHORTENER_HOSTS = setOf("maps.app.goo.gl", "goo.gl", "g.co")
    }

    data class ExtractedShareInput(
        val rawUrl: String?,
        val titleHint: String?
    )

    fun extractShareInput(rawText: String, explicitUrl: String? = null): ExtractedShareInput {
        val candidateUrl = explicitUrl?.trim()?.takeIf { it.isNotEmpty() }
            ?: URL_EXTRACT_REGEX.find(rawText)?.value?.trimEnd('.', ',', ';', ')', ']')

        val titleHint = rawText
            .lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && (candidateUrl == null || !it.contains(candidateUrl)) }
            .firstOrNull()
            ?.take(160)

        return ExtractedShareInput(rawUrl = candidateUrl, titleHint = titleHint)
    }

    suspend fun resolve(rawText: String, explicitUrl: String? = null): LinkResolutionResult {
        if (rawText.length > UrlSecurityValidator.MAX_RAW_INPUT_LENGTH) {
            return LinkResolutionResult.RejectedSecurity(
                reason = "Shared text exceeds max length (${rawText.length})",
                blockedUrl = rawText.take(128)
            )
        }

        val extracted = extractShareInput(rawText, explicitUrl)
        val initialUrl = extracted.rawUrl
            ?: return LinkResolutionResult.Failed(
                reason = "未在分享內容中找到網址",
                originalInput = rawText.take(256),
                fallbackOpenInGoogleMapsUrl = null
            )

        val initialCheck = UrlSecurityValidator.validateUrl(initialUrl)
        val startUri = when (initialCheck) {
            is UrlSecurityValidator.ValidationOutcome.Allowed -> initialCheck.normalizedUri
            is UrlSecurityValidator.ValidationOutcome.ConsentGate -> {
                return LinkResolutionResult.NeedsConfirmation(
                    reason = "連結指向同意頁面，請確認或改以原版 Google Maps 開啟",
                    destination = null,
                    originalUrl = initialUrl,
                    finalUrl = initialUrl,
                    fallbackOpenInGoogleMapsUrl = initialUrl
                )
            }
            is UrlSecurityValidator.ValidationOutcome.Rejected -> {
                return LinkResolutionResult.RejectedSecurity(initialCheck.reason, initialUrl)
            }
        }

        var currentUri = startUri
        var redirectCount = 0
        var networkFailed = false
        var networkErrorMsg: String? = null

        while (needsRedirectExpansion(currentUri)) {
            if (redirectCount >= UrlSecurityValidator.MAX_REDIRECT_HOPS) {
                return LinkResolutionResult.RejectedSecurity(
                    reason = "Redirect limit exceeded (>${UrlSecurityValidator.MAX_REDIRECT_HOPS})",
                    blockedUrl = currentUri.toString()
                )
            }
            when (val step = redirectClient.probeRedirect(currentUri.toString())) {
                is RedirectStep.Redirect -> {
                    val resolvedNext = try {
                        currentUri.resolve(step.location).toString()
                    } catch (e: Exception) {
                        return LinkResolutionResult.RejectedSecurity("Invalid redirect target: ${step.location}", step.location)
                    }
                    when (val hopCheck = UrlSecurityValidator.validateUrl(resolvedNext)) {
                        is UrlSecurityValidator.ValidationOutcome.Allowed -> {
                            currentUri = hopCheck.normalizedUri
                            redirectCount++
                        }
                        is UrlSecurityValidator.ValidationOutcome.ConsentGate -> {
                            // Try extracting continue=... query parameter if it points back to valid Google Maps URL
                            val continued = parseQueryParams(hopCheck.uri)["continue"]
                            if (continued != null) {
                                val contCheck = UrlSecurityValidator.validateUrl(continued)
                                if (contCheck is UrlSecurityValidator.ValidationOutcome.Allowed) {
                                    currentUri = contCheck.normalizedUri
                                    redirectCount++
                                    continue
                                }
                            }
                            return LinkResolutionResult.NeedsConfirmation(
                                reason = "短網址導向地區同意頁面，請確認或以原版 Google Maps 開啟",
                                destination = extracted.titleHint?.let {
                                    ResolvedDestination(it, null, null, null, it, null)
                                },
                                originalUrl = initialUrl,
                                finalUrl = resolvedNext,
                                fallbackOpenInGoogleMapsUrl = initialUrl
                            )
                        }
                        is UrlSecurityValidator.ValidationOutcome.Rejected -> {
                            return LinkResolutionResult.RejectedSecurity(hopCheck.reason, resolvedNext)
                        }
                    }
                }
                is RedirectStep.FinalResponse -> break
                is RedirectStep.NetworkError -> {
                    networkFailed = true
                    networkErrorMsg = step.message
                    break
                }
            }
        }

        if (networkFailed && isShortenerHost(currentUri)) {
            return LinkResolutionResult.NeedsConfirmation(
                reason = "無法展開短網址（網路錯誤：$networkErrorMsg），不猜測座標",
                destination = extracted.titleHint?.let {
                    ResolvedDestination(it, null, null, null, it, null)
                },
                originalUrl = initialUrl,
                finalUrl = currentUri.toString(),
                fallbackOpenInGoogleMapsUrl = initialUrl
            )
        }

        return parseGoogleMapsUri(
            finalUri = currentUri,
            originalUrl = initialUrl,
            titleHint = extracted.titleHint,
            redirectCount = redirectCount
        )
    }

    private fun needsRedirectExpansion(uri: URI): Boolean {
        val host = uri.host?.lowercase(Locale.ROOT) ?: return false
        if (host in SHORTENER_HOSTS) return true
        // Expand legacy maps.google.com/?q=... only if it lacks direct query/path info; otherwise parse locally!
        return false
    }

    private fun isShortenerHost(uri: URI): Boolean =
        (uri.host?.lowercase(Locale.ROOT) ?: "") in SHORTENER_HOSTS

    internal fun parseGoogleMapsUri(
        finalUri: URI,
        originalUrl: String,
        titleHint: String?,
        redirectCount: Int
    ): LinkResolutionResult {
        val fullStr = finalUri.toString()
        val path = finalUri.rawPath ?: ""
        val query = parseQueryParams(finalUri)

        // 1. Extract viewport hint (@lat,lng,z) strictly as viewportHint, NEVER as destination!
        val viewportHint = VIEWPORT_AT_REGEX.find(fullStr)?.let { m ->
            parseCoordinatePair(m.groupValues[1], m.groupValues[2])
        }

        // 2. Extract exact pin coordinates from !3d<lat>!4d<lng> (use last occurrence for multi-point /dir/ URLs)
        val exactPins = PIN_3D_4D_REGEX.findAll(fullStr).mapNotNull { m ->
            parseCoordinatePair(m.groupValues[1], m.groupValues[2])
        }.toList()

        // 3. Route Share: /maps/dir/?api=1&destination=... OR /maps/dir/<origin>/<dest>/...
        val isDirPath = path.startsWith("/maps/dir")
        if (isDirPath) {
            val destParam = query["destination"]?.takeIf { it.isNotBlank() }
            val originParam = query["origin"]?.takeIf { it.isNotBlank() }
            val waypointsParam = query["waypoints"]
                ?.split("|")
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                ?: emptyList()
            val travelMode = parseTravelMode(query["travelmode"])
            val placeId = query["destination_place_id"]

            if (destParam != null) {
                val coord = parseCoordinateText(destParam)
                val dest = ResolvedDestination(
                    label = titleHint ?: destParam,
                    pinCoordinate = coord ?: exactPins.lastOrNull(),
                    viewportHint = viewportHint,
                    placeId = placeId,
                    query = destParam,
                    origin = originParam,
                    waypoints = waypointsParam,
                    travelMode = travelMode,
                    isRouteShare = true
                )
                return LinkResolutionResult.Resolved(
                    destination = dest,
                    confidence = if (dest.pinCoordinate != null) ResolutionConfidence.EXACT_PIN else ResolutionConfidence.ROUTE_SPEC,
                    originalUrl = originalUrl,
                    finalUrl = fullStr,
                    redirectCount = redirectCount
                )
            }

            // Path-style /maps/dir/<origin>/<dest>/@...
            val dirMatch = DIR_PATH_REGEX.find(path)
            if (dirMatch != null) {
                val segments = dirMatch.groupValues[1]
                    .split("/")
                    .filter { it.isNotEmpty() && !it.startsWith("@") && !it.startsWith("data=") }
                    .map { decodeUrlComponent(it) }
                if (segments.size >= 2) {
                    val originStr = segments.first().takeIf { it.isNotBlank() }
                    val destStr = segments.last()
                    val wp = if (segments.size > 2) segments.subList(1, segments.size - 1) else emptyList()
                    val coord = parseCoordinateText(destStr) ?: exactPins.lastOrNull()
                    val dest = ResolvedDestination(
                        label = titleHint ?: destStr,
                        pinCoordinate = coord,
                        viewportHint = viewportHint,
                        placeId = null,
                        query = destStr,
                        origin = originStr,
                        waypoints = wp,
                        travelMode = travelMode,
                        isRouteShare = true
                    )
                    return LinkResolutionResult.Resolved(
                        destination = dest,
                        confidence = if (coord != null) ResolutionConfidence.EXACT_PIN else ResolutionConfidence.ROUTE_SPEC,
                        originalUrl = originalUrl,
                        finalUrl = fullStr,
                        redirectCount = redirectCount
                    )
                }
            }
        }

        // 4. Explicit query / q / destination parameters
        val qValue = (query["query"] ?: query["q"] ?: query["daddr"])?.trim()?.takeIf { it.isNotEmpty() }
        val placeId = query["query_place_id"] ?: query["ftid"] ?: query["cid"]
        val placePathName = PLACE_PATH_REGEX.find(path)?.groupValues?.getOrNull(1)
            ?.let { decodeUrlComponent(it) }
            ?.takeIf { it.isNotBlank() }

        val qCoord = qValue?.let { parseCoordinateText(it) }
        val placeNameCoord = placePathName?.let { parseCoordinateText(it) }
        val pinCoord = exactPins.lastOrNull() ?: qCoord ?: placeNameCoord

        val label = titleHint
            ?: placePathName?.takeIf { placeNameCoord == null }
            ?: qValue?.takeIf { qCoord == null }

        if (pinCoord != null) {
            val dest = ResolvedDestination(
                label = label ?: "${pinCoord.lat}, ${pinCoord.lng}",
                pinCoordinate = pinCoord,
                viewportHint = viewportHint,
                placeId = placeId,
                query = qValue ?: placePathName,
                origin = null
            )
            return LinkResolutionResult.Resolved(
                destination = dest,
                confidence = ResolutionConfidence.EXACT_PIN,
                originalUrl = originalUrl,
                finalUrl = fullStr,
                redirectCount = redirectCount
            )
        }

        if (label != null || placeId != null) {
            val dest = ResolvedDestination(
                label = label,
                pinCoordinate = null,
                viewportHint = viewportHint,
                placeId = placeId,
                query = qValue ?: placePathName,
                origin = null
            )
            return LinkResolutionResult.Resolved(
                destination = dest,
                confidence = ResolutionConfidence.PLACE_QUERY,
                originalUrl = originalUrl,
                finalUrl = fullStr,
                redirectCount = redirectCount
            )
        }

        // 5. Viewport-only URL (e.g. /maps/@25.033,121.565,15z) — DO NOT guess coordinates as destination!
        if (viewportHint != null) {
            return LinkResolutionResult.NeedsConfirmation(
                reason = "連結僅含地圖視角中心（@${viewportHint.lat}, ${viewportHint.lng}），不含明確目的地座標；為避免誤導航，請手動確認或以原版 Google Maps 開啟",
                destination = ResolvedDestination(
                    label = titleHint,
                    pinCoordinate = null,
                    viewportHint = viewportHint,
                    placeId = null,
                    query = null,
                    origin = null
                ),
                originalUrl = originalUrl,
                finalUrl = fullStr,
                fallbackOpenInGoogleMapsUrl = originalUrl
            )
        }

        return LinkResolutionResult.NeedsConfirmation(
            reason = "無法從此連結可靠解析目的地，請改以原版 Google Maps 開啟",
            destination = null,
            originalUrl = originalUrl,
            finalUrl = fullStr,
            fallbackOpenInGoogleMapsUrl = originalUrl
        )
    }

    private fun parseQueryParams(uri: URI): Map<String, String> {
        val raw = uri.rawQuery ?: return emptyMap()
        val map = LinkedHashMap<String, String>()
        for (pair in raw.split("&")) {
            if (pair.isEmpty()) continue
            val idx = pair.indexOf('=')
            if (idx <= 0) {
                map[decodeUrlComponent(pair)] = ""
            } else {
                val k = decodeUrlComponent(pair.substring(0, idx))
                val v = decodeUrlComponent(pair.substring(idx + 1))
                map[k] = v
            }
        }
        return map
    }

    private fun decodeUrlComponent(value: String): String =
        try {
            URLDecoder.decode(value.replace("+", "%20"), StandardCharsets.UTF_8.name())
        } catch (_: Exception) {
            value
        }

    private fun parseCoordinatePair(latStr: String, lngStr: String): GeoCoordinate? {
        val lat = latStr.toDoubleOrNull() ?: return null
        val lng = lngStr.toDoubleOrNull() ?: return null
        return GeoCoordinate(lat, lng).takeIf { it.isValid() }
    }

    private fun parseCoordinateText(text: String): GeoCoordinate? {
        val cleaned = text.removePrefix("loc:").trim()
        val m = COORD_PAIR_REGEX.matchEntire(cleaned) ?: return null
        return parseCoordinatePair(m.groupValues[1], m.groupValues[2])
    }

    private fun parseTravelMode(raw: String?): TravelMode = when (raw?.lowercase(Locale.ROOT)) {
        "driving", "d" -> TravelMode.DRIVING
        "walking", "w" -> TravelMode.WALKING
        "bicycling", "b" -> TravelMode.BICYCLING
        "transit", "r" -> TravelMode.TRANSIT
        "two-wheeler", "l" -> TravelMode.TWO_WHEELER
        else -> TravelMode.UNKNOWN
    }
}
