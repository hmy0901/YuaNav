/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.headunit

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.yuanav.backend.GoogleMapsAccessibilityParser
import com.yuanav.backend.GoogleMapsIntentHandoffProvider
import com.yuanav.navigation.GuidanceObservation
import com.yuanav.navigation.GuidanceSourceKind
import com.yuanav.ui.YuaNavAppearanceStore

/**
 * Optional, user-consented, strictly passive read-only AccessibilityService scoped EXCLUSIVELY
 * to extracting content from `com.google.android.apps.maps` application windows (v0.1.0-alpha.7).
 *
 * Hard Safety & Policy Guarantees:
 * - `isAccessibilityTool="false"`, `canPerformGestures="false"`, `packageNames="com.google.android.apps.maps"`.
 * - Double consent gate: performs ZERO inspection unless user explicitly accepted disclosure AND enabled it.
 * - Strictly passive read-only: NEVER calls `performAction()`, NEVER clicks, NEVER scrolls, NEVER opens menus.
 * - Captures [GuidanceSessionToken] and `event.windowId` BEFORE traversing nodes; matches `TYPE_APPLICATION`
 *   windows accurately by `event.windowId` first.
 * - Bounded traversal: caps total visited nodes (`getChild()` calls), max depth (stops fetching children at
 *   `MAX_DEPTH`), total collected characters, visibility checks, and scan wall-time budget.
 * - Coalescing trailing throttle: instead of permanently dropping the final reroute/arrival frame during the
 *   450ms cooldown window, schedules a single trailing scan after cooldown that re-verifies consent & session.
 */
class GoogleMapsAccessibilityDataSourceService : AccessibilityService() {

    companion object {
        private const val MIN_SCAN_INTERVAL_MS = 450L
        private const val MAX_VISITED_NODES = 240
        private const val MAX_SNAPSHOTS = 160
        private const val MAX_DEPTH = 16
        private const val MAX_TOTAL_TEXT_CHARS = 4096
        private const val MAX_SINGLE_TEXT_CHARS = 160
        private const val MAX_SCAN_DURATION_MS = 120L
        private const val UNDEFINED_WINDOW_ID = -1

        private val listenerLock = Any()
        private var listenerOwner: Any? = null

        @Volatile
        var isServiceConnected: Boolean = false

        @Volatile
        var onAccessibilityObservationWithSession: ((GuidanceSessionToken, GuidanceObservation) -> Unit)? = null

        @Volatile
        var onAccessibilityObservation: ((GuidanceObservation) -> Unit)? = null

        fun setObservationListener(
            owner: Any,
            listener: (GuidanceSessionToken, GuidanceObservation) -> Unit
        ) {
            synchronized(listenerLock) {
                listenerOwner = owner
                onAccessibilityObservationWithSession = listener
            }
        }

        fun clearObservationListener(owner: Any) {
            synchronized(listenerLock) {
                if (listenerOwner === owner) {
                    listenerOwner = null
                    onAccessibilityObservationWithSession = null
                }
            }
        }
    }

    private class TraversalBudget(
        val deadlineMonotonicMs: Long
    ) {
        var visitedNodes: Int = 0
        var totalChars: Int = 0

        fun exhausted(snapshotCount: Int): Boolean =
            visitedNodes >= MAX_VISITED_NODES ||
                snapshotCount >= MAX_SNAPSHOTS ||
                totalChars >= MAX_TOTAL_TEXT_CHARS ||
                SystemClock.elapsedRealtime() >= deadlineMonotonicMs
    }

    private lateinit var appearanceStore: YuaNavAppearanceStore
    private val mainHandler = Handler(Looper.getMainLooper())
    private var lastScanMonotonicMs: Long = 0L
    private var trailingScanScheduled: Boolean = false
    private var pendingEventWindowId: Int = UNDEFINED_WINDOW_ID
    private var pendingToken: GuidanceSessionToken? = null

