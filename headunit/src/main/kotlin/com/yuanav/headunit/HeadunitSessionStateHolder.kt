/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.headunit

import android.os.SystemClock
import com.yuanav.backend.HeadunitEnvironmentPolicy
import com.yuanav.backend.OpenHeadunitNavContract
import com.yuanav.backend.OpenHeadunitSettingsContract
import com.yuanav.linkresolver.ResolvedDestination
import com.yuanav.navigation.FusedGuidanceState
import com.yuanav.navigation.GuidanceObservation
import com.yuanav.navigation.GuidanceSourceKind
import com.yuanav.navigation.NavigationCoordinator
import com.yuanav.navigation.NavigationGuidanceFusionEngine

enum class HeadunitDisplayMode {
    /** Clean automotive cockpit standby — NEVER auto-starts simulated navigation */
    IDLE_STANDBY,

    /** Primary P0 Mode: Native Google Maps split-screen + right-side large-text 1-3 turn panel */
    COMPANION_SPLIT_OR_ASSIST,

    /** Optional Experimental Mode: Local AA Self-Mode external interop bridge (Open Headunit + Channel 10) */
    ANDROID_AUTO_SELF_MODE,

    /** Isolated WebView Google Maps Preview (experimental backup, NOT turn-by-turn) */
    WEB_PREVIEW_EXPERIMENTAL,

    /** Dev-only synthetic Taipei simulation PoC (strictly user opt-in, permanent red banner) */
    SIMULATION_DEV_ONLY
}

/**
 * Immutable session snapshot captured when a data source event is received so asynchronous callbacks
 * can NEVER re-attribute stale session A events into a newly started session B.
 */
data class GuidanceSessionToken(
    val sessionId: String,
    val coordinatorGeneration: Long,
    val telemetryEpoch: Long,
    val startedMonotonicMs: Long,
    val startedWallClockMs: Long,
    val activeProvider: NavigationCoordinator.ActiveProvider,
    val accepting: Boolean,
    val routeEpoch: Long = 0L
)

data class GuidanceIngestionResult(
    val fused: FusedGuidanceState,
    val accepted: Boolean
)

/**
 * Process-scoped state holder, shared [NavigationCoordinator], and shared [NavigationGuidanceFusionEngine]
 * with serialized state transitions (v0.1.0-alpha.7).
 *
 * Guarantees:
 * - Changing Language/Theme, resizing split-screen panes, rotating screens, or backgrounding into
 *   Google Maps preserves active session state, arrival countdown deadline, and pending return identity.
 * - `clearSessionTelemetry()` and `resetToIdle()` atomically advance `telemetryEpoch` / close the engine
 *   ingestion gate so late callbacks from prior sessions cannot write stale turns back into UI state.
 * - Listener registration tracks ownership so destroying an old Activity never clears a recreated Activity's callbacks.
 */
object HeadunitSessionStateHolder {
    private val stateLock = Any()

    val coordinator = NavigationCoordinator(
        nowMs = { System.currentTimeMillis() },
        nowMonotonicMs = { SystemClock.elapsedRealtime() }
    )

    val fusionEngine = NavigationGuidanceFusionEngine(
        nowMonotonicMs = { SystemClock.elapsedRealtime() }
    )

    private var telemetryEpoch: Long = 0L
    private var manualSessionSeq: Long = 0L
    private var currentSessionToken: GuidanceSessionToken = GuidanceSessionToken(
        sessionId = "idle-0",
        coordinatorGeneration = 0L,
        telemetryEpoch = 0L,
        startedMonotonicMs = 0L,
        startedWallClockMs = 0L,
        activeProvider = NavigationCoordinator.ActiveProvider.NONE,
        accepting = false
    )

    private var fusedListenerOwner: Any? = null
    private val pendingLaunchDestinations = LinkedHashMap<Long, ResolvedDestination>()

    @Volatile
    var displayMode: HeadunitDisplayMode = HeadunitDisplayMode.IDLE_STANDBY

    @Volatile
    var activeDestination: ResolvedDestination? = null

    @Volatile
    var activeWebPreviewUrl: String? = null

    @Volatile
    var latestFusedGuidance: FusedGuidanceState? = null

    @Volatile
    var latestAaTelemetry: OpenHeadunitNavContract.StructuredAaTelemetry? = null

    @Volatile
    var aaBridgeSessionState: String = "IDLE"

    @Volatile
    var lastEnvSnapshot: HeadunitEnvironmentPolicy.EnvironmentSnapshot? = null

    @Volatile
    var lastEnvEvaluation: HeadunitEnvironmentPolicy.EnvironmentEvaluation? = null

    @Volatile
    var lastSplitReport: WindowSplitReport? = null

    @Volatile
    var lastMapsLaunchOutcome: MapsLaunchOutcome? = null

    @Volatile
    var lastOhuStateReply: OpenHeadunitSettingsContract.QueryStateReply? = null

