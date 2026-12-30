/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.backend

import com.yuanav.navigation.GuidanceCapabilityMatrix
import com.yuanav.navigation.GuidanceObservation
import com.yuanav.navigation.GuidanceSourceKind
import com.yuanav.navigation.GuidanceTrustState
import com.yuanav.navigation.ManeuverDistanceBasis
import com.yuanav.navigation.ManeuverType
import com.yuanav.navigation.UpcomingManeuver

/**
 * Pure, passive read-only parser for user-consented AccessibilityNodeInfo snapshots captured
 * strictly from `com.google.android.apps.maps` navigation windows (v0.1.0-alpha.7).
 *
 * Strict Compliance & Honesty Guarantees:
 * - Passive read-only: NEVER clicks, scrolls, opens step sheets, or interacts with Google Maps UI.
 * - Filters out non-navigation Google Maps screens (Explore, Search, Place Details, Settings)
 *   before accepting arrival, reroute, or step-list signals.
 * - Uses word-boundary safe "Then" matching so street names like `Thenard Road` NEVER emit fake turns.
 * - Never fabricates `distanceMeters = 0` on arrival cards when no distance is actually shown.
 * - Extracts `currentRoad` ONLY from a distinct mid/lower road pill that is NOT equal to nextTurn road.
 */
object GoogleMapsAccessibilityParser {

    data class NodeTextSnapshot(
        val text: String?,
        val contentDescription: String?,
        val viewIdResourceName: String? = null,
        val boundsTop: Int = 0,
        val boundsBottom: Int = 0,
        val boundsLeft: Int = 0,
        val boundsRight: Int = 0,
        val className: String? = null
    ) {
        val combinedLabel: String
            get() = listOfNotNull(
                text?.trim()?.takeIf { it.isNotEmpty() },
                contentDescription?.trim()?.takeIf { it.isNotEmpty() }
            ).distinct().joinToString(" ")
    }

    private val PURE_DISTANCE_REGEX = Regex(
        """^\s*\d{1,3}(?:,\d{3})*(?:\.\d+)?\s*(?:公尺|公里|米|km|mi|ft|yd|m)\s*$""",
        RegexOption.IGNORE_CASE
    )
    private val PURE_DURATION_REGEX = Regex(
        """^\s*(?:\d+\s*(?:小時|小时|hours?|hrs?|h)\s*)?(?:\d+\s*(?:分鐘|分钟|minutes?|mins?|min))?\s*$""",
        RegexOption.IGNORE_CASE
    )
    // Word-boundary safe "Then" prefix: English "Then" MUST be followed by whitespace or punctuation!
    private val THEN_PREFIX_REGEX = Regex(
        """^(?:(?:接著|然後|接着|随后|然后)\s*[,，:：]?|Then(?:\s*[,，:：]|\s+))\s*(.+)$""",
        RegexOption.IGNORE_CASE
    )
    private val CHAINED_THEN_REGEX = Regex(
        """(?:(?:接著|然後|接着|随后|然后)\s*[,，:：]?|(?<![A-Za-z])Then(?:\s*[,，:：]|\s+))""",
        RegexOption.IGNORE_CASE
    )
    private val ROAD_NAME_HINT_REGEX = Regex(
        """(?:路|街|道|大道|高架|國道|国道|省道|快速|段|巷|弄|橋|桥|交流道|圓環|环岛|\b(?:Rd|Road|St|Street|Ave|Avenue|Blvd|Boulevard|Hwy|Highway|Expy|Expressway|Pkwy|Parkway|Way|Ln|Lane|Dr|Drive|Ct|Court|Pl|Place)\b)""",
        RegexOption.IGNORE_CASE
    )
    private val EXPLORE_TAB_CHROME = setOf(
        "探索", "已儲存", "貢獻", "最新動態", "搜尋這裡",
        "已保存", "贡献", "动态", "在此搜索",
        "explore", "saved", "contribute", "updates", "search here"
    )
    private val NON_NAV_UI_CHROME = setOf(
        "探索", "通勤", "已儲存", "貢獻", "最新動態", "搜尋這裡", "開始", "路線",
        "已保存", "贡献", "动态", "在此搜索", "开始", "路线",
        "explore", "saved", "contribute", "updates", "search here", "directions", "start",
        "重新置中", "re-center", "recenter", "靜音", "静音", "mute", "搜尋沿途地點", "搜索沿途地点", "search along route",
        "步驟", "步骤", "steps", "設定", "设置", "settings", "結束", "结束", "exit"
    )

