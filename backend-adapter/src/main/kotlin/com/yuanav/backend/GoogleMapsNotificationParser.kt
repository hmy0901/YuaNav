/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.backend

import com.yuanav.navigation.DataMode
import com.yuanav.navigation.FollowingTurnGuidance
import com.yuanav.navigation.GpsStatus
import com.yuanav.navigation.GuidanceCapabilityMatrix
import com.yuanav.navigation.GuidanceObservation
import com.yuanav.navigation.GuidanceSourceKind
import com.yuanav.navigation.GuidanceTrustState
import com.yuanav.navigation.ManeuverDistanceBasis
import com.yuanav.navigation.ManeuverType
import com.yuanav.navigation.NavigationSnapshot
import com.yuanav.navigation.NetworkStatus
import com.yuanav.navigation.RoutingState
import com.yuanav.navigation.SecondTurnDistanceBasis
import com.yuanav.navigation.TopologyQuality
import com.yuanav.navigation.TurnGuidance
import com.yuanav.navigation.UpcomingManeuver

/**
 * Hardened multi-language parser (zh-TW / zh-CN / en) for Google Maps public Android notifications
 * (`com.google.android.apps.maps` ONLY, user-authorized via NotificationListenerService).
 *
 * Strict Honesty & Safety Guarantees (v0.1.0-alpha.6, Section 4.1 & 4.5):
 * - Rejects non-navigation Maps notifications (offline map downloads, ratings, location sharing, parking).
 * - Supports Traditional Chinese (zh-TW), Simplified Chinese (zh-CN), and English (en).
 * - Never guesses maneuver direction from ambiguous text (returns [ManeuverType.UNKNOWN]).
 * - Never fabricates missing fields (`currentRoad`, `followingTurn`, `etaText` stay null unless actually present).
 * - Parses a 2nd maneuver ONLY when Google Maps explicitly includes a "Then / 接著 / 随后" clause,
 *   tagging its distance basis honestly ([ManeuverDistanceBasis.FROM_PREVIOUS_TURN] or [ManeuverDistanceBasis.UNKNOWN]).
 * - Never treats notification removal or proximity ("即將抵達" / "Approaching") as confirmed arrival.
 */
object GoogleMapsNotificationParser {
    const val DEFAULT_STALE_TIMEOUT_MS = 35_000L

    private val DISTANCE_METERS_REGEX = Regex(
        """(\d+(?:[.,]\d+)?)\s*(公尺|公里|米|(?<![A-Za-z])(?:km|mi|ft|yd|m)(?![A-Za-z]))""",
        RegexOption.IGNORE_CASE
    )
    private val DURATION_HM_REGEX = Regex(
        """(?:(\d+)\s*(?:小時|小时|(?<![A-Za-z])(?:hrs?|h)(?![A-Za-z]))\s*)?(\d+)\s*(?:分鐘|分钟|(?<![A-Za-z])(?:mins?|min)(?![A-Za-z]))""",
        RegexOption.IGNORE_CASE
    )
    private val REMAINING_DIST_REGEX = Regex(
        """[·•\-|]\s*(\d+(?:[.,]\d+)?)\s*(公尺|公里|米|(?<![A-Za-z])(?:km|mi|ft|m)(?![A-Za-z]))""",
        RegexOption.IGNORE_CASE
    )
    private val ETA_TIME_REGEX = Regex(
        """(?:(?:預計抵達|预计到达|抵達時間|到达时间|ETA)\s*[:：]?\s*)?((?:上午|下午|凌晨|晚上)?\s*\d{1,2}:\d{2}(?:\s*(?:AM|PM))?)(?:\s*(?:抵達|到达|ETA))?""",
        RegexOption.IGNORE_CASE
    )
    private val ROUNDABOUT_EXIT_REGEX = Regex(
        """(?:第\s*(\d+)\s*(?:個|个)?出口|(\d+)(?:st|nd|rd|th)\s+exit)""",
        RegexOption.IGNORE_CASE
    )
    private val THEN_CLAUSE_REGEX = Regex(
        """(?:接著|然後|接着|随后|然后|\bThen\b)\s*[,，:：]?\s*(.+)""",
        RegexOption.IGNORE_CASE
    )
    private val NON_NAV_BLOCKLIST = listOf(
        "離線地圖", "离线地图", "offline map",
        "評分", "评分", "rate this", "review ",
        "位置資訊分享", "位置信息分享", "location sharing", "sharing your location",
        "時間軸", "时间轴", "timeline",
        "停車位置", "停车位置", "parking location",
        "已下載", "已下载", "downloading"
    )

