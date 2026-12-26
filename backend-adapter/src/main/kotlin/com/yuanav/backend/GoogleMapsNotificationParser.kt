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
 * Pure best-effort parser for public Android notifications posted by `com.google.android.apps.maps`.
 *
 * Explicit limitations (documented in ADR-001 & research report):
 * - No official Google notification schema; format may change across Google Maps versions.
 * - Maneuver icon inside RemoteViews is opaque; only textual cues are parsed without guessing.
 * - Missing fields (e.g., following turn, current road, exact speed limit) are ALWAYS left null ("未知").
 */
object GoogleMapsNotificationParser {
    private val DISTANCE_METERS_REGEX = Regex("""(\d+(?:\.\d+)?)\s*(公尺|m|公里|km)""", RegexOption.IGNORE_CASE)
    private val ETA_DURATION_REGEX = Regex("""(\d+)\s*(分鐘|min|小時|hr)""", RegexOption.IGNORE_CASE)

    data class ParsedNotificationGuidance(
        val nextRoadOrTitle: String?,
        val distanceMeters: Int?,
        val maneuver: ManeuverType,
        val remainingDurationSeconds: Int?,
        val rawTitle: String?,
        val rawText: String?,
        val rawSubText: String?
    )

    fun parse(title: String?, text: String?, subText: String?): ParsedNotificationGuidance {
        val combined = listOfNotNull(title, text).joinToString(" ").trim()
        val distM = DISTANCE_METERS_REGEX.find(combined)?.let { m ->
            val value = m.groupValues[1].toDoubleOrNull() ?: return@let null
            val unit = m.groupValues[2].lowercase()
            if (unit == "公里" || unit == "km") (value * 1000.0).toInt() else value.toInt()
        }

        val maneuver = when {
            combined.contains("迴轉") || combined.contains("U-turn", ignoreCase = true) -> ManeuverType.U_TURN_LEFT
            combined.contains("左轉") || combined.contains("Turn left", ignoreCase = true) -> ManeuverType.LEFT
            combined.contains("右轉") || combined.contains("Turn right", ignoreCase = true) -> ManeuverType.RIGHT
            combined.contains("靠左") || combined.contains("Keep left", ignoreCase = true) -> ManeuverType.SLIGHT_LEFT
            combined.contains("靠右") || combined.contains("Keep right", ignoreCase = true) -> ManeuverType.SLIGHT_RIGHT
            combined.contains("匝道") || combined.contains("Exit", ignoreCase = true) -> ManeuverType.RAMP_RIGHT
            combined.contains("圓環") || combined.contains("roundabout", ignoreCase = true) -> ManeuverType.ROUNDABOUT
            combined.contains("抵達") || combined.contains("Arrive", ignoreCase = true) -> ManeuverType.ARRIVE
            else -> ManeuverType.UNKNOWN // Never fabricate a turn direction!
        }

        val subCombined = subText ?: ""
        val remainingSec = ETA_DURATION_REGEX.find(subCombined)?.let { m ->
            val value = m.groupValues[1].toIntOrNull() ?: return@let null
            val unit = m.groupValues[2].lowercase()
            if (unit == "小時" || unit == "hr") value * 3600 else value * 60
        }

        return ParsedNotificationGuidance(
            nextRoadOrTitle = text?.takeIf { it.isNotBlank() } ?: title?.takeIf { it.isNotBlank() },
            distanceMeters = distM,
            maneuver = maneuver,
            remainingDurationSeconds = remainingSec,
            rawTitle = title,
            rawText = text,
            rawSubText = subText
        )
    }

    fun toSnapshot(parsed: ParsedNotificationGuidance, nowEpochMs: Long = System.currentTimeMillis()): NavigationSnapshot {
        return NavigationSnapshot(
            dataMode = DataMode.GOOGLE_MAPS_NOTIFICATION_COMPANION,
            providerDisplayName = "Google Maps 通知輔助面板（備案）",
            isSimulated = false,
            routingState = RoutingState.ACTIVE,
            gpsStatus = GpsStatus.Locked(10f),
            networkStatus = NetworkStatus.ONLINE,
            topologyQuality = TopologyQuality.UNAVAILABLE,
            currentRoadName = null, // Not reliably exposed in notification extras -> rendered as "未知"
            nextTurn = TurnGuidance(
                maneuver = parsed.maneuver,
                roadName = parsed.nextRoadOrTitle,
                distanceMeters = parsed.distanceMeters,
                instructionText = parsed.rawTitle
            ),
            followingTurn = null, // Not exposed in notification -> hidden, never fabricated
            remainingDurationSeconds = parsed.remainingDurationSeconds,
            remainingDistanceMeters = null,
            etaEpochMs = parsed.remainingDurationSeconds?.let { nowEpochMs + it * 1000L },
            speedMps = null,
            headingDegrees = null,
            vehiclePosition = null,
            currentRouteSegmentIndex = 0,
            activeRoute = null,
            attributionText = "Google Maps 系統通知輔助（非原生重繪；部分欄位未知）",
            statusBanner = "通知輔助備案：資料取自原版 Google Maps 公開通知，缺少道路拓撲與部分轉彎欄位"
        )
    }
}