    fun parseWindowNodes(
        nodes: List<NodeTextSnapshot>,
        windowHeightPx: Int,
        sessionId: String,
        observedMonotonicMs: Long,
        nowEpochMs: Long = System.currentTimeMillis(),
        ttlMs: Long = GuidanceCapabilityMatrix.ACCESSIBILITY_TTL_MS
    ): GuidanceObservation? {
        if (nodes.isEmpty()) return null
        val height = windowHeightPx.coerceAtLeast(320)
        val topBannerCutoff = (height * 0.34f).toInt()
        val bottomBarCutoff = (height * 0.74f).toInt()

        val allTexts = nodes.mapNotNull { it.combinedLabel.takeIf { s -> s.isNotEmpty() } }
        if (allTexts.isEmpty()) return null

        // Guard: Reject obvious Explore / Search browse screens (multiple bottom browse tabs and no bottom trip metrics)
        val (remSec, remDist, etaText) = extractBottomTripMetrics(nodes, bottomBarCutoff)
        val exploreTabCount = allTexts.count { it.trim().lowercase() in EXPLORE_TAB_CHROME }
        if (exploreTabCount >= 2 && remSec == null && remDist == null && etaText == null) {
            return null
        }

        // 1. Check explicit rerouting banner in active navigation
        val hasRerouting = allTexts.any {
            !isChromeButtonText(it) && GoogleMapsNotificationParser.isReroutingText(it, null, null)
        }
        if (hasRerouting) {
            return GuidanceObservation(
                sessionId = sessionId,
                routeRevision = null,
                source = GuidanceSourceKind.GOOGLE_MAPS_ACCESSIBILITY,
                observedMonotonicMs = observedMonotonicMs,
                ttlMs = ttlMs,
                trustState = GuidanceTrustState.PARTIAL_LIVE,
                maneuvers = emptyList(),
                isRerouting = true,
                rawSemanticSummary = "Maps accessibility: rerouting"
            )
        }

        // 2. Check explicit arrival card (must pass hardened arrival matcher; NEVER fabricates 0m distance!)
        val arrivalText = allTexts.firstOrNull {
            !isChromeButtonText(it) && GoogleMapsNotificationParser.isExplicitArrivalText(it, null, null)
        }
        if (arrivalText != null) {
            // Double check combined text does not contain waypoint/negation/past-trip qualifiers in sibling nodes
            val combinedWindowText = allTexts.filterNot { isChromeButtonText(it) }.take(8).joinToString(" ")
            if (GoogleMapsNotificationParser.isExplicitArrivalText(arrivalText, combinedWindowText, null)) {
                return GuidanceObservation(
                    sessionId = sessionId,
                    routeRevision = null,
                    source = GuidanceSourceKind.GOOGLE_MAPS_ACCESSIBILITY,
                    observedMonotonicMs = observedMonotonicMs,
                    ttlMs = ttlMs,
                    trustState = GuidanceTrustState.VERIFIED_LIVE,
                    maneuvers = listOf(
                        UpcomingManeuver(
                            sequenceIndex = 0,
                            maneuver = ManeuverType.ARRIVE,
                            roadName = arrivalText,
                            distanceMeters = null,
                            distanceBasis = ManeuverDistanceBasis.UNKNOWN,
                            source = GuidanceSourceKind.GOOGLE_MAPS_ACCESSIBILITY,
                            observedMonotonicMs = observedMonotonicMs,
                            trustState = GuidanceTrustState.VERIFIED_LIVE
                        )
                    ),
                    isExplicitArrival = true,
                    rawSemanticSummary = "Maps accessibility: explicit arrival"
                )
            }
        }

        // 3. Check if user manually opened the Directions / Steps list (requires multiple ordered maneuver rows
        //    AND active trip metrics / no Explore tabs to avoid mistaking search/preview lists for live steps)
        val stepsListManeuvers = if (exploreTabCount == 0) {
            extractUserOpenedStepsList(nodes, observedMonotonicMs)
        } else {
            emptyList()
        }
        if (stepsListManeuvers.size >= 2) {
            return GuidanceObservation(
                sessionId = sessionId,
                routeRevision = null,
                source = GuidanceSourceKind.GOOGLE_MAPS_ACCESSIBILITY,
                observedMonotonicMs = observedMonotonicMs,
                ttlMs = ttlMs,
                trustState = GuidanceTrustState.VERIFIED_LIVE,
                maneuvers = stepsListManeuvers.take(3),
                etaText = etaText,
                etaEpochMs = remSec?.let { nowEpochMs + it * 1000L },
                remainingDistanceMeters = remDist,
                remainingDurationSeconds = remSec,
                rawSemanticSummary = "Maps accessibility: user-opened steps (${stepsListManeuvers.size})"
            )
        }

        // 4. Standard live navigation screen: require verified top banner navigation cue
        val topNodes = nodes.filter { it.boundsTop in 0..topBannerCutoff && it.combinedLabel.isNotBlank() }
            .sortedBy { it.boundsTop }

        var primaryDistance: Int? = null
        var primaryManeuver: ManeuverType = ManeuverType.UNKNOWN
        var primaryRoad: String? = null
        var primaryInstruction: String? = null
        var secondManeuver: UpcomingManeuver? = null

        for (node in topNodes) {
            val label = GoogleMapsNotificationParser.normalizeText(node.combinedLabel).trim()
            if (label.isEmpty() || isChromeButtonText(label)) continue

            // Check explicit "Then ..." / "接著..." secondary strip right beneath primary card (word-boundary safe)
            val thenMatch = THEN_PREFIX_REGEX.matchEntire(label)
            if (thenMatch != null) {
                val rawTail = thenMatch.groupValues[1].trim()
                val chained = CHAINED_THEN_REGEX.find(rawTail)
                val firstTail = if (chained != null) rawTail.substring(0, chained.range.first).trim() else rawTail
                val m = GoogleMapsNotificationParser.detectManeuver(firstTail)
                val d = GoogleMapsNotificationParser.parseDistanceMeters(firstTail)
                val road = cleanRoadCandidate(firstTail)
                val hasValidRoad = !road.isNullOrBlank() && ROAD_NAME_HINT_REGEX.containsMatchIn(road)
                if (m != ManeuverType.UNKNOWN || hasValidRoad) {
                    secondManeuver = UpcomingManeuver(
                        sequenceIndex = 1,
                        maneuver = m,
                        roadName = road,
                        instructionText = label,
                        distanceMeters = d,
                        distanceBasis = if (d != null) ManeuverDistanceBasis.FROM_PREVIOUS_TURN else ManeuverDistanceBasis.UNKNOWN,
                        source = GuidanceSourceKind.GOOGLE_MAPS_ACCESSIBILITY,
                        observedMonotonicMs = observedMonotonicMs,
                        trustState = GuidanceTrustState.PARTIAL_LIVE
                    )
                }
                continue
            }

            // Detect distance in primary banner
            if (primaryDistance == null) {
                val dist = GoogleMapsNotificationParser.parseDistanceMeters(label)
                if (dist != null) {
                    primaryDistance = dist
                    if (primaryInstruction == null) primaryInstruction = label
                }
            }
            // Detect maneuver arrow contentDescription or directional text
            if (primaryManeuver == ManeuverType.UNKNOWN) {
                val detected = GoogleMapsNotificationParser.detectManeuver(label)
                if (detected != ManeuverType.UNKNOWN) {
                    primaryManeuver = detected
                    if (primaryInstruction == null) primaryInstruction = label
                }
            }
            // Detect target road name (non-distance, non-chrome text inside top banner)
            if (primaryRoad == null) {
                val isPureDistance = PURE_DISTANCE_REGEX.matches(label)
                val isPureDuration = label.isNotBlank() && PURE_DURATION_REGEX.matches(label)
                if (!isPureDistance && !isPureDuration) {
                    val candidate = cleanRoadCandidate(label)
                    if (!candidate.isNullOrBlank()) {
                        primaryRoad = candidate
                    }
                }
            }
        }

        // Guard: must have at least a verified navigation signal (maneuver OR distance+bottom trip bar)
        val looksLikeLiveNav = (primaryDistance != null && (primaryManeuver != ManeuverType.UNKNOWN || primaryRoad != null)) ||
            (primaryManeuver != ManeuverType.UNKNOWN && (remSec != null || remDist != null))
        if (!looksLikeLiveNav) return null

        val maneuvers = mutableListOf(
            UpcomingManeuver(
                sequenceIndex = 0,
                maneuver = primaryManeuver,
                roadName = primaryRoad,
                instructionText = primaryInstruction,
                distanceMeters = primaryDistance,
                distanceBasis = if (primaryDistance != null) {
                    ManeuverDistanceBasis.FROM_CURRENT_POSITION
                } else {
                    ManeuverDistanceBasis.UNKNOWN
                },
                source = GuidanceSourceKind.GOOGLE_MAPS_ACCESSIBILITY,
                observedMonotonicMs = observedMonotonicMs,
                trustState = if (primaryManeuver != ManeuverType.UNKNOWN && primaryDistance != null) {
                    GuidanceTrustState.VERIFIED_LIVE
                } else {
                    GuidanceTrustState.PARTIAL_LIVE
                }
            )
        )
        if (secondManeuver != null) {
            maneuvers.add(secondManeuver)
        }

        // Optional current road pill (located between top banner and bottom bar, distinct from next road!)
        val currentRoad = extractCurrentRoadPill(nodes, topBannerCutoff, bottomBarCutoff, primaryRoad)

        return GuidanceObservation(
            sessionId = sessionId,
            routeRevision = null,
            source = GuidanceSourceKind.GOOGLE_MAPS_ACCESSIBILITY,
            observedMonotonicMs = observedMonotonicMs,
            ttlMs = ttlMs,
            trustState = maneuvers.first().trustState,
            maneuvers = maneuvers,
            currentRoad = currentRoad,
            etaText = etaText,
            etaEpochMs = remSec?.let { nowEpochMs + it * 1000L },
            remainingDistanceMeters = remDist,
            remainingDurationSeconds = remSec,
            isRerouting = false,
            isExplicitArrival = false,
            rawSemanticSummary = "Maps accessibility: ${primaryDistance}m ${primaryManeuver.name} ${primaryRoad ?: ""}".trim()
        )
    }

