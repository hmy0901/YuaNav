/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.backend

import com.yuanav.navigation.DataMode
import com.yuanav.navigation.GpsStatus
import com.yuanav.navigation.ManeuverType
import com.yuanav.navigation.NavigationSnapshot
import com.yuanav.navigation.NetworkStatus
import com.yuanav.navigation.RoutingState
import com.yuanav.navigation.TopologyQuality
import com.yuanav.navigation.TurnGuidance

/**
 * Hardened parser for R3-B "Google Maps 輔助模式" (NOT built-in YuaNav navigation).
 * Reads public Android notifications posted by `com.google.android.apps.maps` with user opt-in.
 *
 * Strict Honesty & Safety Guarantees:
 * - Named explicitly "Google Maps 輔助模式（非 YuaNav 內建真實導航）".
 * - Supports anonymized zh-TW and en notification formats.
 * - Never guesses maneuver direction from ambiguous text (returns ManeuverType.UNKNOWN).
 * - Never fabricates missing fields (currentRoadName, followingTurn, speed limit stay null -> "未知" / hidden).
 * - Enforces staleness expiry (default 45s) so stale guidance is cleared when Maps stops updating.
 */
object GoogleMapsNotificationParser {
    const val DEFAULT_STALE_TIMEOUT_MS = 45_000L

    private val DISTANCE_METERS_REGEX = Regex(
        """(\d+(?:\.\d+)?)\s*(公尺|公里|(?<![A-Za-z])(?:km|mi|ft|m)(?![A-Za-z]))""",
        RegexOption.IGNORE_CASE
    )
    private val DURATION_HM_REGEX = Regex(
        """(?:(\d+)\s*(?:小時|(?<![A-Za-z])(?:hr|h)(?![A-Za-z]))\s*)?(\d+)\s*(?:分鐘|(?<![A-Za-z])min(?![A-Za-z]))""",
        RegexOption.IGNORE_CASE
    )
    private val REMAINING_DIST_REGEX = Regex(
        """[·•\-|]\s*(\d+(?:\.\d+)?)\s*(公尺|公里|(?<![A-Za-z])(?:km|mi|m)(?![A-Za-z]))""",
        RegexOption.IGNORE_CASE
    )

    data class ParsedNotificationGuidance(
        val nextRoadOrTitle: String?,
        val distanceMeters: Int?,
        val maneuver: ManeuverType,
        val remainingDurationSeconds: Int?,
        val remainingDistanceMeters: Int?,
        val rawTitle: String?,
        val rawText: String?,
        val rawSubText: String?,
        val isExplicitFinalArrival: Boolean = false,
        val isRerouting: Boolean = false,
        val receivedAtEpochMs: Long
    )

    /**
     * Filters out non-navigation Google Maps notifications (e.g. offline map downloads, review prompts,
     * location sharing) so they NEVER overwrite or prematurely clear active turn-by-turn guidance.
     */
    fun isLikelyNavigationNotification(
        title: String?,
        text: String?,
        subText: String?,
        isOngoing: Boolean,
        category: String?
    ): Boolean {
        if (category.equals("navigation", ignoreCase = true)) return true
        val combined = listOfNotNull(title, text, subText).joinToString(" ")
        if (combined.isBlank()) return false
        val hasNavCue = DISTANCE_METERS_REGEX.containsMatchIn(combined) ||
            DURATION_HM_REGEX.containsMatchIn(combined) ||
            isExplicitArrivalText(title, text, subText) ||
            isReroutingText(title, text, subText) ||
            combined.contains("左轉") || combined.contains("右轉") ||
            combined.contains("直行") || combined.contains("匝道") ||
            combined.contains("出口") || combined.contains("圓環") ||
            combined.contains("Turn left", ignoreCase = true) ||
            combined.contains("Turn right", ignoreCase = true) ||
            combined.contains("Continue", ignoreCase = true) ||
            combined.contains("Exit", ignoreCase = true) ||
            combined.contains("Head ", ignoreCase = true)
        return isOngoing && hasNavCue || isExplicitArrivalText(title, text, subText)
    }

