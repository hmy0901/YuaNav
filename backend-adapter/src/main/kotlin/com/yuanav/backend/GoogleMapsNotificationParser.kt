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
import kotlin.math.roundToInt

/**
 * Hardened multi-language parser (zh-TW / zh-CN / en) for Google Maps public Android notifications
 * (`com.google.android.apps.maps` ONLY, user-authorized via NotificationListenerService).
 *
 * Strict Honesty & Safety Guarantees (v0.1.0-alpha.7):
 * - Rejects non-navigation Maps notifications (offline map downloads, ratings, location sharing, parking).
 * - Supports Traditional Chinese (zh-TW), Simplified Chinese (zh-CN), and English (en).
 * - Never guesses maneuver direction from ambiguous text, negated instructions, or side-less ramps/U-turns.
 * - Handles fullwidth numerals/punctuation, NBSP, thousands separators (`1,200 m`), decimal commas (`1,2 km`),
 *   negative numbers (rejected), sub-meter values (`0.3 m` -> 1 m, never 0 m), standalone hours (`1 hr`),
 *   overflow protection, and strict ETA range validation (rejects `12:99`).
 * - Strictly separates "Then / 接著 / 随后" clauses even inside title lines with word-boundary guards
 *   (so `Thenway 測試甲路` is NEVER treated as a 2nd turn) and truncates chained "Then" clauses cleanly.
 * - Strict final arrival matcher rejects negations ("Not yet arrived"), waypoints ("您已抵達中途站"),
 *   approaching phrases ("即將抵達"), and past-trip summaries.
 */
object GoogleMapsNotificationParser {
    const val DEFAULT_STALE_TIMEOUT_MS = 35_000L
    private const val MAX_REASONABLE_DURATION_SECONDS = 365L * 86_400L