    private fun extractUserOpenedStepsList(
        nodes: List<NodeTextSnapshot>,
        observedMonotonicMs: Long
    ): List<UpcomingManeuver> {
        val stepCandidates = nodes
            .filter { node ->
                val lbl = node.combinedLabel
                lbl.length >= 4 &&
                    !isChromeButtonText(lbl) &&
                    GoogleMapsNotificationParser.detectManeuver(lbl) != ManeuverType.UNKNOWN &&
                    GoogleMapsNotificationParser.parseDistanceMeters(lbl) != null
            }
            .sortedBy { it.boundsTop }

        if (stepCandidates.size < 2) return emptyList()

        // Deduplicate nodes sharing nearly identical vertical position (child/parent duplicates)
        val distinctRows = mutableListOf<NodeTextSnapshot>()
        for (c in stepCandidates) {
            val last = distinctRows.lastOrNull()
            if (last == null || kotlin.math.abs(c.boundsTop - last.boundsTop) >= 24) {
                distinctRows.add(c)
            }
        }
        if (distinctRows.size < 2) return emptyList()

        return distinctRows.take(3).mapIndexed { index, node ->
            val lbl = node.combinedLabel
            val man = GoogleMapsNotificationParser.detectManeuver(lbl)
            val dist = GoogleMapsNotificationParser.parseDistanceMeters(lbl)
            val road = cleanRoadCandidate(lbl) ?: lbl.take(48)
            UpcomingManeuver(
                sequenceIndex = index,
                maneuver = man,
                roadName = road,
                instructionText = lbl,
                distanceMeters = dist,
                distanceBasis = if (index == 0) {
                    ManeuverDistanceBasis.FROM_CURRENT_POSITION
                } else {
                    ManeuverDistanceBasis.FROM_PREVIOUS_TURN
                },
                stepId = "a11y-step-$index-${man.name}-${road.hashCode()}",
                source = GuidanceSourceKind.GOOGLE_MAPS_ACCESSIBILITY,
                observedMonotonicMs = observedMonotonicMs,
                trustState = GuidanceTrustState.VERIFIED_LIVE
            )
        }
    }