    private val trailingScanRunnable = Runnable {
        trailingScanScheduled = false
        val targetWinId = pendingEventWindowId
        val capturedToken = pendingToken
        pendingEventWindowId = UNDEFINED_WINDOW_ID
        pendingToken = null
        if (!isServiceConnected || capturedToken == null) return@Runnable
        if (!hasConsentEnabled()) {
            HeadunitSessionStateHolder.onDataSourceDisconnected(GuidanceSourceKind.GOOGLE_MAPS_ACCESSIBILITY)
            return@Runnable
        }
        // Re-verify session token is still current and accepting before executing deferred scan
        val current = HeadunitSessionStateHolder.captureSessionToken()
        if (!current.accepting ||
            current.sessionId != capturedToken.sessionId ||
            current.telemetryEpoch != capturedToken.telemetryEpoch
        ) {
            return@Runnable
        }
        performWindowScan(targetWinId, current)
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        appearanceStore = YuaNavAppearanceStore(this)
        isServiceConnected = true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString() ?: return
        if (pkg != GoogleMapsIntentHandoffProvider.GOOGLE_MAPS_PACKAGE) return

        if (!hasConsentEnabled()) {
            cancelPendingTrailingScan()
            return
        }

        // P0-1: Capture session token AND event.windowId IMMEDIATELY when event arrives
        val capturedToken = HeadunitSessionStateHolder.captureSessionToken()
        if (!capturedToken.accepting) {
            cancelPendingTrailingScan()
            return
        }
        val eventWindowId = event.windowId

        val nowMono = SystemClock.elapsedRealtime()
        val elapsed = nowMono - lastScanMonotonicMs
        if (elapsed < MIN_SCAN_INTERVAL_MS) {
            // Coalesce latest window event and schedule ONE trailing scan after cooldown so final reroute/arrival is NEVER dropped
            pendingEventWindowId = eventWindowId
            pendingToken = capturedToken
            if (!trailingScanScheduled) {
                trailingScanScheduled = true
                val delayMs = (MIN_SCAN_INTERVAL_MS - elapsed).coerceAtLeast(32L)
                mainHandler.postDelayed(trailingScanRunnable, delayMs)
            }
            return
        }

        cancelPendingTrailingScan()
        performWindowScan(eventWindowId, capturedToken)
    }

    private fun hasConsentEnabled(): Boolean {
        if (!::appearanceStore.isInitialized) {
            appearanceStore = YuaNavAppearanceStore(this)
        }
        return appearanceStore.accessibilitySourceConsented && appearanceStore.accessibilitySourceEnabled
    }

    private fun cancelPendingTrailingScan() {
        mainHandler.removeCallbacks(trailingScanRunnable)
        trailingScanScheduled = false
        pendingEventWindowId = UNDEFINED_WINDOW_ID
        pendingToken = null
    }

    private fun performWindowScan(targetWindowId: Int, capturedToken: GuidanceSessionToken) {
        val scanStartMono = SystemClock.elapsedRealtime()
        val root = findMapsRootNode(targetWindowId) ?: return
        // Only consume cooldown quota when an eligible Maps root window was actually found
        lastScanMonotonicMs = scanStartMono
        try {
            val rootRect = Rect()
            root.getBoundsInScreen(rootRect)
            val winHeight = rootRect.height().takeIf { it > 0 } ?: resources.displayMetrics.heightPixels

            val snapshots = ArrayList<GoogleMapsAccessibilityParser.NodeTextSnapshot>(64)
            val budget = TraversalBudget(deadlineMonotonicMs = scanStartMono + MAX_SCAN_DURATION_MS)
            collectSnapshots(root, rootRect, 0, budget, snapshots)

            // Re-check that session did not switch while traversing the accessibility tree
            val currentAfterScan = HeadunitSessionStateHolder.captureSessionToken()
            if (!currentAfterScan.accepting ||
                currentAfterScan.sessionId != capturedToken.sessionId ||
                currentAfterScan.telemetryEpoch != capturedToken.telemetryEpoch
            ) {
                return
            }

            val obs = GoogleMapsAccessibilityParser.parseWindowNodes(
                nodes = snapshots,
                windowHeightPx = winHeight,
                sessionId = capturedToken.sessionId,
                observedMonotonicMs = scanStartMono,
                nowEpochMs = System.currentTimeMillis()
            ) ?: return

            HeadunitSessionStateHolder.ingestGuidanceObservation(obs, capturedToken = capturedToken)
            onAccessibilityObservationWithSession?.invoke(capturedToken, obs)
            onAccessibilityObservation?.invoke(obs)
        } finally {
            @Suppress("DEPRECATION")
            runCatching { root.recycle() }
        }
    }

    override fun onInterrupt() {
        cancelPendingTrailingScan()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        isServiceConnected = false
        cancelPendingTrailingScan()
        HeadunitSessionStateHolder.onDataSourceDisconnected(GuidanceSourceKind.GOOGLE_MAPS_ACCESSIBILITY)
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        isServiceConnected = false
        cancelPendingTrailingScan()
        HeadunitSessionStateHolder.onDataSourceDisconnected(GuidanceSourceKind.GOOGLE_MAPS_ACCESSIBILITY)
        super.onDestroy()
    }