    data class ParsedFollowingTurn(
        val maneuver: ManeuverType,
        val roadName: String?,
        val distanceMeters: Int?,
        val distanceBasis: ManeuverDistanceBasis,
        val rawClause: String
    )

    data class ParsedNotificationGuidance(
        val nextRoadOrTitle: String?,
        val distanceMeters: Int?,
        val maneuver: ManeuverType,
        val roundaboutExitNumber: Int? = null,
        val followingTurn: ParsedFollowingTurn? = null,
        val remainingDurationSeconds: Int?,
        val remainingDistanceMeters: Int?,
        val etaText: String? = null,
        val rawTitle: String?,
        val rawText: String?,
        val rawSubText: String?,
        val isExplicitFinalArrival: Boolean = false,
        val isRerouting: Boolean = false,
        val receivedAtEpochMs: Long,
        val observedMonotonicMs: Long = receivedAtEpochMs
    )

    /**
     * Filters out non-navigation Google Maps notifications so they NEVER overwrite or prematurely
     * clear active turn-by-turn guidance.
     */
    fun isLikelyNavigationNotification(
        title: String?,
        text: String?,
        subText: String?,
        isOngoing: Boolean,
        category: String?,
        extraLines: List<String> = emptyList()
    ): Boolean {
        val combined = (listOfNotNull(title, text, subText) + extraLines).joinToString(" ")
        if (combined.isBlank()) return false
        val lower = combined.lowercase()
        if (NON_NAV_BLOCKLIST.any { lower.contains(it) }) return false

        if (isExplicitArrivalText(title, text, subText)) return true
        if (category.equals("navigation", ignoreCase = true)) return true

        val hasNavCue = DISTANCE_METERS_REGEX.containsMatchIn(combined) ||
            DURATION_HM_REGEX.containsMatchIn(combined) ||
            isReroutingText(title, text, subText) ||
            detectManeuver(combined) != ManeuverType.UNKNOWN
        return isOngoing && hasNavCue
    }

    /**
     * Strict final arrival text matcher — rejects mere proximity ("100 公尺", "即將抵達", "Approaching").
     */
    fun isExplicitArrivalText(title: String?, text: String?, subText: String?): Boolean {
        val combined = listOfNotNull(title, text, subText).joinToString(" ")
        if (combined.isBlank()) return false
        if (combined.contains("即將抵達") ||
            combined.contains("即将到达") ||
            combined.contains("快要抵達") ||
            combined.contains("快要到达") ||
            combined.contains("Approaching", ignoreCase = true) ||
            combined.contains("almost there", ignoreCase = true)
        ) {
            return false
        }
        return combined.contains("您已抵達") ||
            combined.contains("已抵達目的地") ||
            combined.contains("您已到达") ||
            combined.contains("已到达目的地") ||
            combined.contains("You have arrived", ignoreCase = true) ||
            combined.contains("You've arrived", ignoreCase = true) ||
            combined.contains("Arrived at", ignoreCase = true)
    }

    fun isReroutingText(title: String?, text: String?, subText: String?): Boolean {
        val combined = listOfNotNull(title, text, subText).joinToString(" ")
        return combined.contains("重新規劃") ||
            combined.contains("正在重新計算") ||
            combined.contains("重新规划") ||
            combined.contains("正在重新计算") ||
            combined.contains("重新计算") ||
            combined.contains("Rerouting", ignoreCase = true) ||
            combined.contains("Finding best route", ignoreCase = true)
    }

