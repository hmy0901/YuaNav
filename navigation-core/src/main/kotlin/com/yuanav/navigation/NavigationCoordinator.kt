/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.navigation

/**
 * Centralized, deterministic Navigation Lifecycle State Machine for YuaNav Headunit (v0.1.0-alpha.6).
 *
 * Maps-First Pivot:
 * - Default navigation mode for fresh installs and migrated alpha.5 upgrades is [DefaultNavMode.GOOGLE_MAPS_NATIVE]
 *   with split-screen adjacent presentation (Google Maps left + YuaNav large-text 1-3 turn panel right).
 * - Zero Open Headunit / Android Auto / DHU dependency on the native Google Maps path!
 * - AA Self-Mode is strictly retained as an optional experimental mode (disabled by default).
 *
 * State Machine (Section 7):
 * `IDLE -> RECEIVED -> RESOLVING -> LAUNCHING -> NAVIGATING <-> REROUTING / INTERRUPTED -> ARRIVED -> RETURNING -> IDLE`
 * plus explicit terminal/error states `CANCELLED`, `ENDED_WITHOUT_CONFIRMED_ARRIVAL`, `ERROR`.
 *
 * Safety Guarantees:
 * - Idempotent `messageId` deduplication + monotonic `sessionGeneration` isolation
 * - NEVER maps notification removal, GPS proximity, zero speed, reroute, disconnect, or app kill alone to `ARRIVED`
 * - NEVER loops launching when Maps is missing, network/GPS is unavailable, or OS BAL rejects launch
 * - Cancels return-home countdown immediately if navigation resumes or a newer destination arrives
 * - Separates manual cancel from arrival; NEVER force-stops Google Maps or AA
 */