    /**
     * Accurately selects the Google Maps `TYPE_APPLICATION` window matching `targetWindowId` first,
     * falling back to an application-layer Maps window only when exact windowId is unavailable.
     */
    private fun findMapsRootNode(targetWindowId: Int): AccessibilityNodeInfo? {
        var fallbackAppRoot: AccessibilityNodeInfo? = null
        try {
            val allWindows = windows
            if (allWindows != null) {
                for (w in allWindows) {
                    if (w.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
                    val root = w.root ?: continue
                    val isMaps = root.packageName?.toString() == GoogleMapsIntentHandoffProvider.GOOGLE_MAPS_PACKAGE
                    if (!isMaps) {
                        @Suppress("DEPRECATION")
                        runCatching { root.recycle() }
                        continue
                    }
                    if (targetWindowId != UNDEFINED_WINDOW_ID && w.id == targetWindowId) {
                        @Suppress("DEPRECATION")
                        fallbackAppRoot?.let { runCatching { it.recycle() } }
                        return root
                    }
                    if (fallbackAppRoot == null) {
                        fallbackAppRoot = root
                    } else {
                        @Suppress("DEPRECATION")
                        runCatching { root.recycle() }
                    }
                }
            }
        } catch (_: SecurityException) {
            // Accessibility window inspection revoked or unavailable
        } catch (_: IllegalStateException) {
            // Window list temporarily detached
        }

        if (fallbackAppRoot != null) {
            return fallbackAppRoot
        }

        val active = rootInActiveWindow ?: return null
        val activeMatchesPkg = active.packageName?.toString() == GoogleMapsIntentHandoffProvider.GOOGLE_MAPS_PACKAGE
        val activeMatchesWin = targetWindowId == UNDEFINED_WINDOW_ID ||
            active.windowId == targetWindowId
        return if (activeMatchesPkg && activeMatchesWin) {
            active
        } else {
            @Suppress("DEPRECATION")
            runCatching { active.recycle() }
            null
        }
    }

    private fun collectSnapshots(
        node: AccessibilityNodeInfo,
        rootRect: Rect,
        depth: Int,
        budget: TraversalBudget,
        out: MutableList<GoogleMapsAccessibilityParser.NodeTextSnapshot>
    ) {
        if (depth > MAX_DEPTH || budget.exhausted(out.size)) return
        budget.visitedNodes++

        if (!node.isVisibleToUser) return
        val nodePkg = node.packageName?.toString()
        if (nodePkg != null && nodePkg != GoogleMapsIntentHandoffProvider.GOOGLE_MAPS_PACKAGE) return

        val text = node.text?.toString()?.trim()?.take(MAX_SINGLE_TEXT_CHARS)?.takeIf { it.isNotEmpty() }
        val desc = node.contentDescription?.toString()?.trim()?.take(MAX_SINGLE_TEXT_CHARS)?.takeIf { it.isNotEmpty() }
        if (text != null || desc != null) {
            val r = Rect()
            node.getBoundsInScreen(r)
            // Keep nodes intersecting the Maps window bounds (or when bounds unavailable in tests)
            val intersects = rootRect.isEmpty || r.isEmpty || Rect.intersects(rootRect, r)
            if (intersects) {
                val addedChars = (text?.length ?: 0) + (desc?.length ?: 0)
                if (budget.totalChars + addedChars <= MAX_TOTAL_TEXT_CHARS) {
                    budget.totalChars += addedChars
                    out.add(
                        GoogleMapsAccessibilityParser.NodeTextSnapshot(
                            text = text,
                            contentDescription = desc,
                            viewIdResourceName = node.viewIdResourceName,
                            boundsTop = (r.top - rootRect.top).coerceAtLeast(0),
                            boundsBottom = (r.bottom - rootRect.top).coerceAtLeast(0),
                            boundsLeft = r.left,
                            boundsRight = r.right,
                            className = node.className?.toString()
                        )
                    )
                }
            }
        }

        // Stop fetching children immediately at MAX_DEPTH or when traversal budget is exhausted
        if (depth >= MAX_DEPTH || budget.exhausted(out.size)) return

        val count = node.childCount
        for (i in 0 until count) {
            if (budget.exhausted(out.size)) break
            val child = node.getChild(i) ?: continue
            try {
                collectSnapshots(child, rootRect, depth + 1, budget, out)
            } finally {
                @Suppress("DEPRECATION")
                runCatching { child.recycle() }
            }
        }
    }
}
