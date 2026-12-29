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
 * strictly from `com.google.android.apps.maps` navigation windows (Section 4.2 & 4.3).
 *
 * Strict Compliance & Honesty Guarantees:
 * - Passive read-only: NEVER clicks, scrolls, opens step sheets, or interacts with Google Maps UI.
 * - Filters out non-navigation Google Maps screens (Explore, Search, Place Details, Settings)
 *   so browsing Maps NEVER emits synthetic or false maneuvers.
 * - Extracts 1st maneuver from top active navigation banner, 2nd maneuver ONLY when Maps natively
 *   renders a "Then / 接著 / 随后" sub-banner OR when the user manually views the Directions/Steps
 *   sheet while parked (up to 3 ordered steps with explicit [ManeuverDistanceBasis.FROM_PREVIOUS_TURN]).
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

    private val DURATION_HM_REGEX = Regex(
        """(?:(\d+)\s*(?:小時|小时|(?<![A-Za-z])(?:hrs?|h)(?![A-Za-z]))\s*)?(\d+)\s*(?:分鐘|分钟|(?<![A-Za-z])(?:mins?|min)(?![A-Za-z]))""",
        RegexOption.IGNORE_CASE
    )
    private val DISTANCE_REGEX = Regex(
        """(\d+(?:[.,]\d+)?)\s*(公尺|公里|米|(?<![A-Za-z])(?:km|mi|ft|yd|m)(?![A-Za-z]))""",
        RegexOption.IGNORE_CASE
    )
    private val THEN_PREFIX_REGEX = Regex(
        """^(?:接著|然後|接着|随后|然后|Then)\s*[,，:：]?\s*(.*)$""",
        RegexOption.IGNORE_CASE
    )
    private val NON_NAV_UI_CHROME = setOf(
        "探索", "通勤", "已儲存", "貢獻", "最新動態", "搜尋這裡", "開始", "路線",
        "explore", "saved", "contribute", "updates", "search here", "directions", "start",
        "重新置中", "re-center", "recenter", "靜音", "mute", "搜尋沿途地點", "search along route",
        "步驟", "steps", "設定", "settings", "結束", "exit"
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

        // 1. Check explicit rerouting banner in active navigation
        val hasRerouting = allTexts.any { GoogleMapsNotificationParser.isReroutingText(it, null, null) }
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

        // 2. Check explicit arrival card (must NOT be mere proximity "即將抵達" / "Approaching")
        val hasExplicitArrival = allTexts.any { GoogleMapsNotificationParser.isExplicitArrivalText(it, null, null) }
        if (hasExplicitArrival) {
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
                        roadName = allTexts.firstOrNull { GoogleMapsNotificationParser.isExplicitArrivalText(it, null, null) },
                        distanceMeters = 0,
                        distanceBasis = ManeuverDistanceBasis.FROM_CURRENT_POSITION,
                        source = GuidanceSourceKind.GOOGLE_MAPS_ACCESSIBILITY,
                        observedMonotonicMs = observedMonotonicMs,
                        trustState = GuidanceTrustState.VERIFIED_LIVE
                    )
                ),
                isExplicitArrival = true,
                rawSemanticSummary = "Maps accessibility: explicit arrival"
            )
        }

        // 3. Check if user manually opened the Directions / Steps list (multiple ordered maneuver rows)
        val stepsListManeuvers = extractUserOpenedStepsList(nodes, observedMonotonicMs)
        if (stepsListManeuvers.size >= 2) {
            val (remSec, remDist, etaText) = extractBottomTripMetrics(nodes, bottomBarCutoff)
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

        // 4. Standard live navigation screen: require BOTH top banner navigation cue AND bottom trip bar cue
        //    (or explicit navigation cue + distance) so Explore / Search screens are NEVER mistaken for nav!
        val topNodes = nodes.filter { it.boundsTop in 0..topBannerCutoff && it.combinedLabel.isNotBlank() }
            .sortedBy { it.boundsTop }
        val (remSec, remDist, etaText) = extractBottomTripMetrics(nodes, bottomBarCutoff)

        var primaryDistance: Int? = null
        var primaryManeuver: ManeuverType = ManeuverType.UNKNOWN
        var primaryRoad: String? = null
        var primaryInstruction: String? = null
        var secondManeuver: UpcomingManeuver? = null

        for (node in topNodes) {
            val label = node.combinedLabel
            if (isChromeButtonText(label)) continue

            // Check explicit "Then ..." / "接著..." secondary strip right beneath primary card
            val thenMatch = THEN_PREFIX_REGEX.matchEntire(label)
            if (thenMatch != null) {
                val tail = thenMatch.groupValues[1].trim()
                val m = GoogleMapsNotificationParser.detectManeuver(tail.ifEmpty { label })
                val d = GoogleMapsNotificationParser.parseDistanceMeters(tail)
                if (m != ManeuverType.UNKNOWN || tail.isNotEmpty()) {
                    secondManeuver = UpcomingManeuver(
                        sequenceIndex = 1,
                        maneuver = m,
                        roadName = cleanRoadCandidate(tail) ?: tail.takeIf { it.isNotEmpty() },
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
                val isPureDistance = DISTANCE_REGEX.matches(label.trim())
                if (!isPureDistance && !DURATION_HM_REGEX.matches(label.trim())) {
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
        // Detect explicit step rows (must contain both maneuver direction AND distance, ordered vertically)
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

        val remSec = DURATION_HM_REGEX.find(bottomText)?.let { m ->
            val h = m.groupValues[1].toIntOrNull() ?: 0
            val min = m.groupValues[2].toIntOrNull() ?: 0
            h * 3600 + min * 60
        }
        val remDist = DISTANCE_REGEX.find(bottomText)?.let { m ->
            GoogleMapsNotificationParser.convertToMeters(m.groupValues[1], m.groupValues[2])
        }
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
        for (node in midNodes) {
            val lbl = node.combinedLabel.trim()
            if (lbl.length !in 2..36) continue
            if (isChromeButtonText(lbl)) continue
            if (DISTANCE_REGEX.containsMatchIn(lbl) || DURATION_HM_REGEX.containsMatchIn(lbl)) continue
            if (GoogleMapsNotificationParser.detectManeuver(lbl) != ManeuverType.UNKNOWN) continue
            if (nextRoad != null && lbl.equals(nextRoad, ignoreCase = true)) continue
            val looksLikeRoad = lbl.endsWith("路") || lbl.endsWith("街") || lbl.endsWith("道") ||
                lbl.contains("大道") || lbl.contains("高架") || lbl.contains("國道") || lbl.contains("国道") ||
                lbl.contains("省道") || lbl.contains("快速") || lbl.contains("段") ||
                Regex("""\b(Rd|Road|St|Street|Ave|Blvd|Hwy|Expy|Pkwy|Way|Ln)\b""", RegexOption.IGNORE_CASE).containsMatchIn(lbl) ||
                (node.viewIdResourceName?.lowercase()?.contains("current_road") == true)
            if (looksLikeRoad) {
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
        val stripped = raw
            .replace(DISTANCE_REGEX, "")
            .replace(
                Regex(
                    """(?:前方|距離|距离|後|后|急左轉|急右轉|急左转|急右转|微左轉|微右轉|微左转|微右转|向左轉|向右轉|向左转|向右转|左轉|右轉|左转|右转|靠左|靠右|直行|迴轉|掉头|進入|进入|turn left|turn right|slight left|slight right|keep left|keep right|sharp left|sharp right|make a u-turn|u-turn|continue|merge|take exit|in\s+|onto\s+|on\s+|into\s+|toward\s+|towards\s+)""",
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