    @Volatile
    var lastOhuConfig: OpenHeadunitSettingsContract.OpenHeadunitConfig? = null

    @Volatile
    var ohuExternalConfigEnabled: Boolean? = null

    @Volatile
    var lanFallbackActive: Boolean = false

    @Volatile
    var userPausedSimulation: Boolean = false

    @Volatile
    var overlayActive: Boolean = false

    @Volatile
    var lastOverlayError: String? = null

    @Volatile
    var isAaReceiverOwnedByMainActivity: Boolean = false

    // Persisted arrival return countdown state across Activity recreation
    @Volatile
    var activeReturnCountdownGeneration: Long? = null

    @Volatile
    var activeReturnCountdownEventId: Long? = null

    @Volatile
    var activeReturnCountdownDeadlineMs: Long? = null

    @Volatile
    var onFusedGuidanceChanged: ((FusedGuidanceState) -> Unit)? = null

    fun setFusedGuidanceListener(owner: Any, listener: (FusedGuidanceState) -> Unit) {
        synchronized(stateLock) {
            fusedListenerOwner = owner
            onFusedGuidanceChanged = listener
        }
    }

    fun clearFusedGuidanceListener(owner: Any) {
        synchronized(stateLock) {
            if (fusedListenerOwner === owner) {
                fusedListenerOwner = null
                onFusedGuidanceChanged = null
            }
        }
    }

    fun putPendingLaunchDestination(generation: Long, destination: ResolvedDestination) {
        synchronized(stateLock) {
            pendingLaunchDestinations[generation] = destination
            while (pendingLaunchDestinations.size > 16) {
                val oldest = pendingLaunchDestinations.keys.firstOrNull() ?: break
                pendingLaunchDestinations.remove(oldest)
            }
        }
    }

    fun getPendingLaunchDestination(generation: Long): ResolvedDestination? =
        synchronized(stateLock) { pendingLaunchDestinations[generation] }

    fun removePendingLaunchDestination(generation: Long): ResolvedDestination? =
        synchronized(stateLock) { pendingLaunchDestinations.remove(generation) }

    fun captureSessionToken(): GuidanceSessionToken = synchronized(stateLock) {
        currentSessionToken.copy(routeEpoch = fusionEngine.currentRouteEpoch())
    }

    fun captureRouteEpoch(): Long = synchronized(stateLock) { fusionEngine.currentRouteEpoch() }

    fun isCurrentToken(token: GuidanceSessionToken): Boolean = synchronized(stateLock) {
        val current = currentSessionToken
        token.accepting && current.accepting &&
            token.sessionId == current.sessionId &&
            token.coordinatorGeneration == current.coordinatorGeneration &&
            token.telemetryEpoch == current.telemetryEpoch &&
            token.activeProvider == current.activeProvider
    }

    fun startNewSession(
        generation: Long,
        provider: NavigationCoordinator.ActiveProvider = NavigationCoordinator.ActiveProvider.GOOGLE_MAPS_NATIVE
    ) {
        val fused: FusedGuidanceState
        synchronized(stateLock) {
            telemetryEpoch++
            val nowMono = SystemClock.elapsedRealtime()
            val nowWall = System.currentTimeMillis()
            val sid = "gen-$generation"
            currentSessionToken = GuidanceSessionToken(
                sessionId = sid,
                coordinatorGeneration = generation,
                telemetryEpoch = telemetryEpoch,
                startedMonotonicMs = nowMono,
                startedWallClockMs = nowWall,
                activeProvider = provider,
                accepting = true
            )
            activeReturnCountdownGeneration = null
            activeReturnCountdownEventId = null
            activeReturnCountdownDeadlineMs = null
            fusionEngine.startNewSession(sid)
            fused = fusionEngine.evaluate()
            latestFusedGuidance = fused
            latestAaTelemetry = null
        }
        LargeFontNavigationOverlayService.pushFusedGuidance(fused)
    }

    /**
     * Opens a passive observation session when the user manually enters the Companion or AA stage
     * without an active coordinator trip, while preserving coordinator generation isolation.
     */
    fun ensureManualObservationSession(provider: NavigationCoordinator.ActiveProvider) {
        val fused: FusedGuidanceState?
        synchronized(stateLock) {
            if (currentSessionToken.accepting) return
            telemetryEpoch++
            val sid = "manual-${++manualSessionSeq}"
            currentSessionToken = GuidanceSessionToken(
                sessionId = sid,
                coordinatorGeneration = coordinator.snapshot().sessionGeneration,
                telemetryEpoch = telemetryEpoch,
                startedMonotonicMs = SystemClock.elapsedRealtime(),
                startedWallClockMs = System.currentTimeMillis(),
                activeProvider = provider,
                accepting = true
            )
            fusionEngine.startNewSession(sid)
            fused = fusionEngine.evaluate()
            latestFusedGuidance = fused
        }
        LargeFontNavigationOverlayService.pushFusedGuidance(fused)
    }