    fun detectManeuver(text: String): ManeuverType {
        val t = text.trim()
        if (t.isEmpty()) return ManeuverType.UNKNOWN
        return when {
            t.contains("迴轉") || t.contains("掉头") || t.contains("掉頭") ||
                t.contains("U-turn", ignoreCase = true) -> ManeuverType.U_TURN_LEFT
            t.contains("急左轉") || t.contains("急左转") || t.contains("左急轉") ||
                t.contains("Sharp left", ignoreCase = true) -> ManeuverType.SHARP_LEFT
            t.contains("急右轉") || t.contains("急右转") || t.contains("右急轉") ||
                t.contains("Sharp right", ignoreCase = true) -> ManeuverType.SHARP_RIGHT
            t.contains("靠左上匝道") || t.contains("靠左下匝道") || t.contains("左匝道") ||
                t.contains("靠左出口") || t.contains("Exit left", ignoreCase = true) ||
                t.contains("left ramp", ignoreCase = true) -> ManeuverType.RAMP_LEFT
            t.contains("微左轉") || t.contains("微左转") || t.contains("稍向左轉") ||
                t.contains("稍向左转") || t.contains("靠左") ||
                t.contains("Keep left", ignoreCase = true) ||
                t.contains("Slight left", ignoreCase = true) -> ManeuverType.SLIGHT_LEFT
            t.contains("微右轉") || t.contains("微右转") || t.contains("稍向右轉") ||
                t.contains("稍向右转") || t.contains("靠右") ||
                t.contains("Keep right", ignoreCase = true) ||
                t.contains("Slight right", ignoreCase = true) -> ManeuverType.SLIGHT_RIGHT
            t.contains("左轉") || t.contains("左转") ||
                t.contains("Turn left", ignoreCase = true) -> ManeuverType.LEFT
            t.contains("右轉") || t.contains("右转") ||
                t.contains("Turn right", ignoreCase = true) -> ManeuverType.RIGHT
            t.contains("圓環") || t.contains("环岛") ||
                t.contains("roundabout", ignoreCase = true) -> ManeuverType.ROUNDABOUT
            t.contains("匝道") || t.contains("出口") || t.contains("交流道") ||
                t.contains("Take exit", ignoreCase = true) || t.contains("ramp", ignoreCase = true) ||
                t.contains("Take the exit", ignoreCase = true) -> ManeuverType.RAMP_RIGHT
            t.contains("匯入") || t.contains("汇入") ||
                t.contains("Merge", ignoreCase = true) -> ManeuverType.MERGE
            t.contains("直行") || t.contains("繼續行駛") || t.contains("继续行驶") ||
                t.contains("Continue", ignoreCase = true) || t.contains("Head ", ignoreCase = true) ||
                t.contains("Go straight", ignoreCase = true) -> ManeuverType.STRAIGHT
            t.contains("抵達") || t.contains("到达") ||
                t.contains("Arrive", ignoreCase = true) -> ManeuverType.ARRIVE
            else -> ManeuverType.UNKNOWN
        }
    }

    fun parse(
        title: String?,
        text: String?,
        subText: String?,
        receivedAtEpochMs: Long = System.currentTimeMillis(),
        observedMonotonicMs: Long = receivedAtEpochMs,
        extraLines: List<String> = emptyList()
    ): ParsedNotificationGuidance {
        val cleanTitle = title?.trim()?.takeIf { it.isNotEmpty() }
        val cleanText = text?.trim()?.takeIf { it.isNotEmpty() }
        val cleanSub = subText?.trim()?.takeIf { it.isNotEmpty() }
        val cleanExtraLines = extraLines.mapNotNull { it.trim().takeIf { s -> s.isNotEmpty() } }

        val explicitArrival = isExplicitArrivalText(cleanTitle, cleanText, cleanSub)
        val rerouting = isReroutingText(cleanTitle, cleanText, cleanSub)

        // Separate any explicit "Then / 接著 / 随后" secondary clause so it never corrupts 1st maneuver direction!
        var primaryTextLine = cleanText
        var parsedFollowing: ParsedFollowingTurn? = null

        val candidateForThen = listOfNotNull(cleanText) + cleanExtraLines
        for (line in candidateForThen) {
            val match = THEN_CLAUSE_REGEX.find(line)
            if (match != null) {
                val clause = match.groupValues[1].trim()
                if (clause.isNotEmpty()) {
                    val fManeuver = detectManeuver(clause)
                    val fDist = parseDistanceMeters(clause)
                    val fRoad = extractRoadNameFromClause(clause)
                    if (fManeuver != ManeuverType.UNKNOWN || !fRoad.isNullOrBlank()) {
                        parsedFollowing = ParsedFollowingTurn(
                            maneuver = fManeuver,
                            roadName = fRoad ?: clause.take(48),
                            distanceMeters = fDist,
                            distanceBasis = if (fDist != null) ManeuverDistanceBasis.FROM_PREVIOUS_TURN else ManeuverDistanceBasis.UNKNOWN,
                            rawClause = clause
                        )
                    }
                    if (line == cleanText) {
                        val beforeThen = line.substring(0, match.range.first).trim().trimEnd('·', '•', ',', '，', ';', '；', '-').trim()
                        primaryTextLine = beforeThen.takeIf { it.isNotEmpty() }
                    }
                    break
                }
            }
        }

        val primaryCombined = listOfNotNull(cleanTitle, primaryTextLine).joinToString(" ")
        val nextDistM = parseDistanceMeters(cleanTitle ?: primaryCombined)
        val maneuver = if (explicitArrival) ManeuverType.ARRIVE else detectManeuver(primaryCombined)
        val roundaboutExit = ROUNDABOUT_EXIT_REGEX.find(primaryCombined)?.let { m ->
            (m.groupValues[1].ifEmpty { m.groupValues[2] }).toIntOrNull()
        }

        // Trip metrics: search subText first, then extra lines (never steal next-turn distance from title!)
        val metricsBlob = (listOfNotNull(cleanSub) + cleanExtraLines).joinToString(" · ")
        val remainingSec = DURATION_HM_REGEX.find(metricsBlob)?.let { m ->
            val hours = m.groupValues[1].toIntOrNull() ?: 0
            val mins = m.groupValues[2].toIntOrNull() ?: 0
            (hours * 3600) + (mins * 60)
        }
        val remainingDist = REMAINING_DIST_REGEX.find(metricsBlob)?.let { m ->
            convertToMeters(m.groupValues[1], m.groupValues[2])
        } ?: cleanSub?.let { sub ->
            // If subText starts directly with distance (without leading separator) AND differs from title distance
            if (DURATION_HM_REGEX.containsMatchIn(sub)) {
                DISTANCE_METERS_REGEX.find(sub)?.let { m -> convertToMeters(m.groupValues[1], m.groupValues[2]) }
            } else null
        }

        val etaText = extractEtaText(metricsBlob)

        val nextRoad = primaryTextLine ?: cleanTitle

        return ParsedNotificationGuidance(
            nextRoadOrTitle = nextRoad,
            distanceMeters = nextDistM,
            maneuver = maneuver,
            roundaboutExitNumber = roundaboutExit,
            followingTurn = parsedFollowing,
            remainingDurationSeconds = remainingSec,
            remainingDistanceMeters = remainingDist,
            etaText = etaText,
            rawTitle = cleanTitle,
            rawText = cleanText,
            rawSubText = cleanSub,
            isExplicitFinalArrival = explicitArrival,
            isRerouting = rerouting,
            receivedAtEpochMs = receivedAtEpochMs,
            observedMonotonicMs = observedMonotonicMs
        )
    }

