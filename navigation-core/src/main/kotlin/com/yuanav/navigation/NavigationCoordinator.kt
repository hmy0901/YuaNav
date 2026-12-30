/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.navigation

/**
 * Centralized, deterministic Navigation Lifecycle State Machine for YuaNav Headunit (v0.1.0-alpha.7).
 *
 * Maps-First Architecture & Safety Guarantees:
 * - Default navigation mode is [DefaultNavMode.GOOGLE_MAPS_NATIVE] with split-screen adjacent presentation.
 * - Idempotent `messageId` deduplication + monotonic `sessionGeneration` and `pendingReplacementShareId`
 *   isolation so interleaved destination shares can NEVER overwrite a newer selection.
 * - Wall-clock `nowMs` is used strictly for share expiration; monotonic `nowMonotonicMs` governs countdown
 *   deadlines and return windows so wall-clock rollbacks can NEVER corrupt arrival or return timing.
 * - NEVER maps notification removal, GPS proximity, zero distance/speed, reroute, disconnect, or generic AA
 *   stop alone to `ARRIVED`.
 * - Tracks one-time `returnEventId` + `returnDeadlineMonotonicMs` so Activity recreation preserves remaining
 *   countdown without duplicate returns and stale return notifications can NEVER cancel a newer session B.
 */