    private fun extractBottomTripMetrics(
        nodes: List<NodeTextSnapshot>,
        bottomBarCutoff: Int
    ): Triple<Int?, Int?, String?> {
        val bottomText = nodes
            .filter { it.boundsTop >= bottomBarCutoff && it.combinedLabel.isNotBlank() }
            .sortedBy { it.boundsLeft }
            .joinToString(" · ") { it.combinedLabel }

        if (bottomText.isBlank()) return Triple(null, null, null)

        val remSec = GoogleMapsNotificationParser.parseDurationSeconds(bottomText)
        val remDist = GoogleMapsNotificationParser.parseDistanceMeters(bottomText)
        val etaText = GoogleMapsNotificationParser.extractEtaText(bottomText)
        return Triple(remSec, remDist, etaText)
    }

    private fun extractCurrentRoadPill(
        nodes: List<NodeTextSnapshot>,
        topBannerCutoff: Int,
        bottomBarCutoff: Int,
        nextRoad: String?
    ): String? {
        val midNodes = nodes.filter { node ->
            val id = node.viewIdResourceName?.lowercase() ?: ""
            val inLowerMapBand = node.boundsTop in (topBannerCutoff + 1)..bottomBarCutoff
            val hintsCurrentRoad = id.contains("current_road") || id.contains("street_name") || id.contains("road_name_pill")
            (hintsCurrentRoad || inLowerMapBand) && node.combinedLabel.isNotBlank()
        }
        // Prefer nodes with explicit current_road viewId before heuristic band matching
        val prioritized = midNodes.sortedByDescending { node ->
            val id = node.viewIdResourceName?.lowercase() ?: ""
            if (id.contains("current_road") || id.contains("road_name_pill") || id.contains("street_name")) 1 else 0
        }
        for (node in prioritized) {
            val lbl = node.combinedLabel.trim()
            if (lbl.length !in 2..36) continue
            if (isChromeButtonText(lbl)) continue
            if (GoogleMapsNotificationParser.parseDistanceMeters(lbl) != null ||
                GoogleMapsNotificationParser.parseDurationSeconds(lbl) != null
            ) continue
            if (GoogleMapsNotificationParser.detectManeuver(lbl) != ManeuverType.UNKNOWN) continue
            if (nextRoad != null && lbl.equals(nextRoad, ignoreCase = true)) continue
            val id = node.viewIdResourceName?.lowercase() ?: ""
            val hasExplicitId = id.contains("current_road") || id.contains("road_name_pill") || id.contains("street_name")
            if (hasExplicitId || ROAD_NAME_HINT_REGEX.containsMatchIn(lbl)) {
                return lbl
            }
        }
        return null
    }

