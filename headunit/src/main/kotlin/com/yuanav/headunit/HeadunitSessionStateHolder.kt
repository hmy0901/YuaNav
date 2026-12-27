/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.headunit

import com.yuanav.backend.GoogleMapsNotificationParser
import com.yuanav.linkresolver.ResolvedDestination

enum class HeadunitDisplayMode {
    /** Clean idle standby dashboard — NEVER auto-starts simulated navigation */
    IDLE_STANDBY,

    /** A3/A4 Same-Screen Companion: original Google Maps split-screen or foreground + large-font card */
    COMPANION_SPLIT_OR_ASSIST,

    /** B1/B2/B3 Isolated WebView Google Maps Preview (honestly labeled: preview, NOT turn-by-turn) */
    WEB_PREVIEW_EXPERIMENTAL,

    /** Dev-only synthetic Taipei simulation PoC (strictly user opt-in, permanent red banner) */
    SIMULATION_DEV_ONLY
}

/**
 * Process-scoped state holder so changing per-app Language or Theme (Activity recreation)
 * NEVER interrupts an active destination, companion guidance, web preview URL, or simulation mode.
 */
object HeadunitSessionStateHolder {
    @Volatile
    var displayMode: HeadunitDisplayMode = HeadunitDisplayMode.IDLE_STANDBY

    @Volatile
    var activeDestination: ResolvedDestination? = null

    @Volatile
    var activeWebPreviewUrl: String? = null

    @Volatile
    var latestCompanionGuidance: GoogleMapsNotificationParser.ParsedNotificationGuidance? = null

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
        userPausedSimulation = false
    }
}
