/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.headunit

import android.os.SystemClock
import com.yuanav.backend.GoogleMapsNotificationParser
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

    /** Primary P0 Mode (v0.1.0-alpha.6): Native Google Maps split-screen + right-side large-text 1-3 turn panel */
    COMPANION_SPLIT_OR_ASSIST,

    /** Optional Experimental Mode: Local AA Self-Mode external interop bridge (Open Headunit + Channel 10) */
    ANDROID_AUTO_SELF_MODE,

    /** Isolated WebView Google Maps Preview (experimental backup, NOT turn-by-turn) */
    WEB_PREVIEW_EXPERIMENTAL,

    /** Dev-only synthetic Taipei simulation PoC (strictly user opt-in, permanent red banner) */
    SIMULATION_DEV_ONLY
}

/**
 * Process-scoped state holder, shared [NavigationCoordinator], and shared [NavigationGuidanceFusionEngine]
 * so changing per-app Language/Theme, resizing split-screen panes, rotating screens, or backgrounding into
 * Google Maps NEVER drops active session state, fused 1-3 turn guidance, arrival tracking, or pairing.
 */
object HeadunitSessionStateHolder {
    val coordinator = NavigationCoordinator()

    val fusionEngine = NavigationGuidanceFusionEngine(
        nowMonotonicMs = { SystemClock.elapsedRealtime() }
    )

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
    var latestCompanionGuidance: GoogleMapsNotificationParser.ParsedNotificationGuidance? = null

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
    var onFusedGuidanceChanged: ((FusedGuidanceState) -> Unit)? = null

    fun startNewSession(generation: Long) {
        fusionEngine.startNewSession("gen-$generation")
        latestFusedGuidance = fusionEngine.evaluate()
        latestAaTelemetry = null
        latestCompanionGuidance = null
        LargeFontNavigationOverlayService.pushFusedGuidance(latestFusedGuidance)
    }

    fun ingestGuidanceObservation(observation: GuidanceObservation): FusedGuidanceState {
        val fused = fusionEngine.ingest(observation)
        latestFusedGuidance = fused
        LargeFontNavigationOverlayService.pushFusedGuidance(fused)
        onFusedGuidanceChanged?.invoke(fused)
        return fused
    }

    fun evaluateFreshGuidance(): FusedGuidanceState {
        val fused = fusionEngine.evaluate()
        latestFusedGuidance = fused
        return fused
    }

    fun onDataSourceDisconnected(source: GuidanceSourceKind) {
        fusionEngine.onSourceDisconnectedOrRevoked(source)
        val fused = fusionEngine.evaluate()
        latestFusedGuidance = fused
        LargeFontNavigationOverlayService.pushFusedGuidance(fused)
        onFusedGuidanceChanged?.invoke(fused)
    }

    fun clearSessionTelemetry() {
        fusionEngine.clearAll()
        latestFusedGuidance = fusionEngine.evaluate()
        latestAaTelemetry = null
        latestCompanionGuidance = null
        LargeFontNavigationOverlayService.pushFusedGuidance(latestFusedGuidance)
        onFusedGuidanceChanged?.invoke(latestFusedGuidance!!)
    }

    fun resetToIdle() {
        displayMode = HeadunitDisplayMode.IDLE_STANDBY
        activeDestination = null
        activeWebPreviewUrl = null
        lastMapsLaunchOutcome = null
        fusionEngine.clearAll()
        latestFusedGuidance = fusionEngine.evaluate()
        latestAaTelemetry = null
        latestCompanionGuidance = null
        aaBridgeSessionState = "IDLE"
        userPausedSimulation = false
    }
}