class NavigationCoordinator(
    private val nowMs: () -> Long = { System.currentTimeMillis() }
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
        val returnCountdownActive: Boolean
    )

    sealed class Action {
        data class StartResolve(val generation: Long, val share: IncomingShare) : Action()
        data class PromptModeChooser(val generation: Long, val destination: DestinationContext) : Action()
        data class PromptReplaceConfirmation(val generation: Long, val current: DestinationContext?, val incoming: DestinationContext) : Action()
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
        data class ScheduleReturnHome(val generation: Long, val delayMs: Long, val reason: ReturnReason) : Action()
        data object CancelScheduledReturnHome : Action()
        data class ReturnHomeDirectly(val generation: Long, val reason: ReturnReason) : Action()
        data class PostReturnHomeNotification(val generation: Long, val reason: ReturnReason) : Action()
        data class SurfaceError(val generation: Long, val reason: String, val aaNeedsSetup: Boolean = false) : Action()
        data object ClearSessionTelemetry : Action()
    }

    companion object {
        private const val MAX_DEDUP_IDS = 64
        const val AA_FINAL_DESTINATION_PROXIMITY_METERS = 50
        const val AA_FINAL_REMAINING_PROXIMITY_METERS = 80
        const val AA_ARRIVAL_STOP_WINDOW_MS = 15_000L
        const val MAPS_ARRIVAL_REMOVE_WINDOW_MS = 20_000L
    }

    private var state: State = State.IDLE
    private var sessionGeneration: Long = 0L
    private var activeProvider: ActiveProvider = ActiveProvider.NONE
    private var activeDestination: DestinationContext? = null
    private var pendingReplacement: DestinationContext? = null
    private var pendingReplacementShareId: String? = null
    private var lastMessageId: String? = null
    private var lastStatusDetail: String? = null
    private var returnCountdownActive: Boolean = false
    private var pendingReturnReason: ReturnReason? = null

    // Arrival corroboration guards (reset on every new sessionGeneration)
    private var lastAaDestinationEventMs: Long = 0L
    private var aaDestinationProximityConfirmed: Boolean = false
    private var aaSessionHealthy: Boolean = false
    private var lastMapsExplicitArrivalMs: Long = 0L

    private val seenMessageIds = ArrayDeque<String>()

    fun snapshot(): Snapshot = Snapshot(
        state = state,
        sessionGeneration = sessionGeneration,
        activeProvider = activeProvider,
        activeDestination = activeDestination,
        pendingReplacement = pendingReplacement,
        lastMessageId = lastMessageId,
        lastStatusDetail = lastStatusDetail,
        returnCountdownActive = returnCountdownActive
    )

    private fun isActiveNavigationState(): Boolean = when (state) {
        State.LAUNCHING, State.NAVIGATING, State.REROUTING, State.INTERRUPTED -> true
        else -> false
    }

    private fun resetArrivalTrackers() {
        lastAaDestinationEventMs = 0L
        aaDestinationProximityConfirmed = false
        aaSessionHealthy = false
        lastMapsExplicitArrivalMs = 0L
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
        val now = nowMs()
        if (share.isCancelled) return emptyList()
        if (share.expiresAtEpochMs != null && now > share.expiresAtEpochMs) return emptyList()
        if (!recordMessageId(share.messageId)) {
            return emptyList()
        }

        val actions = mutableListOf<Action>()
        if (returnCountdownActive) {
            returnCountdownActive = false
            pendingReturnReason = null
            actions.add(Action.CancelScheduledReturnHome)
        }

        lastMessageId = share.messageId
        if (!isActiveNavigationState()) {
            sessionGeneration++
            resetArrivalTrackers()
            state = State.RESOLVING
            lastStatusDetail = "Resolving destination"
            actions.add(Action.StartResolve(sessionGeneration, share))
        } else {
            pendingReplacementShareId = share.messageId
            actions.add(Action.StartResolve(sessionGeneration + 1L, share))
        }
        return actions
    }

    /**
     * Called when [GoogleMapsLinkResolver] completes resolving a destination.
     */
    fun onDestinationResolved(
        resolveGeneration: Long,
        destination: DestinationContext,
        policy: Policy,
        caps: EnvironmentCapabilities
    ): List<Action> {
        if (resolveGeneration < sessionGeneration) return emptyList()

        val actions = mutableListOf<Action>()
        if (isActiveNavigationState() && resolveGeneration > sessionGeneration) {
            if (policy.confirmReplaceWhileNavigating) {
                pendingReplacement = destination
                actions.add(Action.PromptReplaceConfirmation(resolveGeneration, activeDestination, destination))
                return actions
            }
            sessionGeneration = resolveGeneration
            resetArrivalTrackers()
            actions.add(Action.ClearSessionTelemetry)
        } else if (resolveGeneration > sessionGeneration) {
            sessionGeneration = resolveGeneration
            resetArrivalTrackers()
        }

        activeDestination = destination
        pendingReplacement = null
        pendingReplacementShareId = null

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
     */
    fun onReplaceConfirmationDecision(
        accepted: Boolean,
        policy: Policy,
        caps: EnvironmentCapabilities
    ): List<Action> {
        val incoming = pendingReplacement ?: return emptyList()
        pendingReplacement = null
        pendingReplacementShareId = null
        if (!accepted) {
            return emptyList()
        }

        val actions = mutableListOf<Action>()
        if (returnCountdownActive) {
            returnCountdownActive = false
            pendingReturnReason = null
            actions.add(Action.CancelScheduledReturnHome)
        }
        sessionGeneration++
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
            returnCountdownActive = false
            pendingReturnReason = null
            actions.add(Action.CancelScheduledReturnHome)
        }
        sessionGeneration++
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
        val actions = mutableListOf<Action>()
        if (returnCountdownActive && !isExplicitArrivalText) {
            returnCountdownActive = false
            pendingReturnReason = null
            actions.add(Action.CancelScheduledReturnHome)
        }
        if (isRerouting) {
            state = State.REROUTING
            lastMapsExplicitArrivalMs = 0L
            lastStatusDetail = "Google Maps rerouting"
            return actions
        }

        state = State.NAVIGATING
        lastStatusDetail = "Navigating via Google Maps"

        val hasWaypoints = activeDestination?.hasIntermediateWaypoints == true
        if (!hasWaypoints && isExplicitArrivalText) {
            lastMapsExplicitArrivalMs = nowMs()
            return actions + triggerConfirmedArrival(policy, caps, "Google Maps explicit arrival event")
        }
        return actions
    }

    /**
     * Called when Google Maps' active navigation notification is removed.
     * NEVER treats notification removal alone as ARRIVED unless explicit final arrival was just observed!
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
        val hasWaypoints = activeDestination?.hasIntermediateWaypoints == true
        val recentArrival = lastMapsExplicitArrivalMs > 0L &&
            (nowMs() - lastMapsExplicitArrivalMs) <= MAPS_ARRIVAL_REMOVE_WINDOW_MS

        if (!hasWaypoints && recentArrival && state != State.ARRIVED && state != State.RETURNING) {
            return triggerConfirmedArrival(policy, caps, "Google Maps arrived and closed notification")
        }
        if (hasOtherLiveSource) {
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
                if (state == State.IDLE) return emptyList()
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
        caps: EnvironmentCapabilities
    ): List<Action> {
        if (generation != sessionGeneration || activeProvider != ActiveProvider.AA_SELF_MODE_EXTERNAL_OHU) {
            return emptyList()
        }
        val now = nowMs()
        val actions = mutableListOf<Action>()

        if (isStopSignal) {
            val hasWaypoints = activeDestination?.hasIntermediateWaypoints == true
            val withinArrivalWindow = aaDestinationProximityConfirmed &&
                (now - lastAaDestinationEventMs) <= AA_ARRIVAL_STOP_WINDOW_MS
            if (!hasWaypoints && withinArrivalWindow && aaSessionHealthy &&
                (state == State.NAVIGATING || state == State.LAUNCHING)
            ) {
                return triggerConfirmedArrival(policy, caps, "AA final destination completed")
            }
            if (isActiveNavigationState()) {
                state = State.ENDED_WITHOUT_CONFIRMED_ARRIVAL
                lastStatusDetail = "AA navigation stopped without confirmed arrival"
                resetArrivalTrackers()
                actions.add(Action.ClearSessionTelemetry)
            }
            return actions
        }

        if (returnCountdownActive) {
            returnCountdownActive = false
            pendingReturnReason = null
            actions.add(Action.CancelScheduledReturnHome)
        }

        if (isRerouting) {
            state = State.REROUTING
            aaDestinationProximityConfirmed = false
            lastStatusDetail = "Rerouting"
            return actions
        }

        aaSessionHealthy = true
        state = State.NAVIGATING
        lastStatusDetail = "Navigating via experimental AA"

        val hasWaypoints = activeDestination?.hasIntermediateWaypoints == true
        if (!hasWaypoints && maneuver == ManeuverType.ARRIVE) {
            val nearTurn = distanceMeters != null && distanceMeters <= AA_FINAL_DESTINATION_PROXIMITY_METERS
            val nearTotal = remainingDistanceMeters != null && remainingDistanceMeters <= AA_FINAL_REMAINING_PROXIMITY_METERS
            if (nearTurn || nearTotal || isExplicitArrivedText) {
                aaDestinationProximityConfirmed = true
                lastAaDestinationEventMs = now
            }
            if ((distanceMeters == 0 && (nearTotal || remainingDistanceMeters == null)) || isExplicitArrivedText) {
                return actions + triggerConfirmedArrival(policy, caps, "AA explicit arrival event")
            }
        } else {
            aaDestinationProximityConfirmed = false
        }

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
            returnCountdownActive = false
            pendingReturnReason = null
            actions.add(Action.CancelScheduledReturnHome)
        }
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
            returnCountdownActive = true
            pendingReturnReason = ReturnReason.ARRIVED
            listOf(Action.ScheduleReturnHome(sessionGeneration, delaySec * 1000L, ReturnReason.ARRIVED))
        }
    }

    /**
     * Fires when the scheduled arrival delay expires. Ignores stale generations or cancelled countdowns!
     */
    fun onReturnHomeTimerFired(generation: Long, caps: EnvironmentCapabilities): List<Action> {
        if (generation != sessionGeneration || !returnCountdownActive) return emptyList()
        val reason = pendingReturnReason ?: ReturnReason.ARRIVED
        returnCountdownActive = false
        pendingReturnReason = null
        return executeReturnHome(reason, caps)
    }

    private fun executeReturnHome(reason: ReturnReason, caps: EnvironmentCapabilities): List<Action> {
        state = State.RETURNING
        val actions = mutableListOf<Action>(Action.ClearSessionTelemetry)
        if (caps.yuaNavInForeground || caps.isInMultiWindowMode) {
            state = State.IDLE
            activeProvider = ActiveProvider.NONE
            activeDestination = null
            pendingReplacement = null
            resetArrivalTrackers()
            lastStatusDetail = "Returned to standby ($reason)"
            actions.add(Action.ReturnHomeDirectly(sessionGeneration, reason))
        } else {
            state = State.IDLE
            activeProvider = ActiveProvider.NONE
            activeDestination = null
            pendingReplacement = null
            resetArrivalTrackers()
            lastStatusDetail = "Return notification posted ($reason; OS BAL respected)"
            actions.add(Action.PostReturnHomeNotification(sessionGeneration, reason))
        }
        return actions
    }
}