    private val DISTANCE_TOKEN_REGEX = Regex(
        """(?<![-\u2212\d.,])(\d{1,3}(?:,\d{3})+(?:\.\d+)?|\d+(?:[.,]\d+)?|[.,]\d+)\s*(公尺|公里|千米|米|(?<![A-Za-z])(?:km|mi|ft|yd|m)(?![A-Za-z]))""",
        RegexOption.IGNORE_CASE
    )
    private val DURATION_HM_REGEX = Regex(
        """(?<![-\u2212\d])(?:(\d+)\s*(?:小時|小时|(?<![A-Za-z])(?:hours?|hrs?|h)(?![A-Za-z]))(?:\s*(\d+)\s*(?:分鐘|分钟|(?<![A-Za-z])(?:minutes?|mins?|min)(?![A-Za-z])))?|(\d+)\s*(?:分鐘|分钟|(?<![A-Za-z])(?:minutes?|mins?|min)(?![A-Za-z])))""",
        RegexOption.IGNORE_CASE
    )
    private val REMAINING_DIST_REGEX = Regex(
        """[·•\-|]\s*(?<![-\u2212\d.,])(\d{1,3}(?:,\d{3})+(?:\.\d+)?|\d+(?:[.,]\d+)?|[.,]\d+)\s*(公尺|公里|千米|米|(?<![A-Za-z])(?:km|mi|ft|yd|m)(?![A-Za-z]))""",
        RegexOption.IGNORE_CASE
    )
    private val ETA_TIME_REGEX = Regex(
        """(?:(?:預計抵達|预计到达|抵達時間|到达时间|(?<![A-Za-z])ETA(?![A-Za-z]))\s*[:：]?\s*((上午|下午|凌晨|晚上)?\s*(?<![\d:])(\d{1,2}):(\d{2})(?:\s*(AM|PM))?(?![\d:A-Za-z]))|((上午|下午|凌晨|晚上)?\s*(?<![\d:])(\d{1,2}):(\d{2})(?:\s*(AM|PM))?(?![\d:A-Za-z]))\s*(?:抵達|到达|(?<![A-Za-z])ETA(?![A-Za-z])))""",
        RegexOption.IGNORE_CASE
    )
    private val ROUNDABOUT_EXIT_REGEX = Regex(
        """(?:第\s*(\d+|一|二|三|四|五|六|七|八|九|十)\s*(?:個|个|號|号)?出口|(\d+)(?:st|nd|rd|th)\s+exit)""",
        RegexOption.IGNORE_CASE
    )
    // Word-boundary safe "Then" splitter: prevents matching road names like "Thenway 測試甲路".
    private val THEN_CLAUSE_REGEX = Regex(
        """(?:(?:接著|隨後|然後|接着|随后|然后)\s*[,，:：]?|(?<![A-Za-z])Then(?:\s*[,，:：]|\s+))\s*(.+)""",
        RegexOption.IGNORE_CASE
    )
    private val NEGATION_MANEUVER_REGEX = Regex(
        """(?:\b(?:do\s+not|don't|never|avoid)\s+(?:turn|keep|exit|make|take|merge|go)\b|(?:請勿|请勿|切勿|不要|禁止|不可)\s*(?:左轉|右轉|左转|右转|迴轉|掉頭|掉头|直行|靠左|靠右|上匝道|下匝道))""",
        RegexOption.IGNORE_CASE
    )
    private val ARRIVAL_APPROACHING_REGEX = Regex(
        """(?:即將抵達|即将到达|快要抵達|快要到达|即將到達|即将抵达|即將到站|\bapproaching\b|\balmost\s+there\b|\babout\s+to\s+arrive\b|\barriving\s+soon\b)""",
        RegexOption.IGNORE_CASE
    )
    private val ARRIVAL_NEGATION_REGEX = Regex(
        """(?:\b(?:not\s+yet\s+arrived|haven't\s+arrived|have\s+not\s+arrived|not\s+arrived)\b|(?:尚未抵達|尚未到达|還沒抵達|还没到达|未抵達|未到达))""",
        RegexOption.IGNORE_CASE
    )
    private val ARRIVAL_WAYPOINT_REGEX = Regex(
        """(?:中途站|途經點|途经点|停靠點|停靠点|經停|经停|第\s*[一二三四五六七八九十\d]+\s*(?:個|个)?\s*(?:站|停靠點|停靠点|途經點|途经点)|\b(?:waypoint|intermediate\s+stop|first\s+stop|next\s+stop|stop\s+\d+)\b)""",
        RegexOption.IGNORE_CASE
    )
    private val ARRIVAL_PAST_TRIP_REGEX = Regex(
        """(?:\b(?:last\s+trip|previous\s+trip|trip\s+history|visited|yesterday|\d+\s*(?:hours?|hrs?|mins?|minutes?|days?)\s+ago)\b|(?:上次行程|過去行程|过往行程|歷史紀錄|历史记录|\d+\s*(?:小時前|小时前|分鐘前|分钟前|天前)))""",
        RegexOption.IGNORE_CASE
    )
    private val EXPLICIT_ARRIVAL_WHITELIST_REGEX = Regex(
        """(?:您已抵達目的地|已抵達目的地|您已抵達|您已到达目的地|已到达目的地|您已到达|\byou\s+have\s+arrived\b|\byou've\s+arrived\b|\barrived\s+at\s+your\s+destination\b|^\s*arrived\s+at\b)""",
        RegexOption.IGNORE_CASE
    )
    private val ROAD_NAME_HINT_REGEX = Regex(
        """(?:路|街|道|大道|高架|國道|国道|省道|快速|段|巷|弄|橋|桥|交流道|圓環|环岛|\b(?:Rd|Road|St|Street|Ave|Avenue|Blvd|Boulevard|Hwy|Highway|Expy|Expressway|Pkwy|Parkway|Way|Ln|Lane|Dr|Drive|Ct|Court|Pl|Place)\b)""",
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

    data class NotificationTextLine(
        val fieldName: String,
        val index: Int?,
        val text: String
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
        val observedMonotonicMs: Long = receivedAtEpochMs,
        val instructionText: String? = null,
        val fieldProvenance: List<NotificationTextLine> = emptyList(),
        val ruleIds: List<String> = emptyList()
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
        val combined = normalizeText((listOfNotNull(title, text, subText) + extraLines).joinToString(" "))
        if (combined.isBlank()) return false
        val lower = combined.lowercase()
        if (NON_NAV_BLOCKLIST.any { lower.contains(it) }) return false

        val isNavCategory = category.equals("navigation", ignoreCase = true)
        if (isNavCategory) return true

        val isArrival = isExplicitArrivalText(title, text, subText)
        if (isArrival && (isOngoing || category == null || category.equals("status", ignoreCase = true))) {
            return true
        }

        if (!isOngoing) return false

        val hasDistance = parseDistanceMeters(combined) != null
        val hasDuration = parseDurationSeconds(combined) != null
        val hasManeuver = detectManeuver(combined) != ManeuverType.UNKNOWN
        val isReroute = isReroutingText(title, text, subText)
        // Require explicit navigation semantics (maneuver/reroute, OR distance+duration together)
        return hasManeuver || isReroute || (hasDistance && hasDuration) || (hasDistance && extractEtaText(combined) != null)
    }

    /**
     * Strict final arrival text matcher — rejects proximity ("即將抵達" / "Approaching"),
     * negations ("Not yet arrived"), waypoints ("您已抵達中途站"), and past-trip labels.
     */
    fun isExplicitArrivalText(title: String?, text: String?, subText: String?): Boolean {
        val fields = listOfNotNull(title, text, subText)
            .map { normalizeText(it).trim() }
            .filter { it.isNotEmpty() }
        if (fields.isEmpty()) return false

        val combined = fields.joinToString(" ")
        if (ARRIVAL_APPROACHING_REGEX.containsMatchIn(combined) ||
            ARRIVAL_NEGATION_REGEX.containsMatchIn(combined) ||
            ARRIVAL_WAYPOINT_REGEX.containsMatchIn(combined) ||
            ARRIVAL_PAST_TRIP_REGEX.containsMatchIn(combined)
        ) {
            return false
        }
        return fields.any { EXPLICIT_ARRIVAL_WHITELIST_REGEX.containsMatchIn(it) }
    }

    fun isReroutingText(title: String?, text: String?, subText: String?): Boolean {
        val combined = normalizeText(listOfNotNull(title, text, subText).joinToString(" "))
        return combined.contains("重新規劃") ||
            combined.contains("正在重新計算") ||
            combined.contains("重新规划") ||
            combined.contains("正在重新计算") ||
            combined.contains("重新计算") ||
            combined.contains("Rerouting", ignoreCase = true) ||
            combined.contains("Finding best route", ignoreCase = true)
    }

    fun diagnosticHints(text: String): Set<String> {
        val normalized = normalizeText(text)
        return buildSet {
            if (extractEtaText(normalized) != null) add("ETA")
            if (detectManeuver(normalized) != ManeuverType.UNKNOWN || isTextOnlyInstruction(normalized)) add("INSTRUCTION")
            if (THEN_CLAUSE_REGEX.containsMatchIn(normalized)) add("THEN")
            if (parseDistanceMeters(normalized) != null) add("DISTANCE")
            if (parseDurationSeconds(normalized) != null) add("DURATION")
            if (isExplicitArrivalText(normalized, null, null)) add("ARRIVAL")
            if (isReroutingText(normalized, null, null)) add("REROUTING")
        }
    }

    fun detectManeuver(text: String): ManeuverType {
        val t = normalizeText(text).trim()
        if (t.isEmpty()) return ManeuverType.UNKNOWN
        if (NEGATION_MANEUVER_REGEX.containsMatchIn(t)) return ManeuverType.UNKNOWN

        return when {
            // 1. Directional U-turns ONLY when side is explicitly stated; side-less U-turns stay UNKNOWN
            t.contains("向左迴轉") || t.contains("左迴轉") || t.contains("左掉頭") ||
                t.contains("向左掉头") || t.contains("左掉头") ||
                Regex("""\bleft\s+u-?turn\b|\bu-?turn\s+(?:to\s+the\s+)?left\b""", RegexOption.IGNORE_CASE).containsMatchIn(t) ->
                ManeuverType.U_TURN_LEFT
            t.contains("向右迴轉") || t.contains("右迴轉") || t.contains("右掉頭") ||
                t.contains("向右掉头") || t.contains("右掉头") ||
                Regex("""\bright\s+u-?turn\b|\bu-?turn\s+(?:to\s+the\s+)?right\b""", RegexOption.IGNORE_CASE).containsMatchIn(t) ->
                ManeuverType.U_TURN_RIGHT
            t.contains("迴轉") || t.contains("掉头") || t.contains("掉頭") ||
                Regex("""\bu-?turn\b""", RegexOption.IGNORE_CASE).containsMatchIn(t) ->
                ManeuverType.UNKNOWN

            // 2. Explicit left/right ramps MUST be checked BEFORE generic "靠左"/"靠右"
            t.contains("靠左上匝道") || t.contains("靠左下匝道") || t.contains("向左駛入匝道") ||
                t.contains("向左驶入匝道") || t.contains("左匝道") || t.contains("靠左出口") ||
                t.contains("左側出口") || t.contains("左侧出口") ||
                Regex("""\bexit\s+left\b|\bleft\s+ramp\b|\bramp\s+on\s+the\s+left\b|\btake\s+the\s+left\s+exit\b""", RegexOption.IGNORE_CASE).containsMatchIn(t) ->
                ManeuverType.RAMP_LEFT
            t.contains("靠右上匝道") || t.contains("靠右下匝道") || t.contains("向右駛入匝道") ||
                t.contains("向右驶入匝道") || t.contains("右匝道") || t.contains("靠右出口") ||
                t.contains("右側出口") || t.contains("右侧出口") ||
                Regex("""\bexit\s+right\b|\bright\s+ramp\b|\bramp\s+on\s+the\s+right\b|\btake\s+the\s+right\s+exit\b""", RegexOption.IGNORE_CASE).containsMatchIn(t) ->
                ManeuverType.RAMP_RIGHT

            // 3. Sharp turns
            t.contains("急左轉") || t.contains("急左转") || t.contains("左急轉") ||
                Regex("""\bsharp\s+left\b""", RegexOption.IGNORE_CASE).containsMatchIn(t) ->
                ManeuverType.SHARP_LEFT
            t.contains("急右轉") || t.contains("急右转") || t.contains("右急轉") ||
                Regex("""\bsharp\s+right\b""", RegexOption.IGNORE_CASE).containsMatchIn(t) ->
                ManeuverType.SHARP_RIGHT

            // 4. Slight / Keep left & right
            t.contains("微左轉") || t.contains("微左转") || t.contains("稍向左轉") ||
                t.contains("稍向左转") || t.contains("靠左") ||
                Regex("""\b(?:keep|slight|bear)\s+left\b""", RegexOption.IGNORE_CASE).containsMatchIn(t) ->
                ManeuverType.SLIGHT_LEFT
            t.contains("微右轉") || t.contains("微右转") || t.contains("稍向右轉") ||
                t.contains("稍向右转") || t.contains("靠右") ||
                Regex("""\b(?:keep|slight|bear)\s+right\b""", RegexOption.IGNORE_CASE).containsMatchIn(t) ->
                ManeuverType.SLIGHT_RIGHT

            // 5. Standard left / right turns
            t.contains("左轉") || t.contains("左转") ||
                Regex("""\bturn\s+left\b""", RegexOption.IGNORE_CASE).containsMatchIn(t) ->
                ManeuverType.LEFT
            t.contains("右轉") || t.contains("右转") ||
                Regex("""\bturn\s+right\b""", RegexOption.IGNORE_CASE).containsMatchIn(t) ->
                ManeuverType.RIGHT

            // 6. Roundabout & Merge
            t.contains("圓環") || t.contains("环岛") ||
                Regex("""\broundabout\b|\btraffic\s+circle\b""", RegexOption.IGNORE_CASE).containsMatchIn(t) ->
                ManeuverType.ROUNDABOUT
            t.contains("匯入") || t.contains("汇入") ||
                Regex("""\bmerge\b""", RegexOption.IGNORE_CASE).containsMatchIn(t) ->
                ManeuverType.MERGE

            // 7. Side-less ramp/exit stays UNKNOWN (never fabricate RAMP_RIGHT!)
            t.contains("匝道") || t.contains("交流道") ||
                Regex("""\btake\s+(?:the\s+)?exit\b|\bramp\b""", RegexOption.IGNORE_CASE).containsMatchIn(t) ->
                ManeuverType.UNKNOWN

            // 8. Straight (strict word boundary on English "Head <cardinal/straight>" so "Head Road" does NOT match!)
            t.contains("直行") || t.contains("繼續行駛") || t.contains("继续行驶") ||
                Regex("""朝.{1,24}前進|朝.{1,24}前进""").containsMatchIn(t) ||
                Regex("""\b(?:continue(?:\s+straight)?|go\s+straight|head\s+(?:north|south|east|west|northeast|northwest|southeast|southwest|straight|toward|towards))\b""", RegexOption.IGNORE_CASE).containsMatchIn(t) ->
                ManeuverType.STRAIGHT

            // 9. Explicit arrival cue
            isExplicitArrivalText(t, null, null) ->
                ManeuverType.ARRIVE

            else -> ManeuverType.UNKNOWN
        }
    }

    fun parse(
        title: String?,
        text: String?,
        subText: String?,
        receivedAtEpochMs: Long = System.currentTimeMillis(),
        observedMonotonicMs: Long = receivedAtEpochMs,
        extraLines: List<String> = emptyList(),
        fieldLines: List<NotificationTextLine> = emptyList()
    ): ParsedNotificationGuidance {
        val cleanTitle = title?.let { normalizeText(it).trim() }?.takeIf { it.isNotEmpty() }
        val cleanText = text?.let { normalizeText(it).trim() }?.takeIf { it.isNotEmpty() }
        val cleanSub = subText?.let { normalizeText(it).trim() }?.takeIf { it.isNotEmpty() }
        val cleanExtraLines = extraLines.mapNotNull { normalizeText(it).trim().takeIf { s -> s.isNotEmpty() } }

        val allTextForClassification = listOfNotNull(cleanTitle, cleanText, cleanSub) +
            fieldLines.map { it.text } + extraLines
        val explicitArrival = isExplicitArrivalText(
            allTextForClassification.joinToString(" "),
            null,
            null
        )
        val rerouting = isReroutingText(allTextForClassification.joinToString(" "), null, null)

        // Separate any explicit "Then / 接著 / 随后" secondary clause from title, text, OR extraLines
        var primaryTitleLine = cleanTitle
        var primaryTextLine = cleanText
        var parsedFollowing: ParsedFollowingTurn? = null
        val nonThenExtraLines = mutableListOf<String>()

        // 1. Check title first so an inline "Then ..." inside title never pollutes 1st maneuver direction
        if (cleanTitle != null) {
            val split = splitFirstThenClause(cleanTitle)
            if (split != null) {
                primaryTitleLine = split.first
                parsedFollowing = parseFollowingClause(split.second)
            }
        }

        // 2. Check text line
        if (cleanText != null) {
            val split = splitFirstThenClause(cleanText)
            if (split != null) {
                primaryTextLine = split.first
                if (parsedFollowing == null) {
                    parsedFollowing = parseFollowingClause(split.second)
                }
            }
        }

        // 3. Check extraLines (keep non-Then lines separated for trip summary so Then clauses never pollute metrics)
        for (line in cleanExtraLines) {
            val split = splitFirstThenClause(line)
            if (split != null) {
                if (parsedFollowing == null) {
                    parsedFollowing = parseFollowingClause(split.second)
                }
                split.first?.let { nonThenExtraLines.add(it) }
            } else {
                nonThenExtraLines.add(line)
            }
        }

        val candidateLines = buildList {
            primaryTitleLine?.let(::add)
            primaryTextLine?.let(::add)
            addAll(nonThenExtraLines)
        }
        // Only primary/expanded instruction fields may supply the first step; summary/subText/infoText/ticker
        // must never promote destination labels (e.g. "前往...") into a live turn instruction (P1-1).
        val instructionFieldNames = setOf(
            "android.title", "android.title.big", "android.text", "android.bigText", "android.textLines"
        )
        val sourceCandidates = fieldLines
            .filter { it.fieldName in instructionFieldNames }
            .map { normalizeText(it.text).trim() }
            .filter { it.isNotEmpty() }
            .map { splitFirstThenClause(it)?.first ?: it }
            .filter { it.isNotEmpty() }
        val allCandidates = (candidateLines + sourceCandidates).distinct()
        val instructionLine = allCandidates.firstOrNull {
            detectManeuver(it) != ManeuverType.UNKNOWN || isTextOnlyInstruction(it)
        }
        val lineManeuver = instructionLine?.let(::detectManeuver)
        val bestInstructionLine = instructionLine?.let { line ->
            allCandidates.firstOrNull { candidate ->
                val cm = detectManeuver(candidate)
                val sameKind = if (lineManeuver == ManeuverType.UNKNOWN) {
                    cm == ManeuverType.UNKNOWN && isTextOnlyInstruction(candidate)
                } else {
                    cm == lineManeuver
                }
                sameKind &&
                    (parseDistanceMeters(candidate) != null ||
                        !extractRoadNameFromClause(candidate).isNullOrBlank())
            } ?: line
        }
        val primaryCombined = listOfNotNull(primaryTitleLine, primaryTextLine).joinToString(" ")
        val stepText = bestInstructionLine ?: primaryCombined
        val stepManeuver = if (explicitArrival) ManeuverType.ARRIVE else detectManeuver(stepText)
        val maneuver = if (stepManeuver == ManeuverType.UNKNOWN && isTextOnlyInstruction(stepText)) {
            ManeuverType.UNKNOWN
        } else stepManeuver
        // Distances are attached only to the instruction clause or a non-conflicting companion primary line.
        val nextDistM = bestInstructionLine?.let(::parseDistanceMeters)
            ?: primaryTitleLine?.takeIf { detectManeuver(it) == ManeuverType.UNKNOWN || detectManeuver(it) == maneuver }?.let(::parseDistanceMeters)
            ?: primaryTextLine?.takeIf { detectManeuver(it) == ManeuverType.UNKNOWN || detectManeuver(it) == maneuver }?.let(::parseDistanceMeters)
        val roundaboutExit = if (maneuver == ManeuverType.ROUNDABOUT) {
            ROUNDABOUT_EXIT_REGEX.find(stepText)?.let { m ->
                parseOrdinalExit(m.groupValues[1].ifEmpty { m.groupValues[2] })
            }
        } else null

        // Trip metrics: search subText first, then non-Then extraLines (never steal next-turn distance from title!)
        val metricsParts = buildList {
            if (cleanSub != null) add(cleanSub)
            addAll(nonThenExtraLines)
        }
        val metricsBlob = metricsParts.joinToString(" · ")
        val remainingSec = parseDurationSeconds(metricsBlob)
        val remainingDist = REMAINING_DIST_REGEX.find(metricsBlob)?.let { m ->
            convertToMeters(m.groupValues[1], m.groupValues[2])
        } ?: cleanSub?.let { sub ->
            if (parseDurationSeconds(sub) != null || extractEtaText(sub) != null) {
                parseDistanceMeters(sub)
            } else null
        }

        val etaText = extractEtaText(metricsBlob)

        val nextRoad = if (maneuver == ManeuverType.UNKNOWN && isTextOnlyInstruction(stepText)) {
            null
        } else {
            bestInstructionLine?.let(::extractRoadNameFromClause)
                ?: allCandidates.firstOrNull { ROAD_NAME_HINT_REGEX.containsMatchIn(it) && detectManeuver(it) == ManeuverType.UNKNOWN }
                    ?.let(::extractRoadNameFromClause)
                ?: if (bestInstructionLine == null) primaryTextLine ?: primaryTitleLine else null
        }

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
            observedMonotonicMs = observedMonotonicMs,
            instructionText = bestInstructionLine?.let(::instructionClause),
            fieldProvenance = fieldLines,
            ruleIds = buildList {
                if (etaText != null) add("ETA_TIME")
                if (bestInstructionLine != null) add(if (maneuver == ManeuverType.UNKNOWN) "TEXT_ONLY_INSTRUCTION" else "KNOWN_DIRECTION")
                if (parsedFollowing != null) add("THEN_STEP")
                if (explicitArrival) add("EXPLICIT_ARRIVAL")
                if (rerouting) add("REROUTING")
            }
        )
    }

