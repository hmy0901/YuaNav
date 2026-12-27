/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.headunit

import com.yuanav.backend.GoogleMapsNotificationParser
import com.yuanav.backend.HeadunitEnvironmentPolicy
import com.yuanav.backend.OpenHeadunitNavContract
import com.yuanav.linkresolver.ResolvedDestination

enum class HeadunitDisplayMode {
    /** Clean automotive cockpit standby — NEVER auto-starts simulated navigation */
    IDLE_STANDBY,

    /** Route D: Local AA Self-Mode external interop bridge (Open Headunit + Channel 10 telemetry) */
    ANDROID_AUTO_SELF_MODE,

    /** Route F1: Same-Screen Companion (original Google Maps split-screen / handoff / overlay backup) */
    COMPANION_SPLIT_OR_ASSIST,

    /** Isolated WebView Google Maps Preview (experimental backup, NOT turn-by-turn) */
    WEB_PREVIEW_EXPERIMENTAL,

    /** Dev-only synthetic Taipei simulation PoC (strictly user opt-in, permanent red banner) */
    SIMULATION_DEV_ONLY
}

/**
 * Process-scoped state holder so changing per-app Language or Theme (Activity recreation)
 * NEVER interrupts an active destination, AA Self-Mode telemetry, companion guidance, or simulation.
 */
object HeadunitSessionStateHolder {
    @Volatile
    var displayMode: HeadunitDisplayMode = HeadunitDisplayMode.IDLE_STANDBY

    @Volatile
    var activeDestination: ResolvedDestination? = null

    @Volatile
    var activeWebPreviewUrl: String? = null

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
    var lanFallbackActive: Boolean = false

    @Volatile
    var userPausedSimulation: Boolean = false

    @Volatile
    var overlayActive: Boolean = false

    fun resetToIdle() {
        displayMode = HeadunitDisplayMode.IDLE_STANDBY
        activeDestination = null
        activeWebPreviewUrl = null
        latestAaTelemetry = null
        aaBridgeSessionState = "IDLE"
        userPausedSimulation = false
    }
}