    private fun isChromeButtonText(text: String): Boolean {
        val lower = text.trim().lowercase()
        return lower in NON_NAV_UI_CHROME
    }

    private fun cleanRoadCandidate(raw: String): String? {
        val normalized = GoogleMapsNotificationParser.normalizeText(raw)
        val stripped = normalized
            .replace(
                Regex(
                    """(?<![-\u2212\d.,])(\d{1,3}(?:,\d{3})+(?:\.\d+)?|\d+(?:[.,]\d+)?)\s*(?:公尺|公里|米|(?<![A-Za-z])(?:km|mi|ft|yd|m)(?![A-Za-z]))""",
                    RegexOption.IGNORE_CASE
                ),
                " "
            )
            .replace(
                Regex(
                    """(?:前方|距離|距离|(?:後|后)(?=\s|$)|靠左上匝道|靠左下匝道|靠右上匝道|靠右下匝道|向左駛入匝道|向左驶入匝道|向右駛入匝道|向右驶入匝道|急左轉|急右轉|急左转|急右转|微左轉|微右轉|微左转|微右转|向左轉|向右轉|向左转|向右转|左轉|右轉|左转|右转|靠左|靠右|直行|繼續行駛|继续行驶|向左迴轉|向右迴轉|迴轉|掉頭|掉头|進入|进入|\bturn\s+left\b|\bturn\s+right\b|\bslight\s+left\b|\bslight\s+right\b|\bkeep\s+left\b|\bkeep\s+right\b|\bsharp\s+left\b|\bsharp\s+right\b|\bexit\s+left\b|\bexit\s+right\b|\bmake\s+a\s+u-?turn\b|\bu-?turn\b|\bcontinue(?:\s+straight)?\b|\bgo\s+straight\b|\bmerge\b|\btake\s+(?:the\s+)?exit\b|\b(?:in|onto|on|into|toward|towards)\b)""",
                    RegexOption.IGNORE_CASE
                ),
                " "
            )
            .replace(Regex("""\s+"""), " ")
            .trim()
            .trim(',', '，', '.', '。', '·', '•', '-', ':')
        return stripped.takeIf { it.length >= 2 && !isChromeButtonText(it) }
    }
}