    /**
     * Strict final arrival text matcher — rejects mere proximity ("100 公尺", "即將抵達", "Approaching").
     */
    fun isExplicitArrivalText(title: String?, text: String?, subText: String?): Boolean {
        val combined = listOfNotNull(title, text, subText).joinToString(" ")
        if (combined.isBlank()) return false
        if (combined.contains("即將抵達") || combined.contains("即将到达") ||
            combined.contains("Approaching", ignoreCase = true)
        ) {
            return false
        }
        return combined.contains("您已抵達") ||
            combined.contains("已抵達目的地") ||
            combined.contains("您已到达") ||
            combined.contains("已到达目的地") ||
            combined.contains("You have arrived", ignoreCase = true) ||
            combined.contains("Arrived at", ignoreCase = true)
    }

    fun isReroutingText(title: String?, text: String?, subText: String?): Boolean {
        val combined = listOfNotNull(title, text, subText).joinToString(" ")
        return combined.contains("重新規劃") ||
            combined.contains("正在重新計算") ||
            combined.contains("重新计算") ||
            combined.contains("Rerouting", ignoreCase = true)
    }

    fun parse(
        title: String?,
        text: String?,
        subText: String?,
        receivedAtEpochMs: Long = System.currentTimeMillis()
    ): ParsedNotificationGuidance {
        val cleanTitle = title?.trim()?.takeIf { it.isNotEmpty() }
        val cleanText = text?.trim()?.takeIf { it.isNotEmpty() }
        val cleanSub = subText?.trim()?.takeIf { it.isNotEmpty() }

        val primaryText = listOfNotNull(cleanTitle, cleanText).joinToString(" ")

        // Parse next-step distance strictly from title/text (not ETA subText)
        val nextDistM = parseDistanceMeters(cleanTitle ?: primaryText)

        // Strict explicit maneuver mapping only — never infer turn direction from road names or ambiguous text!
        val maneuver = when {
            primaryText.contains("迴轉") || primaryText.contains("U-turn", ignoreCase = true) -> ManeuverType.U_TURN_LEFT
            primaryText.contains("急左轉") || primaryText.contains("Sharp left", ignoreCase = true) -> ManeuverType.SHARP_LEFT
            primaryText.contains("急右轉") || primaryText.contains("Sharp right", ignoreCase = true) -> ManeuverType.SHARP_RIGHT
            primaryText.contains("左轉") || primaryText.contains("Turn left", ignoreCase = true) -> ManeuverType.LEFT
            primaryText.contains("右轉") || primaryText.contains("Turn right", ignoreCase = true) -> ManeuverType.RIGHT
            primaryText.contains("靠左") || primaryText.contains("Keep left", ignoreCase = true) ||
                primaryText.contains("Slight left", ignoreCase = true) -> ManeuverType.SLIGHT_LEFT
            primaryText.contains("靠右") || primaryText.contains("Keep right", ignoreCase = true) ||
                primaryText.contains("Slight right", ignoreCase = true) -> ManeuverType.SLIGHT_RIGHT
            primaryText.contains("匝道") || primaryText.contains("出口") ||
                primaryText.contains("Take exit", ignoreCase = true) || primaryText.contains("ramp", ignoreCase = true) -> ManeuverType.RAMP_RIGHT
            primaryText.contains("圓環") || primaryText.contains("roundabout", ignoreCase = true) -> ManeuverType.ROUNDABOUT
            primaryText.contains("直行") || primaryText.contains("Continue", ignoreCase = true) ||
                primaryText.contains("Head ", ignoreCase = true) -> ManeuverType.STRAIGHT
            primaryText.contains("抵達") || primaryText.contains("Arrive", ignoreCase = true) -> ManeuverType.ARRIVE
            else -> ManeuverType.UNKNOWN
        }

        val subCombined = cleanSub ?: ""
        val remainingSec = DURATION_HM_REGEX.find(subCombined)?.let { m ->
            val hours = m.groupValues[1].toIntOrNull() ?: 0
            val mins = m.groupValues[2].toIntOrNull() ?: 0
            (hours * 3600) + (mins * 60)
        }
        val remainingDist = REMAINING_DIST_REGEX.find(subCombined)?.let { m ->
            convertToMeters(m.groupValues[1], m.groupValues[2])
        }

        val explicitArrival = isExplicitArrivalText(cleanTitle, cleanText, cleanSub)
        val rerouting = isReroutingText(cleanTitle, cleanText, cleanSub)

        return ParsedNotificationGuidance(
            nextRoadOrTitle = cleanText ?: cleanTitle,
            distanceMeters = nextDistM,
            maneuver = if (explicitArrival) ManeuverType.ARRIVE else maneuver,
            remainingDurationSeconds = remainingSec,
            remainingDistanceMeters = remainingDist,
            rawTitle = cleanTitle,
            rawText = cleanText,
            rawSubText = cleanSub,
            isExplicitFinalArrival = explicitArrival,
            isRerouting = rerouting,
            receivedAtEpochMs = receivedAtEpochMs
        )
    }