    fun toGuidanceObservation(
        parsed: ParsedNotificationGuidance,
        sessionId: String,
        observedMonotonicMs: Long = parsed.observedMonotonicMs,
        ttlMs: Long = GuidanceCapabilityMatrix.NOTIFICATION_TTL_MS,
        isReplayedOnReconnect: Boolean = false
    ): GuidanceObservation {
        val maneuvers = mutableListOf<UpcomingManeuver>()
        if (!parsed.isRerouting && (parsed.maneuver != ManeuverType.UNKNOWN ||
                !parsed.instructionText.isNullOrBlank())
        ) {
            maneuvers.add(
                UpcomingManeuver(
                    sequenceIndex = 0,
                    maneuver = parsed.maneuver,
                    roadName = parsed.nextRoadOrTitle,
                    instructionText = parsed.instructionText,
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
            isExplicitArrival = parsed.isExplicitFinalArrival && !isReplayedOnReconnect,
            isStopOrCleared = false,
            rawSemanticSummary = null,
            isReplayedOnReconnect = isReplayedOnReconnect
        )
    }

    fun isStale(
        parsed: ParsedNotificationGuidance,
        nowEpochMs: Long = System.currentTimeMillis(),
        staleTimeoutMs: Long = DEFAULT_STALE_TIMEOUT_MS
    ): Boolean {
        val elapsed = nowEpochMs - parsed.receivedAtEpochMs
        return elapsed < 0L || elapsed > staleTimeoutMs
    }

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
            gpsStatus = GpsStatus.Unknown,
            networkStatus = NetworkStatus.UNKNOWN,
            topologyQuality = TopologyQuality.UNAVAILABLE,
            currentRoadName = null,
            nextTurn = TurnGuidance(
                maneuver = parsed.maneuver,
                roadName = parsed.nextRoadOrTitle,
                distanceMeters = parsed.distanceMeters,
                instructionText = parsed.instructionText ?: parsed.rawTitle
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
        gpsStatus = GpsStatus.Unknown,
        networkStatus = NetworkStatus.UNKNOWN,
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

    internal fun normalizeText(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            val mapped = when (ch) {
                in '\uFF10'..'\uFF19' -> ('0'.code + (ch.code - '\uFF10'.code)).toChar()
                '\uFF0E' -> '.'
                '\uFF0C' -> ','
                '\uFF0D' -> '-'
                '\u00A0', '\u202F', '\u3000' -> ' '
                else -> ch
            }
            sb.append(mapped)
        }
        return sb.toString()
    }

    internal fun parseDistanceMeters(text: String): Int? {
        val normalized = normalizeText(text)
        val match = DISTANCE_TOKEN_REGEX.find(normalized) ?: return null
        return convertToMeters(match.groupValues[1], match.groupValues[2])
    }

    internal fun parseDurationSeconds(text: String): Int? {
        val normalized = normalizeText(text)
        val match = DURATION_HM_REGEX.find(normalized) ?: return null
        val hours = match.groupValues[1].toLongOrNull() ?: 0L
        val mins = (match.groupValues[2].ifEmpty { match.groupValues[3] }).toLongOrNull() ?: 0L
        if (hours < 0L || mins < 0L) return null
        if (hours > MAX_REASONABLE_DURATION_SECONDS / 3600L) return null
        val total = hours * 3600L + mins * 60L
        if (total <= 0L || total > MAX_REASONABLE_DURATION_SECONDS || total > Int.MAX_VALUE.toLong()) {
            return null
        }
        return total.toInt()
    }

    internal fun extractEtaText(text: String): String? {
        val normalized = normalizeText(text)
        if (normalized.isBlank()) return null
        for (m in ETA_TIME_REGEX.findAll(normalized)) {
            val usePrefixForm = m.groupValues[1].isNotEmpty()
            val timeText = if (usePrefixForm) m.groupValues[1] else m.groupValues[6]
            val zhPrefix = (if (usePrefixForm) m.groupValues[2] else m.groupValues[7]).trim()
            val hour = (if (usePrefixForm) m.groupValues[3] else m.groupValues[8]).toIntOrNull() ?: continue
            val minute = (if (usePrefixForm) m.groupValues[4] else m.groupValues[9]).toIntOrNull() ?: continue
            val amPm = (if (usePrefixForm) m.groupValues[5] else m.groupValues[10]).trim()
            if (minute !in 0..59) continue
            if (zhPrefix.isNotEmpty() && amPm.isNotEmpty()) continue
            val validHour = when {
                amPm.isNotEmpty() -> hour in 1..12
                zhPrefix.isNotEmpty() -> hour in 0..12
                else -> hour in 0..23
            }
            if (!validHour) continue
            return timeText.trim().replace(Regex("""\s+"""), " ").takeIf { it.isNotEmpty() }
        }
        return null
    }

    private fun splitFirstThenClause(line: String): Pair<String?, String>? {
        val match = THEN_CLAUSE_REGEX.find(line) ?: return null
        val before = line.substring(0, match.range.first)
            .trim()
            .trimEnd('·', '•', ',', '，', ';', '；', '-')
            .trim()
            .takeIf { it.isNotEmpty() }
        val rawTail = match.groupValues[1].trim()
        if (rawTail.isEmpty()) return null
        // Truncate any chained 2nd "Then" so later clauses never override the immediate following step
        val chainedMatch = THEN_CLAUSE_REGEX.find(rawTail)
        val firstClause = if (chainedMatch != null) {
            rawTail.substring(0, chainedMatch.range.first)
                .trim()
                .trimEnd('·', '•', ',', '，', ';', '；', '-')
                .trim()
        } else {
            rawTail
        }
        if (firstClause.isEmpty()) return null
        return before to firstClause
    }

    private fun parseFollowingClause(clause: String): ParsedFollowingTurn? {
        val fManeuver = detectManeuver(clause)
        val fDist = parseDistanceMeters(clause)
        val fRoad = extractRoadNameFromClause(clause)
        // Require either a valid navigation maneuver OR an explicit road-name pattern (reject non-nav trailing prose)
        val hasValidRoad = !fRoad.isNullOrBlank() && ROAD_NAME_HINT_REGEX.containsMatchIn(fRoad)
        if (fManeuver == ManeuverType.UNKNOWN && !hasValidRoad && !isTextOnlyInstruction(clause)) {
            return null
        }
        return ParsedFollowingTurn(
            maneuver = fManeuver,
            roadName = fRoad,
            distanceMeters = fDist,
            distanceBasis = if (fDist != null) ManeuverDistanceBasis.FROM_PREVIOUS_TURN else ManeuverDistanceBasis.UNKNOWN,
            rawClause = clause
        )
    }

    private fun isTextOnlyInstruction(text: String): Boolean {
        val clause = text.trim()
        return Regex(
            """^(?:前往|上匝道|下匝道|使用.{1,16}車道|使用.{1,16}车道|靠.{1,8}車道|靠.{1,8}车道|take\s+(?:the\s+)?exit\s+\d+|make\s+(?:a\s+)?u-?turn)""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(clause)
    }

    private fun instructionClause(text: String): String =
        splitFirstThenClause(normalizeText(text))?.first ?: normalizeText(text).trim()

    private fun parseOrdinalExit(value: String): Int? {
        value.toIntOrNull()?.let { return it }
        return when (value) {
            "一" -> 1
            "二" -> 2
            "三" -> 3
            "四" -> 4
            "五" -> 5
            "六" -> 6
            "七" -> 7
            "八" -> 8
            "九" -> 9
            "十" -> 10
            else -> null
        }
    }

    private fun extractRoadNameFromClause(clause: String): String? {
        val normalized = normalizeText(clause)
        // Strip distance token and instruction verbs while preserving the road-name portion.
        val cleaned = normalized
            .replace(DISTANCE_TOKEN_REGEX, " ")
            .replace(
                Regex(
                    """^\s*(?:(?:距離|距离|前方)\s*)?(?:(?:後|后)\s+|再\s*|請\s*|请\s*)?(?:靠左上匝道|靠左下匝道|靠右上匝道|靠右下匝道|向左駛入匝道|向左驶入匝道|向右駛入匝道|向右驶入匝道|急左轉|急右轉|急左转|急右转|微左轉|微右轉|微左转|微右转|向左轉|向右轉|向左转|向右转|左轉|右轉|左转|右转|靠左|靠右|直行|繼續行駛|继续行驶|向左迴轉|向右迴轉|迴轉|掉頭|掉头|匯入|汇入|\bturn\s+left\b|\bturn\s+right\b|\bslight\s+left\b|\bslight\s+right\b|\bkeep\s+left\b|\bkeep\s+right\b|\bsharp\s+left\b|\bsharp\s+right\b|\bexit\s+left\b|\bexit\s+right\b|\bmake\s+a\s+u-?turn\b|\bu-?turn\b|\bcontinue(?:\s+straight)?\b|\bgo\s+straight\b|\bmerge\b|\btake\s+(?:the\s+)?exit\b)\s*""",
                    RegexOption.IGNORE_CASE
                ),
                ""
            )
            .replace(Regex("""^\s*朝\s*"""), "")
            .replace(Regex("""\s*前進$|\s*前进$"""), "")
            .replace(
                Regex(
                    """^\s*(?:進入|进入|上|往|\b(?:onto|on|into|toward|towards)\b)\s*""",
                    RegexOption.IGNORE_CASE
                ),
                ""
            )
            .replace(Regex("""\s+"""), " ")
            .trim()
            .trim(',', '，', '.', '。', '·', '•', '-', ':')
        return cleaned.takeIf { it.length >= 2 }
    }

    internal fun convertToMeters(numStr: String, unitRaw: String): Int? {
        val cleaned = normalizeText(numStr).trim()
        if (cleaned.isEmpty() || cleaned.startsWith("-") || cleaned.startsWith("\u2212")) return null

        val numericStr = when {
            // Thousands separator format: 1,200 or 1,234.5 or 12,345,678
            Regex("""^\d{1,3}(?:,\d{3})+(?:\.\d+)?$""").matches(cleaned) -> cleaned.replace(",", "")
            // Single European decimal comma: 1,2 or 12,5 (comma NOT followed by exactly 3 digits)
            Regex("""^(?:\d+|\.\d+),\d{1,2}$""").matches(cleaned) -> cleaned.replace(",", ".")
            // Standard integer or decimal with dot
            Regex("""^(?:\d+(?:\.\d+)?|\.\d+)$""").matches(cleaned) -> cleaned
            else -> return null
        }

        val value = numericStr.toDoubleOrNull() ?: return null
        if (!value.isFinite() || value < 0.0) return null

        val meters = when (unitRaw.lowercase()) {
            "公里", "千米", "km" -> value * 1000.0
            "mi" -> value * 1609.34
            "ft" -> value * 0.3048
            "yd" -> value * 0.9144
            else -> value
        }
        if (!meters.isFinite() || meters < 0.0 || meters > Int.MAX_VALUE.toDouble()) return null
        // Preserve non-zero sub-meter values (e.g. 0.3 m -> 1 m) so rounding never fabricates 0 m!
        if (meters > 0.0 && meters < 1.0) return 1
        return meters.roundToInt()
    }
}