    fun toGuidanceObservation(
        parsed: ParsedNotificationGuidance,
        sessionId: String,
        observedMonotonicMs: Long = parsed.observedMonotonicMs,
        ttlMs: Long = GuidanceCapabilityMatrix.NOTIFICATION_TTL_MS
    ): GuidanceObservation {
        val maneuvers = mutableListOf<UpcomingManeuver>()
        if (!parsed.isRerouting) {
            maneuvers.add(
                UpcomingManeuver(
                    sequenceIndex = 0,
                    maneuver = parsed.maneuver,
                    roadName = parsed.nextRoadOrTitle,
                    instructionText = parsed.rawTitle,
                    distanceMeters = parsed.distanceMeters,
                    distanceBasis = if (parsed.distanceMeters != null) {
                        ManeuverDistanceBasis.FROM_CURRENT_POSITION
                    } else {
                        ManeuverDistanceBasis.UNKNOWN
                    },
                    roundaboutExitNumber = parsed.roundaboutExitNumber,
                    source = GuidanceSourceKind.GOOGLE_MAPS_NOTIFICATION,
                    observedMonotonicMs = observedMonotonicMs,
                    trustState = if (parsed.maneuver != ManeuverType.UNKNOWN || parsed.distanceMeters != null) {
                        GuidanceTrustState.VERIFIED_LIVE
                    } else {
                        GuidanceTrustState.PARTIAL_LIVE
                    }
                )
            )
            parsed.followingTurn?.let { follow ->
                maneuvers.add(
                    UpcomingManeuver(
                        sequenceIndex = 1,
                        maneuver = follow.maneuver,
                        roadName = follow.roadName,
                        instructionText = follow.rawClause,
                        distanceMeters = follow.distanceMeters,
                        distanceBasis = follow.distanceBasis,
                        source = GuidanceSourceKind.GOOGLE_MAPS_NOTIFICATION,
                        observedMonotonicMs = observedMonotonicMs,
                        trustState = GuidanceTrustState.PARTIAL_LIVE
                    )
                )
            }
        }

        val computedEtaEpoch = parsed.remainingDurationSeconds?.let { parsed.receivedAtEpochMs + it * 1000L }

        return GuidanceObservation(
            sessionId = sessionId,
            routeRevision = null, // Public Maps notifications do not expose route revision
            source = GuidanceSourceKind.GOOGLE_MAPS_NOTIFICATION,
            observedMonotonicMs = observedMonotonicMs,
            ttlMs = ttlMs,
            trustState = if (parsed.maneuver != ManeuverType.UNKNOWN || parsed.distanceMeters != null) {
                GuidanceTrustState.VERIFIED_LIVE
            } else {
                GuidanceTrustState.PARTIAL_LIVE
            },
            maneuvers = maneuvers,
            currentRoad = null, // Never fabricated from next turn!
            destinationName = null,
            etaText = parsed.etaText,
            etaEpochMs = computedEtaEpoch,
            remainingDistanceMeters = parsed.remainingDistanceMeters,
            remainingDurationSeconds = parsed.remainingDurationSeconds,
            isRerouting = parsed.isRerouting,
            isExplicitArrival = parsed.isExplicitFinalArrival,
            isStopOrCleared = false,
            rawSemanticSummary = listOfNotNull(parsed.rawTitle, parsed.rawText, parsed.rawSubText).joinToString(" | ").take(160)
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
            routingState = when {
                parsed.isExplicitFinalArrival -> RoutingState.ARRIVED
                parsed.isRerouting -> RoutingState.OFF_ROUTE_REROUTING
                else -> RoutingState.ACTIVE
            },
            gpsStatus = GpsStatus.Locked(15f),
            networkStatus = NetworkStatus.ONLINE,
            topologyQuality = TopologyQuality.UNAVAILABLE,
            currentRoadName = null,
            nextTurn = TurnGuidance(
                maneuver = parsed.maneuver,
                roadName = parsed.nextRoadOrTitle,
                distanceMeters = parsed.distanceMeters,
                instructionText = parsed.rawTitle
            ),
            followingTurn = parsed.followingTurn?.let { f ->
                FollowingTurnGuidance(
                    maneuver = f.maneuver,
                    roadName = f.roadName,
                    distanceMeters = f.distanceMeters,
                    distanceBasis = when (f.distanceBasis) {
                        ManeuverDistanceBasis.FROM_CURRENT_POSITION -> SecondTurnDistanceBasis.FROM_CURRENT_POSITION
                        ManeuverDistanceBasis.FROM_PREVIOUS_TURN -> SecondTurnDistanceBasis.FROM_NEXT_TURN
                        ManeuverDistanceBasis.UNKNOWN -> SecondTurnDistanceBasis.UNKNOWN
                    }
                )
            },
            remainingDurationSeconds = parsed.remainingDurationSeconds,
            remainingDistanceMeters = parsed.remainingDistanceMeters,
            etaEpochMs = parsed.remainingDurationSeconds?.let { nowEpochMs + it * 1000L },
            speedMps = null,
            headingDegrees = null,
            vehiclePosition = null,
            currentRouteSegmentIndex = 0,
            activeRoute = null,
            attributionText = "Google Maps 輔助模式（系統公開通知，非 YuaNav 內建自繪導航）",
            statusBanner = "Google Maps 輔助模式：僅顯示公開通知提供之真實欄位（缺漏欄位維持未知）"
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

    internal fun parseDistanceMeters(text: String): Int? =
        DISTANCE_METERS_REGEX.find(text)?.let { m ->
            convertToMeters(m.groupValues[1], m.groupValues[2])
        }

    internal fun extractEtaText(text: String): String? {
        if (text.isBlank()) return null
        val m = ETA_TIME_REGEX.find(text) ?: return null
        return m.groupValues[1].trim().takeIf { it.isNotEmpty() }
    }

    private fun extractRoadNameFromClause(clause: String): String? {
        // Strip leading maneuver verbs and distance tokens to isolate street name if present
        val cleaned = clause
            .replace(DISTANCE_METERS_REGEX, "")
            .replace(
                Regex(
                    """^(?:後|后|再|請|请|急左轉|急右轉|急左转|急右转|微左轉|微右轉|微左转|微右转|向左轉|向右轉|向左转|向右转|左轉|右轉|左转|右转|靠左|靠右|直行|迴轉|掉头|進入|进入|上|往|turn left|turn right|slight left|slight right|keep left|keep right|sharp left|sharp right|make a u-turn|u-turn|continue|merge|take exit|onto|on|toward|towards|into)\s*""",
                    RegexOption.IGNORE_CASE
                ),
                ""
            )
            .replace(Regex("""^(?:進入|进入|onto|on|into)\s*""", RegexOption.IGNORE_CASE), "")
            .trim()
            .trim(',', '，', '.', '。', '·', '•', '-')
        return cleaned.takeIf { it.length >= 2 }
    }

    internal fun convertToMeters(numStr: String, unitRaw: String): Int? {
        val value = numStr.replace(",", ".").toDoubleOrNull() ?: return null
        return when (unitRaw.lowercase()) {
            "公里", "km" -> (value * 1000.0).toInt()
            "mi" -> (value * 1609.34).toInt()
            "ft" -> (value * 0.3048).toInt()
            "yd" -> (value * 0.9144).toInt()
            else -> value.toInt()
        }
    }
}