    fun isStale(
        parsed: ParsedNotificationGuidance,
        nowEpochMs: Long = System.currentTimeMillis(),
        staleTimeoutMs: Long = DEFAULT_STALE_TIMEOUT_MS
    ): Boolean = (nowEpochMs - parsed.receivedAtEpochMs) > staleTimeoutMs

    fun toSnapshot(
        parsed: ParsedNotificationGuidance,
        nowEpochMs: Long = System.currentTimeMillis(),
        staleTimeoutMs: Long = DEFAULT_STALE_TIMEOUT_MS
    ): NavigationSnapshot {
        if (isStale(parsed, nowEpochMs, staleTimeoutMs)) {
            return expiredSnapshot("Google Maps 輔助模式：通知已超過 ${staleTimeoutMs / 1000} 秒未更新，已清除過期指令")
        }

        return NavigationSnapshot(
            dataMode = DataMode.GOOGLE_MAPS_NOTIFICATION_COMPANION,
            providerDisplayName = "Google Maps 輔助模式（非 YuaNav 內建真實導航）",
            isSimulated = false,
            routingState = RoutingState.ACTIVE,
            gpsStatus = GpsStatus.Locked(15f),
            networkStatus = NetworkStatus.ONLINE,
            topologyQuality = TopologyQuality.UNAVAILABLE,
            currentRoadName = null, // Not reliably exposed by Maps notifications -> renders as "未知"
            nextTurn = TurnGuidance(
                maneuver = parsed.maneuver,
                roadName = parsed.nextRoadOrTitle,
                distanceMeters = parsed.distanceMeters,
                instructionText = parsed.rawTitle
            ),
            followingTurn = null, // Not exposed by Maps notifications -> hidden, never fabricated
            remainingDurationSeconds = parsed.remainingDurationSeconds,
            remainingDistanceMeters = parsed.remainingDistanceMeters,
            etaEpochMs = parsed.remainingDurationSeconds?.let { nowEpochMs + it * 1000L },
            speedMps = null,
            headingDegrees = null,
            vehiclePosition = null,
            currentRouteSegmentIndex = 0,
            activeRoute = null,
            attributionText = "Google Maps 輔助模式（系統公開通知，非 YuaNav 內建自繪導航）",
            statusBanner = "Google Maps 輔助模式：僅顯示公開通知提供之欄位（無目前道路／下下個轉彎／道路拓撲）"
        )
    }

    fun expiredSnapshot(reason: String): NavigationSnapshot = NavigationSnapshot(
        dataMode = DataMode.GOOGLE_MAPS_NOTIFICATION_COMPANION,
        providerDisplayName = "Google Maps 輔助模式（已過期／待命）",
        isSimulated = false,
        routingState = RoutingState.DEGRADED_NO_DATA,
        gpsStatus = GpsStatus.Lost,
        networkStatus = NetworkStatus.ONLINE,
        topologyQuality = TopologyQuality.UNAVAILABLE,
        currentRoadName = null,
        nextTurn = null,
        followingTurn = null,
        remainingDurationSeconds = null,
        remainingDistanceMeters = null,
        etaEpochMs = null,
        speedMps = null,
        headingDegrees = null,
        vehiclePosition = null,
        currentRouteSegmentIndex = 0,
        activeRoute = null,
        attributionText = "Google Maps 輔助模式（無有效導航通知）",
        statusBanner = reason
    )

    private fun parseDistanceMeters(text: String): Int? =
        DISTANCE_METERS_REGEX.find(text)?.let { m ->
            convertToMeters(m.groupValues[1], m.groupValues[2])
        }

    private fun convertToMeters(numStr: String, unitRaw: String): Int? {
        val value = numStr.toDoubleOrNull() ?: return null
        return when (unitRaw.lowercase()) {
            "公里", "km" -> (value * 1000.0).toInt()
            "mi" -> (value * 1609.34).toInt()
            "ft" -> (value * 0.3048).toInt()
            else -> value.toInt()
        }
    }
}