class NavigationCoordinator(
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val nowMonotonicMs: () -> Long = nowMs
) {
    enum class State {
        IDLE,
        RECEIVED,
        RESOLVING,
        LAUNCHING,
        NAVIGATING,
        REROUTING,
        INTERRUPTED,
        ARRIVED,
        RETURNING,
        CANCELLED,
        ENDED_WITHOUT_CONFIRMED_ARRIVAL,
        ERROR
    }

    enum class DefaultNavMode {
        GOOGLE_MAPS_NATIVE,
        AA_SELF_MODE,
        ASK_EACH_TIME;

        companion object {
            fun fromName(name: String?): DefaultNavMode =
                entries.firstOrNull { it.name == name } ?: GOOGLE_MAPS_NATIVE
        }
    }

    enum class NativeMapsPresentation {
        SPLIT_SCREEN_ADJACENT,
        FULLSCREEN_WITH_OVERLAY;

        companion object {
            fun fromName(name: String?): NativeMapsPresentation =
                entries.firstOrNull { it.name == name } ?: SPLIT_SCREEN_ADJACENT
        }
    }

    enum class AaLaunchPresentation {
        SPLIT_SCREEN_ADJACENT,
        FULLSCREEN_WITH_OVERLAY;

        companion object {
            fun fromName(name: String?): AaLaunchPresentation =
                entries.firstOrNull { it.name == name } ?: SPLIT_SCREEN_ADJACENT
        }
    }

    enum class ActiveProvider {
        NONE,
        GOOGLE_MAPS_NATIVE,
        AA_SELF_MODE_EXTERNAL_OHU
    }

    enum class ReturnReason {
        ARRIVED,
        MANUAL_CANCEL
    }

    data class Policy(
        val defaultMode: DefaultNavMode = DefaultNavMode.GOOGLE_MAPS_NATIVE,
        val autoStartOnBleReceive: Boolean = true,
        val confirmReplaceWhileNavigating: Boolean = true,
        val nativeMapsPresentation: NativeMapsPresentation = NativeMapsPresentation.SPLIT_SCREEN_ADJACENT,
        val fallbackToNativeMapsOnAaFailure: Boolean = false,
        val aaPresentation: AaLaunchPresentation = AaLaunchPresentation.SPLIT_SCREEN_ADJACENT,
        val autoReturnHomeOnArrival: Boolean = true,
        val arrivalReturnDelaySeconds: Int = 3,
        val autoReturnHomeOnManualCancel: Boolean = true
    )

    data class IncomingShare(
        val messageId: String,
        val rawText: String,
        val rawUrl: String?,
        val peerIdentityId: String,
        val expiresAtEpochMs: Long? = null,
        val isCancelled: Boolean = false
    )

    data class DestinationContext(
        val label: String,
        val query: String?,
        val lat: Double?,
        val lng: Double?,
        val hasIntermediateWaypoints: Boolean = false,
        val originalShareUrl: String? = null
    )

    data class EnvironmentCapabilities(
        val aaSelfModeReady: Boolean,
        val nativeGoogleMapsReady: Boolean,
        val notificationAccessGranted: Boolean,
        val yuaNavInForeground: Boolean,
        val accessibilityAssistEnabled: Boolean = false,
        val multiWindowSupported: Boolean = true,
        val isInMultiWindowMode: Boolean = false
    )

    data class Snapshot(
        val state: State,
        val sessionGeneration: Long,
        val activeProvider: ActiveProvider,
        val activeDestination: DestinationContext?,
        val pendingReplacement: DestinationContext?,
        val lastMessageId: String?,
        val lastStatusDetail: String?,
        val returnCountdownActive: Boolean,
        val returnDeadlineMonotonicMs: Long? = null,
        val pendingReturnEventId: Long? = null,
        val pendingReplacementShareId: String? = null
    )

    sealed class Action {
        data class StartResolve(
            val generation: Long,
            val share: IncomingShare,
            val shareId: String = share.messageId
        ) : Action()
        data class PromptModeChooser(val generation: Long, val destination: DestinationContext) : Action()
        data class PromptReplaceConfirmation(
            val generation: Long,
            val current: DestinationContext?,
            val incoming: DestinationContext,
            val shareId: String? = null
        ) : Action()
        data class LaunchNativeMaps(
            val generation: Long,
            val destination: DestinationContext,
            val preferAdjacentSplit: Boolean = true
        ) : Action()
        data class LaunchAaSelfMode(
            val generation: Long,
            val destination: DestinationContext,
            val presentation: AaLaunchPresentation
        ) : Action()
        data class PostLaunchActionNotification(
            val generation: Long,
            val destination: DestinationContext,
            val reason: String
        ) : Action()
        data class ScheduleReturnHome(
            val generation: Long,
            val delayMs: Long,
            val reason: ReturnReason,
            val returnEventId: Long = 0L,
            val deadlineMonotonicMs: Long = 0L
        ) : Action()
        data object CancelScheduledReturnHome : Action()
        data class ReturnHomeDirectly(
            val generation: Long,
            val reason: ReturnReason,
            val returnEventId: Long = 0L
        ) : Action()
        data class PostReturnHomeNotification(
            val generation: Long,
            val reason: ReturnReason,
            val returnEventId: Long = 0L
        ) : Action()
        data class SurfaceError(val generation: Long, val reason: String, val aaNeedsSetup: Boolean = false) : Action()
        data object ClearSessionTelemetry : Action()
    }

    companion object {
        private const val MAX_DEDUP_IDS = 64
    }

    private var state: State = State.IDLE
    private var sessionGeneration: Long = 0L
    private var nextResolveGeneration: Long = 0L
    private var activeProvider: ActiveProvider = ActiveProvider.NONE
    private var activeDestination: DestinationContext? = null
    private var pendingReplacement: DestinationContext? = null
    private var pendingReplacementShareId: String? = null
    private var pendingReplacementResolveGeneration: Long = 0L
    private var activeResolveShareId: String? = null
    private var lastMessageId: String? = null
    private var lastStatusDetail: String? = null

    // One-time return countdown & posted-return-action verification state
    private var returnEventSeq: Long = 0L
    private var returnCountdownActive: Boolean = false
    private var pendingReturnReason: ReturnReason? = null
    private var pendingReturnEventId: Long? = null
    private var returnDeadlineMonotonicMs: Long? = null
    private var pendingPostedReturnGeneration: Long? = null
    private var pendingPostedReturnEventId: Long? = null

    // Arrival & health guards (reset on every new sessionGeneration)
    private var aaSessionHealthy: Boolean = false
    private var arrivalHandledForGeneration: Boolean = false

    private val seenMessageIds = ArrayDeque<String>()

    fun snapshot(): Snapshot = Snapshot(
        state = state,
        sessionGeneration = sessionGeneration,
        activeProvider = activeProvider,
        activeDestination = activeDestination,
        pendingReplacement = pendingReplacement,
        lastMessageId = lastMessageId,
        lastStatusDetail = lastStatusDetail,
        returnCountdownActive = returnCountdownActive,
        returnDeadlineMonotonicMs = returnDeadlineMonotonicMs,
        pendingReturnEventId = pendingReturnEventId,
        pendingReplacementShareId = pendingReplacementShareId
    )

    private fun isActiveNavigationState(): Boolean = when (state) {
        State.LAUNCHING, State.NAVIGATING, State.REROUTING, State.INTERRUPTED -> true
        else -> false
    }

    private fun resetArrivalTrackers() {
        aaSessionHealthy = false
        arrivalHandledForGeneration = false
    }

    private fun clearReturnState() {
        returnCountdownActive = false
        pendingReturnReason = null
        pendingReturnEventId = null
        returnDeadlineMonotonicMs = null
        pendingPostedReturnGeneration = null
        pendingPostedReturnEventId = null
    }

    private fun allocateNextGeneration(): Long {
        nextResolveGeneration = maxOf(nextResolveGeneration, sessionGeneration) + 1L
        return nextResolveGeneration
    }

    private fun recordMessageId(id: String): Boolean {
        if (id.isBlank()) return true
        if (seenMessageIds.contains(id)) return false
        seenMessageIds.addLast(id)
        while (seenMessageIds.size > MAX_DEDUP_IDS) {
            seenMessageIds.removeFirst()
        }
        return true
    }

    /**
     * Entry point when BLE / LAN delivers a verified destination link (distinct from transport ACK).
     */
    fun onIncomingBleShare(share: IncomingShare): List<Action> {
        val nowWall = nowMs()
        if (share.isCancelled) return emptyList()
        if (share.expiresAtEpochMs != null && nowWall > share.expiresAtEpochMs) return emptyList()
        if (!recordMessageId(share.messageId)) {
            return emptyList()
        }

        val actions = mutableListOf<Action>()
        if (returnCountdownActive) {
            clearReturnState()
            actions.add(Action.CancelScheduledReturnHome)
        } else {
            // Invalidate any previously posted return notification so an old notification can't kill the new share
            pendingPostedReturnGeneration = null
            pendingPostedReturnEventId = null
        }

        lastMessageId = share.messageId
        if (!isActiveNavigationState()) {
            sessionGeneration = allocateNextGeneration()
            activeResolveShareId = share.messageId
            pendingReplacement = null
            pendingReplacementShareId = null
            pendingReplacementResolveGeneration = 0L
            resetArrivalTrackers()
            state = State.RESOLVING
            lastStatusDetail = "Resolving destination"
            actions.add(Action.StartResolve(sessionGeneration, share, share.messageId))
        } else {
            // Each replacement share gets a unique monotonic resolveGeneration AND tracked shareId!
            val resolveGen = allocateNextGeneration()
            pendingReplacement = null
            pendingReplacementShareId = share.messageId
            pendingReplacementResolveGeneration = resolveGen
            actions.add(Action.StartResolve(resolveGen, share, share.messageId))
        }
        return actions
    }

    /**
     * Called when [GoogleMapsLinkResolver] completes resolving a destination.
     * Validates both `resolveGeneration` and `shareId` so interleaved slower resolutions NEVER overwrite
     * a newer incoming share.
     */
    fun onDestinationResolved(
        resolveGeneration: Long,
        destination: DestinationContext,
        policy: Policy,
        caps: EnvironmentCapabilities,
        shareId: String? = null
    ): List<Action> {
        if (resolveGeneration < sessionGeneration) return emptyList()

        val actions = mutableListOf<Action>()
        if (isActiveNavigationState()) {
            // Must match the latest pending replacement request
            if (resolveGeneration != pendingReplacementResolveGeneration) {
                return emptyList()
            }
            if (shareId != null && pendingReplacementShareId != null && shareId != pendingReplacementShareId) {
                return emptyList()
            }
            if (policy.confirmReplaceWhileNavigating) {
                pendingReplacement = destination
                actions.add(
                    Action.PromptReplaceConfirmation(
                        generation = resolveGeneration,
                        current = activeDestination,
                        incoming = destination,
                        shareId = pendingReplacementShareId
                    )
                )
                return actions
            }
            sessionGeneration = resolveGeneration
            pendingReplacement = null
            pendingReplacementShareId = null
            pendingReplacementResolveGeneration = 0L
            clearReturnState()
            resetArrivalTrackers()
            actions.add(Action.ClearSessionTelemetry)
        } else {
            if (resolveGeneration != sessionGeneration) {
                return emptyList()
            }
            if (shareId != null && activeResolveShareId != null && shareId != activeResolveShareId) {
                return emptyList()
            }
            activeResolveShareId = null
            clearReturnState()
            resetArrivalTrackers()
        }

        activeDestination = destination
        pendingReplacement = null
        pendingReplacementShareId = null
        pendingReplacementResolveGeneration = 0L

        if (!policy.autoStartOnBleReceive || policy.defaultMode == DefaultNavMode.ASK_EACH_TIME) {
            state = State.RECEIVED
            lastStatusDetail = "Awaiting user navigation mode choice"
            actions.add(Action.PromptModeChooser(sessionGeneration, destination))
            return actions
        }

        return actions + startProviderForMode(policy.defaultMode, destination, policy, caps)
    }

    /**
     * User decision on the replacement confirmation dialog while already navigating.
     * Optional [expectedGeneration] / [expectedShareId] prevent an obsolete dialog from accepting/dismissing
     * a newer pending replacement.
     */
    fun onReplaceConfirmationDecision(
        accepted: Boolean,
        policy: Policy,
        caps: EnvironmentCapabilities,
        expectedGeneration: Long? = null,
        expectedShareId: String? = null
    ): List<Action> {
        if (expectedGeneration != null && expectedGeneration != pendingReplacementResolveGeneration) {
            return emptyList()
        }
        if (expectedShareId != null && pendingReplacementShareId != null && expectedShareId != pendingReplacementShareId) {
            return emptyList()
        }
        val incoming = pendingReplacement ?: return emptyList()
        pendingReplacement = null
        pendingReplacementShareId = null
        pendingReplacementResolveGeneration = 0L
        if (!accepted) {
            return emptyList()
        }

        val actions = mutableListOf<Action>()
        if (returnCountdownActive) {
            actions.add(Action.CancelScheduledReturnHome)
        }
        clearReturnState()
        sessionGeneration = allocateNextGeneration()
        resetArrivalTrackers()
        activeDestination = incoming
        actions.add(Action.ClearSessionTelemetry)

        if (policy.defaultMode == DefaultNavMode.ASK_EACH_TIME) {
            state = State.RECEIVED
            actions.add(Action.PromptModeChooser(sessionGeneration, incoming))
            return actions
        }
        return actions + startProviderForMode(policy.defaultMode, incoming, policy, caps)
    }

    /**
     * Explicit user choice (when ASK_EACH_TIME or manual launch button on cockpit stage).
     */
    fun onManualStartMode(
        mode: DefaultNavMode,
        destination: DestinationContext?,
        policy: Policy,
        caps: EnvironmentCapabilities
    ): List<Action> {
        val actions = mutableListOf<Action>()
        if (returnCountdownActive) {
            actions.add(Action.CancelScheduledReturnHome)
        }
        clearReturnState()
        sessionGeneration = allocateNextGeneration()
        pendingReplacement = null
        pendingReplacementShareId = null
        pendingReplacementResolveGeneration = 0L
        activeResolveShareId = null
        resetArrivalTrackers()
        if (destination != null) {
            activeDestination = destination
        }
        val effectiveDest = activeDestination ?: DestinationContext(
            label = "Google Maps",
            query = null,
            lat = null,
            lng = null
        )
        return actions + startProviderForMode(mode, effectiveDest, policy, caps)
    }

    /**
     * Reports a launch failure (e.g. Maps missing, OS BAL rejected background start, intent error).
     * Transitions cleanly without launch loops and posts an actionable user notification if BAL-blocked.
     */
    fun onLaunchFailed(
        generation: Long,
        reason: String,
        balBlocked: Boolean = false
    ): List<Action> {
        if (generation != sessionGeneration) return emptyList()
        val dest = activeDestination
        if (balBlocked && dest != null) {
            state = State.INTERRUPTED
            lastStatusDetail = "Launch requires user tap (OS BAL): $reason"
            return listOf(Action.PostLaunchActionNotification(generation, dest, reason))
        }
        activeProvider = ActiveProvider.NONE
        state = State.ERROR
        lastStatusDetail = reason
        return listOf(Action.SurfaceError(generation, reason))
    }

    private fun startProviderForMode(
        mode: DefaultNavMode,
        destination: DestinationContext,
        policy: Policy,
        caps: EnvironmentCapabilities
    ): List<Action> {
        return when (mode) {
            DefaultNavMode.GOOGLE_MAPS_NATIVE -> {
                if (caps.nativeGoogleMapsReady) {
                    activeProvider = ActiveProvider.GOOGLE_MAPS_NATIVE
                    state = State.LAUNCHING
                    val preferSplit = policy.nativeMapsPresentation == NativeMapsPresentation.SPLIT_SCREEN_ADJACENT &&
                        caps.multiWindowSupported
                    lastStatusDetail = if (preferSplit) {
                        "Launching Google Maps split-screen navigation"
                    } else {
                        "Launching Google Maps native navigation"
                    }
                    listOf(Action.LaunchNativeMaps(sessionGeneration, destination, preferAdjacentSplit = preferSplit))
                } else {
                    activeProvider = ActiveProvider.NONE
                    state = State.ERROR
                    lastStatusDetail = "Google Maps not installed"
                    listOf(Action.SurfaceError(sessionGeneration, "Google Maps is not installed on this device"))
                }
            }
            DefaultNavMode.AA_SELF_MODE -> {
                if (caps.aaSelfModeReady) {
                    activeProvider = ActiveProvider.AA_SELF_MODE_EXTERNAL_OHU
                    state = State.LAUNCHING
                    lastStatusDetail = "Starting experimental AA Self-Mode"
                    listOf(Action.LaunchAaSelfMode(sessionGeneration, destination, policy.aaPresentation))
                } else if (policy.fallbackToNativeMapsOnAaFailure && caps.nativeGoogleMapsReady) {
                    activeProvider = ActiveProvider.GOOGLE_MAPS_NATIVE
                    state = State.LAUNCHING
                    val preferSplit = policy.nativeMapsPresentation == NativeMapsPresentation.SPLIT_SCREEN_ADJACENT &&
                        caps.multiWindowSupported
                    lastStatusDetail = "AA unavailable -> opted-in fallback to Google Maps"
                    listOf(Action.LaunchNativeMaps(sessionGeneration, destination, preferAdjacentSplit = preferSplit))
                } else {
                    activeProvider = ActiveProvider.NONE
                    state = State.ERROR
                    lastStatusDetail = "Experimental AA Self-Mode prerequisites not ready"
                    listOf(
                        Action.SurfaceError(
                            generation = sessionGeneration,
                            reason = "Experimental AA Self-Mode not ready (GMS + Maps + AA + Open Headunit required)",
                            aaNeedsSetup = true
                        )
                    )
                }
            }
            DefaultNavMode.ASK_EACH_TIME -> {
                state = State.RECEIVED
                listOf(Action.PromptModeChooser(sessionGeneration, destination))
            }
        }
    }

    /**
     * Real Google Maps guidance update from verified public notification OR user-consented passive accessibility.
     */
    fun onNativeMapsNotificationUpdate(
        generation: Long,
        isExplicitArrivalText: Boolean,
        isRerouting: Boolean,
        policy: Policy,
        caps: EnvironmentCapabilities
    ): List<Action> = onNativeMapsGuidanceUpdate(
        generation = generation,
        isExplicitArrivalText = isExplicitArrivalText,
        isRerouting = isRerouting,
        policy = policy,
        caps = caps
    )

    fun onNativeMapsGuidanceUpdate(
        generation: Long,
        isExplicitArrivalText: Boolean,
        isRerouting: Boolean,
        policy: Policy,
        caps: EnvironmentCapabilities
    ): List<Action> {
        if (generation != sessionGeneration || activeProvider != ActiveProvider.GOOGLE_MAPS_NATIVE) {
            return emptyList()
        }
        // Strict state transition guard: cancelled / idle / error sessions must NOT silently resume from stray events
        if (state == State.IDLE || state == State.CANCELLED || state == State.ERROR || state == State.RETURNING) {
            return emptyList()
        }

        val actions = mutableListOf<Action>()

        // Rerouting ALWAYS takes precedence over any arrival flag and cancels countdown + clears arrival state
        if (isRerouting) {
            if (returnCountdownActive) {
                actions.add(Action.CancelScheduledReturnHome)
            }
            clearReturnState()
            arrivalHandledForGeneration = false
            state = State.REROUTING
            lastStatusDetail = "Google Maps rerouting"
            return actions
        }

        // Confirmed resumed ordinary navigation clears any active arrival / return countdown cleanly
        if (!isExplicitArrivalText) {
            if (returnCountdownActive) {
                actions.add(Action.CancelScheduledReturnHome)
            }
            clearReturnState()
            arrivalHandledForGeneration = false
            state = State.NAVIGATING
            lastStatusDetail = "Navigating via Google Maps"
            return actions
        }

        // Explicit final arrival text: deduplicate repeated arrival cards for the same session
        val hasWaypoints = activeDestination?.hasIntermediateWaypoints == true
        if (hasWaypoints) {
            state = State.NAVIGATING
            lastStatusDetail = "Navigating via Google Maps (multi-stop waypoint guard active)"
            return actions
        }
        if (state == State.ARRIVED || arrivalHandledForGeneration) {
            return emptyList()
        }
        arrivalHandledForGeneration = true
        return actions + triggerConfirmedArrival(policy, caps, "Google Maps explicit arrival event")
    }

    /**
     * Called when Google Maps' tracked active navigation notification is removed.
     * NEVER infers ARRIVED from notification removal (only updates source availability).
     */
    fun onNativeMapsNotificationRemoved(
        generation: Long,
        policy: Policy,
        caps: EnvironmentCapabilities,
        hasOtherLiveSource: Boolean = false
    ): List<Action> {
        if (generation != sessionGeneration || activeProvider != ActiveProvider.GOOGLE_MAPS_NATIVE) {
            return emptyList()
        }
        if (hasOtherLiveSource) {
            return emptyList()
        }
        if (state == State.ARRIVED || state == State.RETURNING) {
            return emptyList()
        }
        if (isActiveNavigationState()) {
            state = State.ENDED_WITHOUT_CONFIRMED_ARRIVAL
            lastStatusDetail = "Google Maps notification ended without confirmed arrival"
            return listOf(Action.ClearSessionTelemetry)
        }
        return emptyList()
    }

    /**
     * Open Headunit `SESSION_STATE` lifecycle update (Experimental AA mode only).
     */
    fun onAaSessionState(
        generation: Long,
        sessionState: String,
        reason: String?,
        policy: Policy,
        caps: EnvironmentCapabilities
    ): List<Action> {
        if (generation != sessionGeneration || activeProvider != ActiveProvider.AA_SELF_MODE_EXTERNAL_OHU) {
            return emptyList()
        }
        if (state == State.IDLE || state == State.CANCELLED || state == State.ERROR) {
            return emptyList()
        }
        return when (sessionState.lowercase()) {
            "projecting", "connected" -> {
                aaSessionHealthy = true
                if (state == State.LAUNCHING || state == State.INTERRUPTED) {
                    state = State.NAVIGATING
                    lastStatusDetail = "AA session projecting"
                }
                emptyList()
            }
            "connecting" -> {
                lastStatusDetail = "AA connecting"
                emptyList()
            }
            "disconnected" -> {
                aaSessionHealthy = false
                if (reason.equals("user_exit", ignoreCase = true)) {
                    handleManualCancel(policy, caps, "AA exited by user")
                } else if (isActiveNavigationState()) {
                    state = State.INTERRUPTED
                    lastStatusDetail = "AA disconnected (${reason ?: "unknown"})"
                    emptyList()
                } else {
                    emptyList()
                }
            }
            "failed" -> {
                aaSessionHealthy = false
                if (isActiveNavigationState()) {
                    state = State.INTERRUPTED
                    lastStatusDetail = "AA connection failed (${reason ?: "unknown"})"
                }
                emptyList()
            }
            else -> emptyList()
        }
    }

    /**
     * Real AA Channel 10 structured navigation telemetry event (Experimental AA mode only).
     *
     * Strict P0-3 Arrival Policy:
     * - NEVER infers ARRIVED from `distanceMeters == 0` alone or from proximity followed by a generic stop signal.
     * - Requires explicit final arrival confirmation ([isExplicitArrivedText] or [isConfirmedFinalCompletion])
     *   while the session is healthy, non-rerouting, and has no intermediate waypoints.
     */
    fun onAaNavigationTelemetry(
        generation: Long,
        maneuver: ManeuverType,
        distanceMeters: Int?,
        remainingDistanceMeters: Int?,
        isStopSignal: Boolean,
        isExplicitArrivedText: Boolean,
        isRerouting: Boolean,
        policy: Policy,
        caps: EnvironmentCapabilities,
        isConfirmedFinalCompletion: Boolean = false
    ): List<Action> {
        if (generation != sessionGeneration || activeProvider != ActiveProvider.AA_SELF_MODE_EXTERNAL_OHU) {
            return emptyList()
        }
        if (state == State.IDLE || state == State.CANCELLED || state == State.ERROR || state == State.RETURNING) {
            return emptyList()
        }

        val actions = mutableListOf<Action>()

        if (isStopSignal) {
            if (state == State.ARRIVED) {
                return emptyList()
            }
            if (isActiveNavigationState()) {
                state = State.ENDED_WITHOUT_CONFIRMED_ARRIVAL
                lastStatusDetail = "AA navigation stopped without confirmed arrival"
                clearReturnState()
                resetArrivalTrackers()
                actions.add(Action.ClearSessionTelemetry)
            }
            return actions
        }

        if (isRerouting) {
            if (returnCountdownActive) {
                actions.add(Action.CancelScheduledReturnHome)
            }
            clearReturnState()
            arrivalHandledForGeneration = false
            state = State.REROUTING
            lastStatusDetail = "Rerouting"
            return actions
        }

        val hasWaypoints = activeDestination?.hasIntermediateWaypoints == true
        val confirmedFinalArrival = !hasWaypoints &&
            aaSessionHealthy &&
            (isConfirmedFinalCompletion || (maneuver == ManeuverType.ARRIVE && isExplicitArrivedText))

        if (confirmedFinalArrival) {
            if (state == State.ARRIVED || arrivalHandledForGeneration) {
                return emptyList()
            }
            arrivalHandledForGeneration = true
            return actions + triggerConfirmedArrival(policy, caps, "AA confirmed final arrival event")
        }

        // Ordinary ongoing navigation update -> cancel any pending arrival countdown
        if (returnCountdownActive) {
            actions.add(Action.CancelScheduledReturnHome)
            clearReturnState()
        }
        arrivalHandledForGeneration = false
        aaSessionHealthy = true
        state = State.NAVIGATING
        lastStatusDetail = "Navigating via experimental AA"
        return actions
    }

    /**
     * Telemetry staleness / source disconnect expiry NEVER triggers ARRIVED!
     */
    fun onTelemetryStaleTimeout(generation: Long): List<Action> {
        if (generation != sessionGeneration) return emptyList()
        if (state == State.NAVIGATING || state == State.REROUTING) {
            state = State.INTERRUPTED
            lastStatusDetail = "Navigation telemetry timed out (not treated as arrival)"
            return listOf(Action.ClearSessionTelemetry)
        }
        return emptyList()
    }

    /**
     * Explicit user tap on "Stay Here" / cancel return countdown banner.
     * Clears both UI countdown and coordinator countdown state consistently.
     */
    fun onCancelReturnCountdown(): List<Action> {
        if (!returnCountdownActive && pendingReturnEventId == null) return emptyList()
        clearReturnState()
        lastStatusDetail = "Arrival auto-return cancelled by user"
        return listOf(Action.CancelScheduledReturnHome)
    }

    /**
     * Explicit user tap on "End Navigation" / cancel button inside YuaNav.
     */
    fun onUserCancelNavigation(policy: Policy, caps: EnvironmentCapabilities): List<Action> {
        return handleManualCancel(policy, caps, "Cancelled by user")
    }

    private fun handleManualCancel(
        policy: Policy,
        caps: EnvironmentCapabilities,
        detail: String
    ): List<Action> {
        val actions = mutableListOf<Action>()
        if (returnCountdownActive) {
            actions.add(Action.CancelScheduledReturnHome)
        }
        clearReturnState()
        state = State.CANCELLED
        lastStatusDetail = detail
        resetArrivalTrackers()
        actions.add(Action.ClearSessionTelemetry)

        if (policy.autoReturnHomeOnManualCancel) {
            actions.addAll(executeReturnHome(ReturnReason.MANUAL_CANCEL, caps))
        }
        return actions
    }

    private fun triggerConfirmedArrival(
        policy: Policy,
        caps: EnvironmentCapabilities,
        detail: String
    ): List<Action> {
        if (state == State.ARRIVED || state == State.RETURNING) {
            return emptyList()
        }
        state = State.ARRIVED
        lastStatusDetail = detail

        if (!policy.autoReturnHomeOnArrival) {
            return emptyList()
        }
        val delaySec = policy.arrivalReturnDelaySeconds.coerceIn(0, 10)
        return if (delaySec == 0) {
            executeReturnHome(ReturnReason.ARRIVED, caps)
        } else {
            val delayMs = delaySec * 1000L
            val eventId = ++returnEventSeq
            val deadline = nowMonotonicMs() + delayMs
            returnCountdownActive = true
            pendingReturnReason = ReturnReason.ARRIVED
            pendingReturnEventId = eventId
            returnDeadlineMonotonicMs = deadline
            listOf(
                Action.ScheduleReturnHome(
                    generation = sessionGeneration,
                    delayMs = delayMs,
                    reason = ReturnReason.ARRIVED,
                    returnEventId = eventId,
                    deadlineMonotonicMs = deadline
                )
            )
        }
    }

    /**
     * Fires when the scheduled arrival delay expires. Ignores stale generations, mismatched event IDs,
     * or already-cancelled countdowns!
     */
    fun onReturnHomeTimerFired(
        generation: Long,
        caps: EnvironmentCapabilities,
        returnEventId: Long? = null
    ): List<Action> {
        if (generation != sessionGeneration || !returnCountdownActive) return emptyList()
        if (returnEventId != null && pendingReturnEventId != null && returnEventId != pendingReturnEventId) {
            return emptyList()
        }
        val reason = pendingReturnReason ?: ReturnReason.ARRIVED
        val eventId = pendingReturnEventId ?: ++returnEventSeq
        returnCountdownActive = false
        pendingReturnReason = null
        pendingReturnEventId = null
        returnDeadlineMonotonicMs = null
        return executeReturnHome(reason, caps, explicitEventId = eventId)
    }

    /**
     * Verifies a user tap on a posted return-home notification (or internal return action).
     * Returns `true` ONLY if the action matches the latest unconsumed posted return event AND no newer
     * session has started since; otherwise returns `false` so stale session A notifications NEVER wipe session B!
     */
    fun onReturnHomeActionTapped(generation: Long, returnEventId: Long): Boolean {
        if (generation <= 0L || returnEventId <= 0L) return false
        if (generation != pendingPostedReturnGeneration || returnEventId != pendingPostedReturnEventId) {
            return false
        }
        if (sessionGeneration != generation) {
            pendingPostedReturnGeneration = null
            pendingPostedReturnEventId = null
            return false
        }
        // Consume once
        pendingPostedReturnGeneration = null
        pendingPostedReturnEventId = null
        return true
    }

    private fun executeReturnHome(
        reason: ReturnReason,
        caps: EnvironmentCapabilities,
        explicitEventId: Long = ++returnEventSeq
    ): List<Action> {
        state = State.RETURNING
        val currentGen = sessionGeneration
        val actions = mutableListOf<Action>(Action.ClearSessionTelemetry)
        // Strict visibility check: isInMultiWindowMode alone does NOT prove the Activity is currently visible!
        if (caps.yuaNavInForeground) {
            state = State.IDLE
            activeProvider = ActiveProvider.NONE
            activeDestination = null
            pendingReplacement = null
            pendingReplacementShareId = null
            pendingReplacementResolveGeneration = 0L
            clearReturnState()
            resetArrivalTrackers()
            lastStatusDetail = "Returned to standby ($reason)"
            actions.add(Action.ReturnHomeDirectly(currentGen, reason, explicitEventId))
        } else {
            state = State.IDLE
            activeProvider = ActiveProvider.NONE
            activeDestination = null
            pendingReplacement = null
            pendingReplacementShareId = null
            pendingReplacementResolveGeneration = 0L
            clearReturnState()
            resetArrivalTrackers()
            // Bind this one-time return notification to currentGen + explicitEventId
            pendingPostedReturnGeneration = currentGen
            pendingPostedReturnEventId = explicitEventId
            lastStatusDetail = "Return notification posted ($reason; OS BAL respected)"
            actions.add(Action.PostReturnHomeNotification(currentGen, reason, explicitEventId))
        }
        return actions
    }
}
