/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.navigation

/**
 * Deterministic multi-source guidance fusion & freshness engine (Section 4.5).
 *
 * Strict Safety & Anti-Fabrication Guarantees:
 * 1. Every observation is isolated by `sessionId` and optional `routeRevision`.
 * 2. Uses monotonic clock (`elapsedRealtime` / injected test clock) for per-source & per-field TTL.
 * 3. 1st maneuver prefers freshest trusted native source (Notification / Passive Accessibility / AA Ch10).
 * 4. 2nd & 3rd maneuvers are ONLY surfaced when sequence-consistent for the active session & route:
 *    - Rerouting / off-route IMMEDIATELY clears all 2nd & 3rd maneuvers and cached route sequences.
 *    - When `routeRevision` is unavailable and the 1st maneuver changes unexpectedly, old 2nd/3rd
 *      maneuvers are IMMEDIATELY cleared rather than displaying stale old-route turns.
 * 5. `currentRoad` is NEVER populated from `nextTurn.roadName`.
 * 6. On simultaneous directional conflict between sources, uncertain fields & secondary maneuvers
 *    are cleared rather than guessing; experimental OCR NEVER overrides a trusted native source
 *    and NEVER emits unverified maneuvers on its own.
 */
class NavigationGuidanceFusionEngine(
    private val nowMonotonicMs: () -> Long = { System.nanoTime() / 1_000_000L }
) {
    companion object {
        const val SIMULTANEOUS_CONFLICT_WINDOW_MS = 3_000L
        const val SOURCE_FUSION_OVERLAP_WINDOW_MS = 10_000L
    }

    private var activeSessionId: String = "session-0"
    private var activeRouteRevision: String? = null
    private val latestBySource = LinkedHashMap<GuidanceSourceKind, GuidanceObservation>()

    // Verified route step sequence cache (only valid while anchored to active session & consistent 1st turn)
    private var cachedSequenceSessionId: String? = null
    private var cachedSequenceRevision: String? = null
    private var cachedAnchorSignature: String? = null
    private var cachedFollowingTurns: List<UpcomingManeuver> = emptyList()
    private var cachedFollowingObservedMs: Long = 0L
    private var cachedFollowingTtlMs: Long = GuidanceCapabilityMatrix.ACCESSIBILITY_TTL_MS

    fun activeSessionId(): String = activeSessionId

    /**
     * Starts a new navigation session, atomically clearing all prior observations, cached turns,
     * and secondary fields so stale route data can NEVER leak across destinations.
     */
    @Synchronized
    fun startNewSession(sessionId: String) {
        activeSessionId = sessionId
        activeRouteRevision = null
        latestBySource.clear()
        clearCachedFollowingSequence()
    }

    /**
     * Clears all live guidance (e.g., on arrival, manual cancel, or return to standby).
     */
    @Synchronized
    fun clearAll() {
        activeRouteRevision = null
        latestBySource.clear()
        clearCachedFollowingSequence()
    }

    /**
     * Explicitly notifies the engine that a data source disconnected or had its permission revoked.
     * Clears ONLY that source's cached observations (never treats disconnect as arrival!).
     */
    @Synchronized
    fun onSourceDisconnectedOrRevoked(source: GuidanceSourceKind) {
        latestBySource.remove(source)
        if (cachedFollowingTurns.any { it.source == source }) {
            clearCachedFollowingSequence()
        }
    }

    /**
     * Explicitly notifies rerouting / off-route: immediately purges 2nd & 3rd turns and route sequence.
     */
    @Synchronized
    fun onReroutingDetected(sessionId: String) {
        if (sessionId != activeSessionId) return
        activeRouteRevision = null
        clearCachedFollowingSequence()
    }

    @Synchronized
    fun ingest(observation: GuidanceObservation): FusedGuidanceState {
        // Ignore stale observations belonging to a different session
        if (observation.sessionId != activeSessionId) {
            return evaluate(nowMonotonicMs())
        }

        // Experimental OCR must NEVER produce standalone unverified turns or low-confidence noise
        if (observation.source == GuidanceSourceKind.LOCAL_OCR_EXPERIMENTAL) {
            if (observation.trustState == GuidanceTrustState.DEGRADED_LOW_CONFIDENCE ||
                observation.trustState == GuidanceTrustState.CONFLICTED ||
                observation.trustState == GuidanceTrustState.STALE
            ) {
                latestBySource.remove(GuidanceSourceKind.LOCAL_OCR_EXPERIMENTAL)
                return evaluate(nowMonotonicMs())
            }
        }

        if (observation.isStopOrCleared) {
            latestBySource.remove(observation.source)
            if (cachedFollowingTurns.any { it.source == observation.source }) {
                clearCachedFollowingSequence()
            }
            return evaluate(nowMonotonicMs())
        }

        if (observation.isRerouting) {
            // Immediately purge any previously cached 2nd & 3rd turns AND strip old maneuvers from ALL sources on reroute!
            activeRouteRevision = null
            clearCachedFollowingSequence()
            for ((src, existing) in latestBySource.entries.toList()) {
                latestBySource[src] = existing.copy(maneuvers = emptyList())
            }
            latestBySource[observation.source] = observation.copy(
                maneuvers = emptyList(),
                isRerouting = true
            )
            return evaluate(nowMonotonicMs())
        }

        // Route revision change check (when available)
        if (observation.routeRevision != null &&
            activeRouteRevision != null &&
            observation.routeRevision != activeRouteRevision
        ) {
            clearCachedFollowingSequence()
        }
        if (observation.routeRevision != null) {
            activeRouteRevision = observation.routeRevision
        }

        // Check consistency of primary maneuver against cached following sequence when revision is unavailable
        val newPrimary = observation.maneuvers.firstOrNull()
        if (newPrimary != null && cachedFollowingTurns.isNotEmpty()) {
            val newSig = maneuverSignature(newPrimary)
            val revisionMismatch = observation.routeRevision != null &&
                cachedSequenceRevision != null &&
                observation.routeRevision != cachedSequenceRevision
            val sameAnchor = cachedAnchorSignature != null && isCompatibleAnchor(cachedAnchorSignature!!, newSig)
            if (revisionMismatch || !sameAnchor) {
                // Step changed or diverged without matching revision -> clear old 2nd/3rd immediately!
                clearCachedFollowingSequence()
            }
        }

        // Store sanitized maneuvers (never allow >3, enforce monotonic sequenceIndex 0..2)
        val sanitizedManeuvers = observation.maneuvers
            .sortedBy { it.sequenceIndex }
            .take(3)
            .mapIndexed { idx, m ->
                if (idx == 0) m.copy(sequenceIndex = 0)
                else m.copy(
                    sequenceIndex = idx,
                    // Never allow unverified secondary turns to claim FROM_CURRENT_POSITION without explicit proof
                    distanceBasis = if (m.distanceMeters == null) ManeuverDistanceBasis.UNKNOWN else m.distanceBasis
                )
            }

        // Sanitize currentRoad: NEVER let nextTurn road masquerade as currentRoad when identical & unverified
        val primaryRoad = sanitizedManeuvers.firstOrNull()?.roadName?.trim()
        val sanitizedCurrentRoad = observation.currentRoad?.trim()?.takeIf { cur ->
            cur.isNotEmpty() && !(observation.source == GuidanceSourceKind.GOOGLE_MAPS_NOTIFICATION && cur.equals(primaryRoad, ignoreCase = true))
        }

        val cleanObs = observation.copy(
            maneuvers = sanitizedManeuvers,
            currentRoad = sanitizedCurrentRoad
        )
        latestBySource[observation.source] = cleanObs

        // Update verified following sequence cache if this trusted native source supplied >=2 maneuvers
        if (isTrustedNativeSource(observation.source) && sanitizedManeuvers.size >= 2) {
            cachedSequenceSessionId = activeSessionId
            cachedSequenceRevision = observation.routeRevision
            cachedAnchorSignature = maneuverSignature(sanitizedManeuvers[0])
            cachedFollowingTurns = sanitizedManeuvers.drop(1)
            cachedFollowingObservedMs = observation.observedMonotonicMs
            cachedFollowingTtlMs = observation.ttlMs
        }

        return evaluate(nowMonotonicMs())
    }

    @Synchronized
    fun evaluate(nowMs: Long = nowMonotonicMs()): FusedGuidanceState {
        var staleCleared = false
        val freshTrusted = mutableListOf<GuidanceObservation>()

        val iterator = latestBySource.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            val obs = entry.value
            val age = nowMs - obs.observedMonotonicMs
            if (age < 0L || age > obs.ttlMs) {
                iterator.remove()
                staleCleared = true
            } else if (isTrustedNativeSource(obs.source)) {
                freshTrusted.add(obs)
            }
        }

        // Expire cached following sequence if stale
        if (cachedFollowingTurns.isNotEmpty()) {
            val cacheAge = nowMs - cachedFollowingObservedMs
            if (cachedSequenceSessionId != activeSessionId || cacheAge < 0L || cacheAge > cachedFollowingTtlMs) {
                clearCachedFollowingSequence()
                staleCleared = true
            }
        }

        // Notice: Experimental OCR alone is NEVER surfaced as live maneuvers!
        if (freshTrusted.isEmpty()) {
            return FusedGuidanceState(
                sessionId = activeSessionId,
                routeRevision = activeRouteRevision,
                primarySource = null,
                contributingSources = emptySet(),
                trustState = if (staleCleared) GuidanceTrustState.STALE else GuidanceTrustState.UNAVAILABLE,
                isRerouting = false,
                isExplicitArrival = false,
                maneuvers = emptyList(),
                currentRoad = null,
                destinationName = null,
                etaText = null,
                etaEpochMs = null,
                remainingDistanceMeters = null,
                remainingDurationSeconds = null,
                conflictNote = null,
                staleCleared = staleCleared
            )
        }

        // If any fresh trusted source reports rerouting -> suppress maneuvers cleanly
        val reroutingObs = freshTrusted.filter { it.isRerouting }.maxByOrNull { it.observedMonotonicMs }
        val nonReroutingNewest = freshTrusted.filter { !it.isRerouting }.maxByOrNull { it.observedMonotonicMs }
        if (reroutingObs != null && (nonReroutingNewest == null || reroutingObs.observedMonotonicMs >= nonReroutingNewest.observedMonotonicMs)) {
            clearCachedFollowingSequence()
            return FusedGuidanceState(
                sessionId = activeSessionId,
                routeRevision = null,
                primarySource = reroutingObs.source,
                contributingSources = freshTrusted.map { it.source }.toSet(),
                trustState = GuidanceTrustState.PARTIAL_LIVE,
                isRerouting = true,
                isExplicitArrival = false,
                maneuvers = emptyList(),
                currentRoad = selectFreshestField(freshTrusted) { it.currentRoad },
                destinationName = selectFreshestField(freshTrusted) { it.destinationName },
                etaText = null,
                etaEpochMs = null,
                remainingDistanceMeters = null,
                remainingDurationSeconds = null,
                conflictNote = null,
                staleCleared = staleCleared
            )
        }

        // Select freshest trusted source providing a 1st maneuver
        val withFirstManeuver = freshTrusted
            .filter { it.maneuvers.isNotEmpty() }
            .sortedByDescending { it.observedMonotonicMs }

        val primaryObs = withFirstManeuver.firstOrNull()
            ?: freshTrusted.maxBy { it.observedMonotonicMs }

        // Check simultaneous directional conflict between two trusted native sources
        var conflictNote: String? = null
        var resolvedManeuvers: List<UpcomingManeuver> = emptyList()
        var trust = primaryObs.trustState

        if (withFirstManeuver.size >= 2) {
            val top = withFirstManeuver[0]
            val second = withFirstManeuver[1]
            val deltaMs = kotlin.math.abs(top.observedMonotonicMs - second.observedMonotonicMs)
            val m1 = top.maneuvers.first()
            val m2 = second.maneuvers.first()
            if (deltaMs <= SIMULTANEOUS_CONFLICT_WINDOW_MS && isDirectionalConflict(m1.maneuver, m2.maneuver)) {
                // Conflicting turn directions observed simultaneously -> hide conflicting maneuver direction & drop 2nd/3rd!
                conflictNote = "Conflicting maneuver direction between ${top.source.name} (${m1.maneuver}) and ${second.source.name} (${m2.maneuver})"
                trust = GuidanceTrustState.CONFLICTED
                clearCachedFollowingSequence()
                // Keep only unambiguous non-conflicting fields (road/distance if matching, maneuver=UNKNOWN)
                val agreedRoad = if (m1.roadName.equals(m2.roadName, ignoreCase = true)) m1.roadName else null
                val agreedDist = if (m1.distanceMeters != null && m2.distanceMeters != null &&
                    kotlin.math.abs(m1.distanceMeters - m2.distanceMeters) <= 60
                ) m1.distanceMeters else null
                resolvedManeuvers = if (agreedRoad != null || agreedDist != null) {
                    listOf(
                        UpcomingManeuver(
                            sequenceIndex = 0,
                            maneuver = ManeuverType.UNKNOWN,
                            roadName = agreedRoad,
                            instructionText = null,
                            distanceMeters = agreedDist,
                            distanceBasis = if (agreedDist != null) ManeuverDistanceBasis.FROM_CURRENT_POSITION else ManeuverDistanceBasis.UNKNOWN,
                            source = top.source,
                            observedMonotonicMs = top.observedMonotonicMs,
                            trustState = GuidanceTrustState.CONFLICTED
                        )
                    )
                } else {
                    emptyList()
                }
            }
        }

        if (conflictNote == null && primaryObs.maneuvers.isNotEmpty()) {
            val primaryFirst = enrichFirstManeuver(primaryObs, freshTrusted)
            val following = resolveConsistentFollowingTurns(primaryFirst, primaryObs, freshTrusted, nowMs)
            resolvedManeuvers = listOf(primaryFirst) + following
        }

        val explicitArrival = freshTrusted.any { it.isExplicitArrival }

        return FusedGuidanceState(
            sessionId = activeSessionId,
            routeRevision = activeRouteRevision,
            primarySource = primaryObs.source,
            contributingSources = freshTrusted.map { it.source }.toSet(),
            trustState = trust,
            isRerouting = false,
            isExplicitArrival = explicitArrival,
            maneuvers = resolvedManeuvers,
            currentRoad = selectFreshestField(freshTrusted) { it.currentRoad },
            destinationName = selectFreshestField(freshTrusted) { it.destinationName },
            etaText = selectFreshestField(freshTrusted) { it.etaText },
            etaEpochMs = selectFreshestField(freshTrusted) { it.etaEpochMs },
            remainingDistanceMeters = selectFreshestField(freshTrusted) { it.remainingDistanceMeters },
            remainingDurationSeconds = selectFreshestField(freshTrusted) { it.remainingDurationSeconds },
            conflictNote = conflictNote,
            staleCleared = staleCleared
        )
    }

    /**
     * Converts fused guidance into the legacy [NavigationSnapshot] model for compatibility with
     * existing renderers, while callers can read [FusedGuidanceState.maneuvers] directly for 1-3 turns.
     */
    fun toNavigationSnapshot(fused: FusedGuidanceState, nowEpochMs: Long = System.currentTimeMillis()): NavigationSnapshot? {
        if (fused.primarySource == null || (fused.maneuvers.isEmpty() && !fused.isRerouting && !fused.isExplicitArrival)) {
            return null
        }
        val first = fused.firstManeuver
        val second = fused.secondManeuver
        val mode = when (fused.primarySource) {
            GuidanceSourceKind.ANDROID_AUTO_CHANNEL_10 -> DataMode.ANDROID_AUTO_SELF_MODE_BRIDGE
            GuidanceSourceKind.SIMULATION_DEV_ONLY -> DataMode.SIMULATION
            else -> DataMode.GOOGLE_MAPS_NOTIFICATION_COMPANION
        }
        val providerLabel = when (fused.primarySource) {
            GuidanceSourceKind.GOOGLE_MAPS_NOTIFICATION -> "Google Maps 導航通知"
            GuidanceSourceKind.GOOGLE_MAPS_ACCESSIBILITY -> "Google Maps 無障礙輔助"
            GuidanceSourceKind.ANDROID_AUTO_CHANNEL_10 -> "AA Channel 10（實驗）"
            else -> "Google Maps 分割輔助"
        }
        return NavigationSnapshot(
            dataMode = mode,
            providerDisplayName = providerLabel,
            isSimulated = mode == DataMode.SIMULATION,
            routingState = when {
                fused.isExplicitArrival -> RoutingState.ARRIVED
                fused.isRerouting -> RoutingState.OFF_ROUTE_REROUTING
                else -> RoutingState.ACTIVE
            },
            gpsStatus = GpsStatus.Locked(15f),
            networkStatus = NetworkStatus.ONLINE,
            topologyQuality = TopologyQuality.UNAVAILABLE,
            currentRoadName = fused.currentRoad?.value,
            nextTurn = first?.let {
                TurnGuidance(
                    maneuver = it.maneuver,
                    roadName = it.roadName,
                    distanceMeters = it.distanceMeters,
                    instructionText = it.instructionText
                )
            },
            followingTurn = second?.let {
                FollowingTurnGuidance(
                    maneuver = it.maneuver,
                    roadName = it.roadName,
                    distanceMeters = it.distanceMeters,
                    distanceBasis = when (it.distanceBasis) {
                        ManeuverDistanceBasis.FROM_CURRENT_POSITION -> SecondTurnDistanceBasis.FROM_CURRENT_POSITION
                        ManeuverDistanceBasis.FROM_PREVIOUS_TURN -> SecondTurnDistanceBasis.FROM_NEXT_TURN
                        ManeuverDistanceBasis.UNKNOWN -> SecondTurnDistanceBasis.UNKNOWN
                    }
                )
            },
            remainingDurationSeconds = fused.remainingDurationSeconds?.value,
            remainingDistanceMeters = fused.remainingDistanceMeters?.value,
            etaEpochMs = fused.etaEpochMs?.value
                ?: fused.remainingDurationSeconds?.value?.let { nowEpochMs + it * 1000L },
            speedMps = null,
            headingDegrees = null,
            vehiclePosition = null,
            currentRouteSegmentIndex = 0,
            activeRoute = null,
            attributionText = providerLabel,
            statusBanner = fused.conflictNote
        )
    }

    private fun enrichFirstManeuver(
        primaryObs: GuidanceObservation,
        freshTrusted: List<GuidanceObservation>
    ): UpcomingManeuver {
        var first = primaryObs.maneuvers.first()
        // If primary source lacks maneuver icon (UNKNOWN) or roadName, fill ONLY from an agreeing fresh trusted source
        for (other in freshTrusted) {
            if (other.source == primaryObs.source) continue
            if (kotlin.math.abs(primaryObs.observedMonotonicMs - other.observedMonotonicMs) > SOURCE_FUSION_OVERLAP_WINDOW_MS) {
                continue
            }
            val otherFirst = other.maneuvers.firstOrNull() ?: continue
            if (first.maneuver == ManeuverType.UNKNOWN && otherFirst.maneuver != ManeuverType.UNKNOWN) {
                first = first.copy(maneuver = otherFirst.maneuver)
            }
            if (first.roadName.isNullOrBlank() && !otherFirst.roadName.isNullOrBlank()) {
                first = first.copy(roadName = otherFirst.roadName)
            }
            if (first.distanceMeters == null && otherFirst.distanceMeters != null) {
                first = first.copy(
                    distanceMeters = otherFirst.distanceMeters,
                    distanceBasis = otherFirst.distanceBasis
                )
            }
        }
        return first
    }

    private fun resolveConsistentFollowingTurns(
        primaryFirst: UpcomingManeuver,
        primaryObs: GuidanceObservation,
        freshTrusted: List<GuidanceObservation>,
        nowMs: Long
    ): List<UpcomingManeuver> {
        // 1. Direct from primary observation if it natively carries >= 2 verified steps
        if (primaryObs.maneuvers.size >= 2) {
            return primaryObs.maneuvers.drop(1).take(2)
        }
        // 2. Corroborated from another fresh trusted source whose 1st turn agrees with primaryFirst
        val primarySig = maneuverSignature(primaryFirst)
        val matchingSecondary = freshTrusted
            .filter { it.source != primaryObs.source && it.maneuvers.size >= 2 }
            .filter { kotlin.math.abs(it.observedMonotonicMs - primaryObs.observedMonotonicMs) <= SOURCE_FUSION_OVERLAP_WINDOW_MS }
            .filter { isCompatibleAnchor(maneuverSignature(it.maneuvers.first()), primarySig) }
            .maxByOrNull { it.observedMonotonicMs }
        if (matchingSecondary != null) {
            return matchingSecondary.maneuvers.drop(1).take(2)
        }
        // 3. Cached verified sequence ONLY if same session, fresh, and anchor still matches primaryFirst
        if (cachedFollowingTurns.isNotEmpty() &&
            cachedSequenceSessionId == activeSessionId &&
            (nowMs - cachedFollowingObservedMs) <= cachedFollowingTtlMs &&
            cachedAnchorSignature != null &&
            isCompatibleAnchor(cachedAnchorSignature!!, primarySig)
        ) {
            return cachedFollowingTurns.take(2)
        }
        return emptyList()
    }

    private fun <T> selectFreshestField(
        observations: List<GuidanceObservation>,
        extractor: (GuidanceObservation) -> T?
    ): TimedField<T>? {
        val winner = observations
            .mapNotNull { obs -> extractor(obs)?.let { value -> obs to value } }
            .maxByOrNull { it.first.observedMonotonicMs }
            ?: return null
        return TimedField(
            value = winner.second,
            source = winner.first.source,
            observedMonotonicMs = winner.first.observedMonotonicMs,
            ttlMs = winner.first.ttlMs
        )
    }

    private fun clearCachedFollowingSequence() {
        cachedSequenceSessionId = null
        cachedSequenceRevision = null
        cachedAnchorSignature = null
        cachedFollowingTurns = emptyList()
        cachedFollowingObservedMs = 0L
    }

    private fun isTrustedNativeSource(source: GuidanceSourceKind): Boolean = when (source) {
        GuidanceSourceKind.GOOGLE_MAPS_NOTIFICATION,
        GuidanceSourceKind.GOOGLE_MAPS_ACCESSIBILITY,
        GuidanceSourceKind.ANDROID_AUTO_CHANNEL_10,
        GuidanceSourceKind.SIMULATION_DEV_ONLY -> true
        GuidanceSourceKind.LOCAL_OCR_EXPERIMENTAL,
        GuidanceSourceKind.OFFICIAL_GOOGLE_NAV_SDK_UNAVAILABLE -> false
    }

    private fun maneuverSignature(m: UpcomingManeuver): String {
        val normRoad = m.roadName?.trim()?.lowercase()?.replace(Regex("\\s+"), "") ?: ""
        return "${m.maneuver.name}|$normRoad"
    }

    private fun isCompatibleAnchor(sigA: String, sigB: String): Boolean {
        if (sigA == sigB) return true
        val (manA, roadA) = sigA.split("|", limit = 2).let { it[0] to it.getOrElse(1) { "" } }
        val (manB, roadB) = sigB.split("|", limit = 2).let { it[0] to it.getOrElse(1) { "" } }
        // Must not contradict maneuver direction
        val enumA = runCatching { ManeuverType.valueOf(manA) }.getOrDefault(ManeuverType.UNKNOWN)
        val enumB = runCatching { ManeuverType.valueOf(manB) }.getOrDefault(ManeuverType.UNKNOWN)
        if (isDirectionalConflict(enumA, enumB)) return false
        if (roadA.isNotEmpty() && roadB.isNotEmpty()) {
            return roadA == roadB || roadA.contains(roadB) || roadB.contains(roadA)
        }
        return enumA != ManeuverType.UNKNOWN && enumA == enumB
    }

    private fun isDirectionalConflict(a: ManeuverType, b: ManeuverType): Boolean {
        if (a == ManeuverType.UNKNOWN || b == ManeuverType.UNKNOWN || a == b) return false
        val leftSet = setOf(ManeuverType.LEFT, ManeuverType.SLIGHT_LEFT, ManeuverType.SHARP_LEFT, ManeuverType.RAMP_LEFT, ManeuverType.U_TURN_LEFT)
        val rightSet = setOf(ManeuverType.RIGHT, ManeuverType.SLIGHT_RIGHT, ManeuverType.SHARP_RIGHT, ManeuverType.RAMP_RIGHT, ManeuverType.U_TURN_RIGHT)
        if (a in leftSet && b in rightSet) return true
        if (a in rightSet && b in leftSet) return true
        if ((a == ManeuverType.STRAIGHT && (b == ManeuverType.LEFT || b == ManeuverType.RIGHT || b == ManeuverType.U_TURN_LEFT || b == ManeuverType.U_TURN_RIGHT)) ||
            (b == ManeuverType.STRAIGHT && (a == ManeuverType.LEFT || a == ManeuverType.RIGHT || a == ManeuverType.U_TURN_LEFT || a == ManeuverType.U_TURN_RIGHT))
        ) {
            return true
        }
        return false
    }
}
