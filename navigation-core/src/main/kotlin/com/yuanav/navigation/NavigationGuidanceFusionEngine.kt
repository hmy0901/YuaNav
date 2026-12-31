/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.navigation

import kotlin.math.abs

/**
 * Deterministic multi-source guidance fusion & freshness engine (v0.1.0-alpha.7).
 *
 * Strict Safety & Anti-Fabrication Guarantees:
 * 1. Every observation is isolated by active `sessionId`, `sessionAccepting`, local monotonic `routeEpoch`,
 *    and retired `routeRevision` tracking so stale cross-session or delayed old-revision events can NEVER leak.
 * 2. Uses monotonic clock (`elapsedRealtime` / injected test clock) for per-source TTL, out-of-order rejection,
 *    and reroute boundary enforcement.
 * 3. Unified route invalidation (`invalidateRouteSequence`) increments local `routeEpoch` and clears cached
 *    2nd/3rd turns and per-source maneuvers.
 * 4. When `routeRevision == null` (native Maps notification), cross-source borrowing and
 *    detached cached 2nd/3rd turns are DISABLED; only a single consistent observation's own sequence is used.
 * 5. Simultaneous directional conflict detection covers ALL fresh trusted sources (not only the top two),
 *    and `enrichFirstManeuver()` verifies same-step identity before filling missing fields.
 * 6. Distinguishes partial source expiry (`staleCleared = true, allTrustedExpired = false`) from complete
 *    session expiry (`allTrustedExpired = true`) so a valid 1st maneuver is never dropped by partial expiry.
 */