    fun ingestGuidanceObservation(
        observation: GuidanceObservation,
        capturedToken: GuidanceSessionToken? = null
    ): FusedGuidanceState = ingestGuidanceObservationWithResult(observation, capturedToken).fused

    fun ingestGuidanceObservationWithResult(
        observation: GuidanceObservation,
        capturedToken: GuidanceSessionToken? = null
    ): GuidanceIngestionResult {
        val fused: FusedGuidanceState
        val accepted: Boolean
        val listener: ((FusedGuidanceState) -> Unit)?
        synchronized(stateLock) {
            if (capturedToken != null) {
                val cur = currentSessionToken
                if (!cur.accepting ||
                    !capturedToken.accepting ||
                    capturedToken.sessionId != cur.sessionId ||
                    capturedToken.telemetryEpoch != cur.telemetryEpoch
                ) {
                    return GuidanceIngestionResult(
                        latestFusedGuidance ?: fusionEngine.evaluate(),
                        accepted = false
                    )
                }
            }
            fused = fusionEngine.ingest(observation)
            accepted = fusionEngine.wasAccepted(observation)
            latestFusedGuidance = fused
            listener = onFusedGuidanceChanged
            if (accepted && NotificationDiagnosticsStore.isEnabled()) {
                val etaAvailable = fused.etaText != null || fused.etaEpochMs != null ||
                    fused.remainingDurationSeconds != null
                val arrowAvailable = fused.firstManeuver?.let {
                    it.maneuver != com.yuanav.navigation.ManeuverType.UNKNOWN
                } == true && !fused.isRerouting
                NotificationDiagnosticsStore.recordDisplayState(
                    etaVisible = etaAvailable,
                    firstArrowVisible = arrowAvailable,
                    messageCode = when {
                        fused.isRerouting -> "REROUTING"
                        fused.firstTurnUnavailable -> "TURN_UNAVAILABLE"
                        fused.conflictNote != null -> "CONFLICT"
                        fused.primarySource == null -> "WAITING"
                        else -> "NONE"
                    }
                )
            }
        }
        LargeFontNavigationOverlayService.pushFusedGuidance(fused)
        listener?.invoke(fused)
        return GuidanceIngestionResult(fused, accepted)
    }

    fun evaluateFreshGuidance(): FusedGuidanceState = synchronized(stateLock) {
        val fused = fusionEngine.evaluate()
        latestFusedGuidance = fused
        fused
    }

    fun onDataSourceDisconnected(source: GuidanceSourceKind) {
        val fused: FusedGuidanceState
        val listener: ((FusedGuidanceState) -> Unit)?
        synchronized(stateLock) {
            when (source) {
                GuidanceSourceKind.ANDROID_AUTO_CHANNEL_10 -> latestAaTelemetry = null
                else -> {}
            }
            fusionEngine.onSourceDisconnectedOrRevoked(source)
            fused = fusionEngine.evaluate()
            latestFusedGuidance = fused
            listener = onFusedGuidanceChanged
        }
        LargeFontNavigationOverlayService.pushFusedGuidance(fused)
        listener?.invoke(fused)
    }

    fun clearSessionTelemetry() {
        val fused: FusedGuidanceState
        val listener: ((FusedGuidanceState) -> Unit)?
        synchronized(stateLock) {
            telemetryEpoch++
            currentSessionToken = currentSessionToken.copy(telemetryEpoch = telemetryEpoch)
            fusionEngine.clearAll()
            fused = fusionEngine.evaluate()
            latestFusedGuidance = fused
            latestAaTelemetry = null
            listener = onFusedGuidanceChanged
        }
        LargeFontNavigationOverlayService.pushFusedGuidance(fused)
        listener?.invoke(fused)
    }

    fun resetToIdle() {
        val fused: FusedGuidanceState
        synchronized(stateLock) {
            telemetryEpoch++
            displayMode = HeadunitDisplayMode.IDLE_STANDBY
            activeDestination = null
            activeWebPreviewUrl = null
            lastMapsLaunchOutcome = null
            activeReturnCountdownGeneration = null
            activeReturnCountdownEventId = null
            activeReturnCountdownDeadlineMs = null
            val closedId = "idle-$telemetryEpoch"
            currentSessionToken = GuidanceSessionToken(
                sessionId = closedId,
                coordinatorGeneration = coordinator.snapshot().sessionGeneration,
                telemetryEpoch = telemetryEpoch,
                startedMonotonicMs = SystemClock.elapsedRealtime(),
                startedWallClockMs = System.currentTimeMillis(),
                activeProvider = NavigationCoordinator.ActiveProvider.NONE,
                accepting = false
            )
            fusionEngine.closeSession(closedId)
            fused = fusionEngine.evaluate()
            latestFusedGuidance = fused
            latestAaTelemetry = null
            aaBridgeSessionState = "IDLE"
            userPausedSimulation = false
        }
        LargeFontNavigationOverlayService.pushFusedGuidance(fused)
    }
}