class NavigationGuidanceFusionEngine(
    private val nowMonotonicMs: () -> Long = { System.nanoTime() / 1_000_000L }
) {
    companion object {
        const val SIMULTANEOUS_CONFLICT_WINDOW_MS = 3_000L
        const val SOURCE_FUSION_OVERLAP_WINDOW_MS = 10_000L
        const val RETIRED_REVISION_TTL_MS = 120_000L
        const val MAX_RETIRED_REVISIONS = 32
        private const val SAME_STEP_DISTANCE_TOLERANCE_METERS = 80
    }

    private data class StoredObservation(
        val observation: GuidanceObservation,
        val acceptedRouteEpoch: Long
    )

    private var activeSessionId: String = "session-0"
    private var sessionAccepting: Boolean = true
    private var closedSessionCounter: Long = 0L

    private var routeEpoch: Long = 0L
    private var activeRouteRevision: String? = null
    private val retiredRevisions = LinkedHashMap<String, Long>(MAX_RETIRED_REVISIONS, 0.75f, true)

    private var reroutingActive: Boolean = false
    private var rerouteBoundaryMonotonicMs: Long = Long.MIN_VALUE
    private var rerouteBoundaryLiveSequence: Long? = null
    private var rerouteBoundaryNotificationVersion: String? = null
    private var lastRouteTransitionLiveSequence: Long? = null

    private val latestBySource = LinkedHashMap<GuidanceSourceKind, StoredObservation>()
    private val lastObservedMonotonicBySource = HashMap<GuidanceSourceKind, Long>()
    private var hadFreshTrustedInSession: Boolean = false

    // Verified route step sequence cache (ONLY populated when an explicit non-null routeRevision exists)
    private var cachedSequenceSessionId: String? = null
    private var cachedSequenceRevision: String? = null
    private var cachedSequenceRouteEpoch: Long = -1L
    private var cachedAnchorSignature: String? = null
    private var cachedAnchorStepId: String? = null
    private var cachedFollowingTurns: List<UpcomingManeuver> = emptyList()
    private var cachedFollowingObservedMs: Long = 0L
    private var cachedFollowingTtlMs: Long = GuidanceCapabilityMatrix.NOTIFICATION_TTL_MS

    @Synchronized
    fun activeSessionId(): String = activeSessionId

    @Synchronized
    fun isSessionAccepting(): Boolean = sessionAccepting

    @Synchronized
    fun currentRouteEpoch(): Long = routeEpoch

    @Synchronized
    fun wasAccepted(observation: GuidanceObservation): Boolean {
        val stored = latestBySource[observation.source]?.observation ?: return false
        return sessionAccepting &&
            observation.sessionId == activeSessionId &&
            stored.observedMonotonicMs == observation.observedMonotonicMs &&
            stored.notificationVersion == observation.notificationVersion
    }

    /**
     * Starts a new navigation session, atomically clearing all prior observations, cached turns,
     * retired revisions, reroute markers, and secondary fields so stale route data can NEVER leak.
     */
    @Synchronized
    fun startNewSession(sessionId: String) {
        activeSessionId = sessionId
        sessionAccepting = true
        routeEpoch = 0L
        activeRouteRevision = null
        retiredRevisions.clear()
        reroutingActive = false
        rerouteBoundaryMonotonicMs = Long.MIN_VALUE
        rerouteBoundaryLiveSequence = null
        rerouteBoundaryNotificationVersion = null
        lastRouteTransitionLiveSequence = null
        latestBySource.clear()
        lastObservedMonotonicBySource.clear()
        hadFreshTrustedInSession = false
        clearCachedFollowingSequence()
    }

    /**
     * Closes the current ingestion session (used on idle reset) so late callbacks bound to any old
     * `sessionId` can no longer write into the engine.
     */
    @Synchronized
    fun closeSession(closedId: String = "closed-${++closedSessionCounter}") {
        activeSessionId = closedId
        sessionAccepting = false
        routeEpoch++
        activeRouteRevision = null
        retiredRevisions.clear()
        reroutingActive = false
        rerouteBoundaryMonotonicMs = Long.MIN_VALUE
        rerouteBoundaryLiveSequence = null
        rerouteBoundaryNotificationVersion = null
        lastRouteTransitionLiveSequence = null
        latestBySource.clear()
        lastObservedMonotonicBySource.clear()
        hadFreshTrustedInSession = false
        clearCachedFollowingSequence()
    }

    /**
     * Clears all live guidance within the current session and advances `routeEpoch` so pre-clear
     * maneuvers cannot be resurrected.
     */
    @Synchronized
    fun clearAll() {
        routeEpoch++
        activeRouteRevision = null
        retiredRevisions.clear()
        reroutingActive = false
        rerouteBoundaryMonotonicMs = Long.MIN_VALUE
        rerouteBoundaryLiveSequence = null
        rerouteBoundaryNotificationVersion = null
        lastRouteTransitionLiveSequence = null
        latestBySource.clear()
        lastObservedMonotonicBySource.clear()
        hadFreshTrustedInSession = false
        clearCachedFollowingSequence()
    }

    /**
     * Explicitly notifies the engine that a data source disconnected or had its permission revoked.
     * Clears ONLY that source's cached observations (never treats disconnect as arrival!).
     */
    @Synchronized
    fun onSourceDisconnectedOrRevoked(source: GuidanceSourceKind) {
        latestBySource.remove(source)
        lastObservedMonotonicBySource.remove(source)
        if (cachedFollowingTurns.any { it.source == source }) {
            clearCachedFollowingSequence()
        }
    }

    /**
     * Unified route sequence invalidation: advances local `routeEpoch`, purges cached 2nd/3rd turns
     * and strips maneuvers/arrival flags from all stored sources.
     */
    @Synchronized
    fun invalidateRouteSequence(
        markRerouting: Boolean,
        boundaryMonotonicMs: Long = nowMonotonicMs(),
        boundaryLiveSequence: Long? = null,
        boundaryNotificationVersion: String? = null
    ) {
        if (markRerouting) {
            activeRouteRevision?.let { retiredRevisions[it] = boundaryMonotonicMs }
            trimRetiredRevisions()
            reroutingActive = true
            rerouteBoundaryMonotonicMs = maxOf(rerouteBoundaryMonotonicMs, boundaryMonotonicMs)
            rerouteBoundaryLiveSequence = boundaryLiveSequence
            rerouteBoundaryNotificationVersion = boundaryNotificationVersion
            lastRouteTransitionLiveSequence = boundaryLiveSequence
        }
        routeEpoch++
        activeRouteRevision = null
        clearCachedFollowingSequence()
        for ((src, stored) in latestBySource.entries.toList()) {
            latestBySource[src] = StoredObservation(
                observation = stored.observation.copy(
                    maneuvers = emptyList(),
                    isExplicitArrival = false,
                    isRerouting = markRerouting || stored.observation.isRerouting
                ),
                acceptedRouteEpoch = routeEpoch
            )
        }
    }

    /**
     * Explicitly notifies rerouting / off-route: immediately purges all sources' old maneuvers,
     * advances `routeEpoch`, and enters rerouting state until verifiable new route guidance arrives.
     */
    @Synchronized
    fun onReroutingDetected(sessionId: String) {
        if (!sessionAccepting || sessionId != activeSessionId) return
        val now = nowMonotonicMs()
        if (reroutingActive) {
            rerouteBoundaryMonotonicMs = maxOf(rerouteBoundaryMonotonicMs, now)
        } else {
            invalidateRouteSequence(markRerouting = true, boundaryMonotonicMs = now)
        }
    }

    @Synchronized
    fun ingest(observation: GuidanceObservation): FusedGuidanceState {
        val evalNow = nowMonotonicMs()

        // Ignore observations when engine is closed or belonging to a different session
        if (!sessionAccepting || observation.sessionId != activeSessionId) {
            return evaluate(evalNow)
        }

        if (observation.isReplayedOnReconnect) return evaluate(evalNow)
        val age = evalNow - observation.observedMonotonicMs
        if (age < 0L || age > observation.ttlMs || observation.ttlMs < 0L) {
            return evaluate(evalNow)
        }
        purgeRetiredRevisions(evalNow)

        // Reject observations explicitly bound to an older routeEpoch
        if (observation.routeEpoch != null && observation.routeEpoch < routeEpoch) {
            return evaluate(evalNow)
        }

        // Reject out-of-order observations from the same source
        val lastFromSource = lastObservedMonotonicBySource[observation.source]
        if (lastFromSource != null && observation.observedMonotonicMs < lastFromSource) {
            return evaluate(evalNow)
        }

        // Reject delayed observations carrying a retired routeRevision (e.g. A -> B -> delayed A)
        if (observation.routeRevision != null && retiredRevisions[observation.routeRevision] != null) {
            return evaluate(evalNow)
        }
        val revisionTransition = activeRouteRevision?.let { it != observation.routeRevision } == true
        if (revisionTransition &&
            (observation.routeEpoch != routeEpoch ||
                (lastRouteTransitionLiveSequence != null &&
                    (observation.liveSequence == null || observation.liveSequence <= lastRouteTransitionLiveSequence!!)))
        ) {
            return evaluate(evalNow)
        }

        // Experimental OCR must NEVER produce standalone unverified turns or low-confidence noise
        if (observation.source == GuidanceSourceKind.LOCAL_OCR_EXPERIMENTAL) {
            if (observation.trustState == GuidanceTrustState.DEGRADED_LOW_CONFIDENCE ||
                observation.trustState == GuidanceTrustState.CONFLICTED ||
                observation.trustState == GuidanceTrustState.STALE
            ) {
                latestBySource.remove(GuidanceSourceKind.LOCAL_OCR_EXPERIMENTAL)
                return evaluate(evalNow)
            }
        }

        if (observation.isStopOrCleared) {
            lastObservedMonotonicBySource[observation.source] = observation.observedMonotonicMs
            latestBySource.remove(observation.source)
            if (cachedFollowingTurns.any { it.source == observation.source }) {
                clearCachedFollowingSequence()
            }
            return evaluate(evalNow)
        }

        if (observation.isRerouting) {
            lastObservedMonotonicBySource[observation.source] = observation.observedMonotonicMs
            if (isTrustedNativeSource(observation.source)) {
                hadFreshTrustedInSession = true
            }
            if (reroutingActive) {
                // Ignore duplicate reroute with the exact same notificationVersion (P1-3)
                val sameVersion = observation.notificationVersion != null &&
                    observation.notificationVersion == rerouteBoundaryNotificationVersion
                val regressedSeq = rerouteBoundaryLiveSequence != null &&
                    observation.liveSequence != null &&
                    observation.liveSequence <= rerouteBoundaryLiveSequence!!
                if (sameVersion || regressedSeq) {
                    return evaluate(evalNow)
                }
                rerouteBoundaryMonotonicMs = maxOf(rerouteBoundaryMonotonicMs, observation.observedMonotonicMs)
                if (observation.liveSequence != null) {
                    rerouteBoundaryLiveSequence = maxOf(
                        rerouteBoundaryLiveSequence ?: observation.liveSequence,
                        observation.liveSequence
                    )
                }
                if (observation.notificationVersion != null) {
                    rerouteBoundaryNotificationVersion = observation.notificationVersion
                }
            } else {
                invalidateRouteSequence(
                    markRerouting = true,
                    boundaryMonotonicMs = observation.observedMonotonicMs,
                    boundaryLiveSequence = observation.liveSequence,
                    boundaryNotificationVersion = observation.notificationVersion
                )
            }
            latestBySource[observation.source] = StoredObservation(
                observation = observation.copy(
                    maneuvers = emptyList(),
                    isRerouting = true,
                    isExplicitArrival = false
                ),
                acceptedRouteEpoch = routeEpoch
            )
            return evaluate(evalNow)
        }

        // Sanitize maneuvers first so reroute/divergence checks see clean data
        val sanitizedManeuvers = observation.maneuvers
            .sortedBy { it.sequenceIndex }
            .take(3)
            .mapIndexed { idx, m ->
                if (idx == 0) m.copy(sequenceIndex = 0)
                else m.copy(
                    sequenceIndex = idx,
                    distanceBasis = if (m.distanceMeters == null) ManeuverDistanceBasis.UNKNOWN else m.distanceBasis
                )
            }

        // Guard against stale events arriving during active rerouting
        if (reroutingActive) {
            val sameSourceHasSeq = observation.liveSequence != null && rerouteBoundaryLiveSequence != null
            val afterBoundary = when {
                sameSourceHasSeq -> {
                    observation.observedMonotonicMs >= rerouteBoundaryMonotonicMs &&
                        observation.liveSequence!! > rerouteBoundaryLiveSequence!!
                }
                else -> observation.observedMonotonicMs > rerouteBoundaryMonotonicMs
            }
            val newNotificationVersion = if (observation.source == GuidanceSourceKind.GOOGLE_MAPS_NOTIFICATION) {
                observation.notificationVersion != null &&
                    observation.notificationVersion != rerouteBoundaryNotificationVersion
            } else {
                // Non-notification sources must also be strictly newer than the reroute boundary
                observation.observedMonotonicMs > rerouteBoundaryMonotonicMs
            }
            if (!afterBoundary || !newNotificationVersion) return evaluate(evalNow)
            // A fresh ETA-only update does not establish a new route or clear the reroute state.
            if (sanitizedManeuvers.firstOrNull()?.let(::isDisplayableFirstStep) == true) {
                reroutingActive = false
                rerouteBoundaryLiveSequence = null
                rerouteBoundaryNotificationVersion = null
                lastRouteTransitionLiveSequence = observation.liveSequence
            }
        }

        // Route revision transition (e.g. A -> B): retire A and invalidate all prior sources' maneuvers
        if (observation.routeRevision != null) {
            val prevRev = activeRouteRevision
            if (prevRev != null && observation.routeRevision != prevRev) {
                retiredRevisions[prevRev] = observation.observedMonotonicMs
                trimRetiredRevisions()
                invalidateRouteSequence(
                    markRerouting = false,
                    boundaryMonotonicMs = observation.observedMonotonicMs
                )
                lastRouteTransitionLiveSequence = observation.liveSequence
            }
            activeRouteRevision = observation.routeRevision
        }

        // Check consistency of primary maneuver against cached following sequence (only relevant when revision != null)
        val newPrimary = sanitizedManeuvers.firstOrNull()
        if (newPrimary != null && cachedFollowingTurns.isNotEmpty()) {
            val revisionMismatch = observation.routeRevision == null ||
                cachedSequenceRevision == null ||
                observation.routeRevision != cachedSequenceRevision ||
                cachedSequenceRouteEpoch != routeEpoch
            val sameAnchor = isSameStepAnchor(
                cachedAnchorSignature,
                cachedAnchorStepId,
                maneuverSignature(newPrimary),
                newPrimary.stepId
            )
            if (revisionMismatch || !sameAnchor) {
                clearCachedFollowingSequence()
            }
        }

        // Sanitize currentRoad: NEVER let nextTurn road masquerade as currentRoad when identical on notification
        val primaryRoad = sanitizedManeuvers.firstOrNull()?.roadName?.trim()
        val sanitizedCurrentRoad = observation.currentRoad?.trim()?.takeIf { cur ->
            cur.isNotEmpty() && !(observation.source == GuidanceSourceKind.GOOGLE_MAPS_NOTIFICATION &&
                cur.equals(primaryRoad, ignoreCase = true))
        }

        val cleanObs = observation.copy(
            maneuvers = sanitizedManeuvers,
            currentRoad = sanitizedCurrentRoad,
            // Replayed notifications on reconnect must NEVER trigger confirmed arrival
            isExplicitArrival = observation.isExplicitArrival && !observation.isReplayedOnReconnect
        )

        lastObservedMonotonicBySource[observation.source] = observation.observedMonotonicMs
        latestBySource[observation.source] = StoredObservation(
            observation = cleanObs,
            acceptedRouteEpoch = routeEpoch
        )
        if (isTrustedNativeSource(observation.source)) {
            hadFreshTrustedInSession = true
        }

        // Populate following-turn cache ONLY when an explicit non-null routeRevision is present
        if (isTrustedNativeSource(observation.source) &&
            observation.routeRevision != null &&
            sanitizedManeuvers.size >= 2
        ) {
            cachedSequenceSessionId = activeSessionId
            cachedSequenceRevision = observation.routeRevision
            cachedSequenceRouteEpoch = routeEpoch
            cachedAnchorSignature = maneuverSignature(sanitizedManeuvers[0])
            cachedAnchorStepId = sanitizedManeuvers[0].stepId
            cachedFollowingTurns = sanitizedManeuvers.drop(1)
            cachedFollowingObservedMs = observation.observedMonotonicMs
            cachedFollowingTtlMs = observation.ttlMs
        }

        return evaluate(evalNow)
    }

    @Synchronized
    fun evaluate(nowMs: Long = nowMonotonicMs()): FusedGuidanceState {
        purgeRetiredRevisions(nowMs)
        var expiredAny = false
        val freshTrusted = mutableListOf<StoredObservation>()

        val iterator = latestBySource.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            val obs = entry.value.observation
            val age = nowMs - obs.observedMonotonicMs
            if (age < 0L || age > obs.ttlMs) {
                iterator.remove()
                expiredAny = true
            } else if (isTrustedNativeSource(obs.source)) {
                freshTrusted.add(entry.value)
            }
        }

        // Expire cached following sequence if stale or out-of-epoch
        if (cachedFollowingTurns.isNotEmpty()) {
            val cacheAge = nowMs - cachedFollowingObservedMs
            if (cachedSequenceSessionId != activeSessionId ||
                cachedSequenceRouteEpoch != routeEpoch ||
                cachedSequenceRevision == null ||
                cacheAge < 0L ||
                cacheAge > cachedFollowingTtlMs
            ) {
                clearCachedFollowingSequence()
                expiredAny = true
            }
        }

        // If reroutingActive was set via onReroutingDetected() without a source observation yet, surface rerouting cleanly
        if (reroutingActive && freshTrusted.isEmpty()) {
            return FusedGuidanceState(
                sessionId = activeSessionId,
                routeRevision = null,
                primarySource = null,
                contributingSources = emptySet(),
                trustState = GuidanceTrustState.PARTIAL_LIVE,
                isRerouting = true,
                isExplicitArrival = false,
                maneuvers = emptyList(),
                currentRoad = null,
                destinationName = null,
                etaText = null,
                etaEpochMs = null,
                remainingDistanceMeters = null,
                remainingDurationSeconds = null,
                conflictNote = null,
                staleCleared = expiredAny,
                routeEpoch = routeEpoch,
                allTrustedExpired = false
            )
        }

        // Notice: Experimental OCR alone is NEVER surfaced as live maneuvers!
        if (freshTrusted.isEmpty()) {
            val allExpired = expiredAny || hadFreshTrustedInSession
            return FusedGuidanceState(
                sessionId = activeSessionId,
                routeRevision = activeRouteRevision,
                primarySource = null,
                contributingSources = emptySet(),
                trustState = if (allExpired) GuidanceTrustState.STALE else GuidanceTrustState.UNAVAILABLE,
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
                staleCleared = allExpired,
                routeEpoch = routeEpoch,
                allTrustedExpired = allExpired
            )
        }

        val freshObsList = freshTrusted.map { it.observation }

        // If rerouting is active or newest fresh trusted source reports rerouting -> suppress maneuvers cleanly
        val reroutingObs = freshObsList.filter { it.isRerouting }.maxByOrNull { it.observedMonotonicMs }
        val nonReroutingNewest = freshObsList.filter { !it.isRerouting }.maxByOrNull { it.observedMonotonicMs }
        if (reroutingActive ||
            (reroutingObs != null && (nonReroutingNewest == null || reroutingObs.observedMonotonicMs >= nonReroutingNewest.observedMonotonicMs))
        ) {
            clearCachedFollowingSequence()
            return FusedGuidanceState(
                sessionId = activeSessionId,
                routeRevision = null,
                primarySource = reroutingObs?.source ?: freshObsList.maxBy { it.observedMonotonicMs }.source,
                contributingSources = freshObsList.map { it.source }.toSet(),
                trustState = GuidanceTrustState.PARTIAL_LIVE,
                isRerouting = true,
                isExplicitArrival = false,
                maneuvers = emptyList(),
                currentRoad = selectFreshestField(freshObsList) { it.currentRoad },
                destinationName = selectFreshestField(freshObsList) { it.destinationName },
                etaText = selectFreshestField(freshObsList) { it.etaText },
                etaEpochMs = selectFreshestField(freshObsList) { it.etaEpochMs },
                remainingDistanceMeters = selectFreshestField(freshObsList) { it.remainingDistanceMeters },
                remainingDurationSeconds = selectFreshestField(freshObsList) { it.remainingDurationSeconds },
                conflictNote = null,
                staleCleared = expiredAny,
                routeEpoch = routeEpoch,
                allTrustedExpired = false,
                firstTurnUnavailable = selectFreshestField(freshObsList) { it.etaText } != null ||
                    selectFreshestField(freshObsList) { it.etaEpochMs } != null ||
                    selectFreshestField(freshObsList) { it.remainingDurationSeconds } != null ||
                    selectFreshestField(freshObsList) { it.remainingDistanceMeters } != null
            )
        }

        // Select freshest trusted source providing a 1st maneuver
        val withFirstManeuver = freshTrusted
            .filter { it.observation.maneuvers.isNotEmpty() }
            .sortedByDescending { it.observation.observedMonotonicMs }

        val primaryStored = withFirstManeuver.firstOrNull()
            ?: freshTrusted.maxBy { it.observation.observedMonotonicMs }
        val primaryObs = primaryStored.observation

        // Check simultaneous directional conflict across ALL pairs of fresh trusted sources
        var conflictNote: String? = null
        var resolvedManeuvers: List<UpcomingManeuver> = emptyList()
        var trust = primaryObs.trustState

        val conflictPair = findSimultaneousDirectionalConflict(withFirstManeuver)
        if (conflictPair != null) {
            val (aStored, bStored) = conflictPair
            val top = aStored.observation
            val second = bStored.observation
            val m1 = top.maneuvers.first()
            val m2 = second.maneuvers.first()
            conflictNote = "Conflicting maneuver direction between ${top.source.name} (${m1.maneuver}) and ${second.source.name} (${m2.maneuver})"
            trust = GuidanceTrustState.CONFLICTED
            clearCachedFollowingSequence()

            // Keep only unambiguous non-conflicting fields agreed upon by ALL conflicting sources
            val agreedRoad = if (!m1.roadName.isNullOrBlank() && m1.roadName.equals(m2.roadName, ignoreCase = true)) {
                m1.roadName
            } else null
            val agreedDist = if (m1.distanceMeters != null && m2.distanceMeters != null &&
                abs(m1.distanceMeters - m2.distanceMeters) <= 60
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

        if (conflictNote == null && primaryObs.maneuvers.isNotEmpty()) {
            val primaryFirst = enrichFirstManeuver(primaryStored, freshTrusted)
            val following = resolveConsistentFollowingTurns(primaryFirst, primaryStored, freshTrusted, nowMs)
            resolvedManeuvers = listOf(primaryFirst) + following
        }

        // Strict arrival determination: NEVER allow arrival during conflict, rerouting, reconnect replay,
        // or when a same-or-newer trusted source reports ongoing non-arrival navigation (deterministic tie-break, P2-7).
        val maxTrustedMono = freshObsList.maxOf { it.observedMonotonicMs }
        val newestTier = freshObsList.filter { it.observedMonotonicMs == maxTrustedMono }
        val hasOngoingAtNewestTier = newestTier.any { !it.isExplicitArrival }
        val explicitArrival = conflictNote == null &&
            !reroutingActive &&
            !hasOngoingAtNewestTier &&
            newestTier.any { it.isExplicitArrival && !it.isReplayedOnReconnect }

        return FusedGuidanceState(
            sessionId = activeSessionId,
            routeRevision = activeRouteRevision,
            primarySource = primaryObs.source,
            contributingSources = freshObsList.map { it.source }.toSet(),
            trustState = trust,
            isRerouting = false,
            isExplicitArrival = explicitArrival,
            maneuvers = resolvedManeuvers,
            currentRoad = selectFreshestField(freshObsList) { it.currentRoad },
            destinationName = selectFreshestField(freshObsList) { it.destinationName },
            etaText = selectFreshestField(freshObsList) { it.etaText },
            etaEpochMs = selectFreshestField(freshObsList) { it.etaEpochMs },
            remainingDistanceMeters = selectFreshestField(freshObsList) { it.remainingDistanceMeters },
            remainingDurationSeconds = selectFreshestField(freshObsList) { it.remainingDurationSeconds },
            conflictNote = conflictNote,
            staleCleared = expiredAny,
            routeEpoch = routeEpoch,
            allTrustedExpired = false,
            firstTurnUnavailable = resolvedManeuvers.firstOrNull()?.let(::isDisplayableFirstStep) != true &&
                (selectFreshestField(freshObsList) { it.etaText } != null ||
                    selectFreshestField(freshObsList) { it.etaEpochMs } != null ||
                    selectFreshestField(freshObsList) { it.remainingDurationSeconds } != null ||
                    selectFreshestField(freshObsList) { it.remainingDistanceMeters } != null),
            firstStepIsTextOnly = resolvedManeuvers.firstOrNull()?.let {
                it.maneuver == ManeuverType.UNKNOWN && !it.instructionText.isNullOrBlank()
            } == true
        )
    }

    /**
     * Converts fused guidance into the legacy [NavigationSnapshot] model with honest telemetry:
     * NEVER fabricates `GpsStatus.Locked` or `NetworkStatus.ONLINE` when unmeasured.
     */
    fun toNavigationSnapshot(fused: FusedGuidanceState, nowEpochMs: Long = System.currentTimeMillis()): NavigationSnapshot? {
        if (fused.primarySource == null ||
            (fused.maneuvers.isEmpty() && fused.etaText == null && fused.etaEpochMs == null &&
                fused.remainingDurationSeconds == null && !fused.isRerouting && !fused.isExplicitArrival)
        ) {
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
            gpsStatus = if (mode == DataMode.SIMULATION) GpsStatus.Simulated else GpsStatus.Unknown,
            networkStatus = NetworkStatus.UNKNOWN,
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

    private fun findSimultaneousDirectionalConflict(
        withFirstManeuver: List<StoredObservation>
    ): Pair<StoredObservation, StoredObservation>? {
        for (i in 0 until withFirstManeuver.size) {
            val a = withFirstManeuver[i]
            val m1 = a.observation.maneuvers.first()
            for (j in i + 1 until withFirstManeuver.size) {
                val b = withFirstManeuver[j]
                val m2 = b.observation.maneuvers.first()
                val deltaMs = abs(a.observation.observedMonotonicMs - b.observation.observedMonotonicMs)
                if (deltaMs <= SIMULTANEOUS_CONFLICT_WINDOW_MS && isDirectionalConflict(m1.maneuver, m2.maneuver)) {
                    return a to b
                }
            }
        }
        return null
    }

    private fun enrichFirstManeuver(
        primaryStored: StoredObservation,
        freshTrusted: List<StoredObservation>
    ): UpcomingManeuver {
        val primaryObs = primaryStored.observation
        var first = primaryObs.maneuvers.first()

        // Fill missing fields ONLY from another fresh trusted source proven to describe the SAME step
        for (otherStored in freshTrusted) {
            val other = otherStored.observation
            if (other.source == primaryObs.source) continue
            if (otherStored.acceptedRouteEpoch != primaryStored.acceptedRouteEpoch) continue
            if (primaryObs.routeRevision != null && other.routeRevision != null &&
                primaryObs.routeRevision != other.routeRevision
            ) {
                continue
            }
            if (abs(primaryObs.observedMonotonicMs - other.observedMonotonicMs) > SOURCE_FUSION_OVERLAP_WINDOW_MS) {
                continue
            }
            val otherFirst = other.maneuvers.firstOrNull() ?: continue
            if (!isProvenSameStepForEnrichment(first, otherFirst)) continue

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

    private fun isProvenSameStepForEnrichment(a: UpcomingManeuver, b: UpcomingManeuver): Boolean {
        if (isDirectionalConflict(a.maneuver, b.maneuver)) return false
        if (!a.stepId.isNullOrBlank() && !b.stepId.isNullOrBlank()) {
            return a.stepId == b.stepId
        }
        val roadA = normalizeRoad(a.roadName)
        val roadB = normalizeRoad(b.roadName)
        val roadsPresent = roadA.isNotEmpty() && roadB.isNotEmpty()
        val roadsMatch = roadsPresent && (roadA == roadB || roadA.contains(roadB) || roadB.contains(roadA))
        if (roadsPresent && !roadsMatch) return false

        val distPresent = a.distanceMeters != null && b.distanceMeters != null
        val distClose = distPresent && abs(a.distanceMeters!! - b.distanceMeters!!) <= SAME_STEP_DISTANCE_TOLERANCE_METERS
        if (distPresent && !distClose) return false

        val sameKnownManeuver = a.maneuver != ManeuverType.UNKNOWN && a.maneuver == b.maneuver
        return roadsMatch || (sameKnownManeuver && (distClose || !distPresent))
    }

    private fun resolveConsistentFollowingTurns(
        primaryFirst: UpcomingManeuver,
        primaryStored: StoredObservation,
        freshTrusted: List<StoredObservation>,
        nowMs: Long
    ): List<UpcomingManeuver> {
        val primaryObs = primaryStored.observation

        // 1. Direct from primary observation if it natively carries >= 2 verified steps in the same observation
        if (primaryObs.maneuvers.size >= 2) {
            return primaryObs.maneuvers.drop(1).take(2)
        }

        // 2. When routeRevision == null, cross-source borrowing and detached cached 2nd/3rd turns are DISABLED
        //    so stale pre-reroute or same-road turns can NEVER leak across sources.
        val rev = primaryObs.routeRevision ?: return emptyList()

        // 3. Corroborated from another fresh trusted source sharing the SAME non-null routeRevision & routeEpoch
        val primarySig = maneuverSignature(primaryFirst)
        val matchingSecondary = freshTrusted
            .asSequence()
            .filter { it.observation.source != primaryObs.source }
            .filter { it.acceptedRouteEpoch == primaryStored.acceptedRouteEpoch }
            .filter { it.observation.routeRevision == rev }
            .filter { it.observation.maneuvers.size >= 2 }
            .filter { abs(it.observation.observedMonotonicMs - primaryObs.observedMonotonicMs) <= SOURCE_FUSION_OVERLAP_WINDOW_MS }
            .filter {
                val otherFirst = it.observation.maneuvers.first()
                isSameStepAnchor(maneuverSignature(otherFirst), otherFirst.stepId, primarySig, primaryFirst.stepId)
            }
            .maxByOrNull { it.observation.observedMonotonicMs }
        if (matchingSecondary != null) {
            return matchingSecondary.observation.maneuvers.drop(1).take(2)
        }

        // 4. Cached verified sequence ONLY if same session, same non-null routeRevision, same routeEpoch, fresh, and matching anchor
        if (cachedFollowingTurns.isNotEmpty() &&
            cachedSequenceSessionId == activeSessionId &&
            cachedSequenceRevision == rev &&
            cachedSequenceRouteEpoch == routeEpoch &&
            (nowMs - cachedFollowingObservedMs) <= cachedFollowingTtlMs &&
            isSameStepAnchor(cachedAnchorSignature, cachedAnchorStepId, primarySig, primaryFirst.stepId)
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
        cachedSequenceRouteEpoch = -1L
        cachedAnchorSignature = null
        cachedAnchorStepId = null
        cachedFollowingTurns = emptyList()
        cachedFollowingObservedMs = 0L
    }

    private fun isTrustedNativeSource(source: GuidanceSourceKind): Boolean = when (source) {
        GuidanceSourceKind.GOOGLE_MAPS_NOTIFICATION,
        GuidanceSourceKind.ANDROID_AUTO_CHANNEL_10,
        GuidanceSourceKind.SIMULATION_DEV_ONLY -> true
        GuidanceSourceKind.LOCAL_OCR_EXPERIMENTAL,
        GuidanceSourceKind.OFFICIAL_GOOGLE_NAV_SDK_UNAVAILABLE -> false
    }

    private fun isDisplayableFirstStep(maneuver: UpcomingManeuver): Boolean =
        maneuver.maneuver != ManeuverType.UNKNOWN || !maneuver.instructionText.isNullOrBlank()

    private fun purgeRetiredRevisions(nowMs: Long) {
        val iterator = retiredRevisions.entries.iterator()
        while (iterator.hasNext()) {
            if (nowMs - iterator.next().value >= RETIRED_REVISION_TTL_MS) iterator.remove()
        }
    }

    private fun trimRetiredRevisions() {
        while (retiredRevisions.size > MAX_RETIRED_REVISIONS) {
            val eldest = retiredRevisions.keys.firstOrNull() ?: break
            retiredRevisions.remove(eldest)
        }
    }

    private fun normalizeRoad(road: String?): String =
        road?.trim()?.lowercase()?.replace(Regex("\\s+"), "") ?: ""

    private fun maneuverSignature(m: UpcomingManeuver): String =
        "${m.maneuver.name}|${normalizeRoad(m.roadName)}"

    private fun isSameStepAnchor(
        sigA: String?,
        stepIdA: String?,
        sigB: String,
        stepIdB: String?
    ): Boolean {
        if (sigA == null) return false
        if (!stepIdA.isNullOrBlank() && !stepIdB.isNullOrBlank()) {
            return stepIdA == stepIdB
        }
        return isCompatibleAnchor(sigA, sigB)
    }

    private fun isCompatibleAnchor(sigA: String, sigB: String): Boolean {
        if (sigA == sigB) return true
        val (manA, roadA) = sigA.split("|", limit = 2).let { it[0] to it.getOrElse(1) { "" } }
        val (manB, roadB) = sigB.split("|", limit = 2).let { it[0] to it.getOrElse(1) { "" } }
        val enumA = runCatching { ManeuverType.valueOf(manA) }.getOrDefault(ManeuverType.UNKNOWN)
        val enumB = runCatching { ManeuverType.valueOf(manB) }.getOrDefault(ManeuverType.UNKNOWN)
        if (isDirectionalConflict(enumA, enumB)) return false
        if (roadA.isNotEmpty() && roadB.isNotEmpty()) {
            return roadA == roadB || roadA.contains(roadB) || roadB.contains(roadA)
        }
        return enumA != ManeuverType.UNKNOWN && enumA == enumB && roadA.isEmpty() && roadB.isEmpty()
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
