/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.headunit

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.Rect
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.yuanav.backend.GoogleMapsAccessibilityParser
import com.yuanav.backend.GoogleMapsIntentHandoffProvider
import com.yuanav.navigation.GuidanceSourceKind
import com.yuanav.ui.YuaNavAppearanceStore

/**
 * Optional, user-consented, strictly passive read-only AccessibilityService scoped EXCLUSIVELY
 * to `com.google.android.apps.maps` navigation windows (Section 4.2).
 *
 * Hard Safety & Policy Guarantees:
 * - `isAccessibilityTool="false"`, `canPerformGestures="false"`, `packageNames="com.google.android.apps.maps"`.
 * - Double consent gate: performs ZERO inspection unless user explicitly accepted disclosure AND enabled it.
 * - Strictly passive read-only: NEVER calls `performAction()`, NEVER clicks, NEVER scrolls, NEVER opens menus.
 * - Throttled (min 450ms between scans) and node-bounded (max 160 nodes / depth 16) to keep CPU & battery tiny.
 * - On disconnect, revoke, or disable: cleanly clears only the accessibility source so Notification fallback continues.
 */
class GoogleMapsAccessibilityDataSourceService : AccessibilityService() {

    companion object {
        private const val MIN_SCAN_INTERVAL_MS = 450L
        private const val MAX_NODES = 160
        private const val MAX_DEPTH = 16

        @Volatile
        var isServiceConnected: Boolean = false

        @Volatile
        var onAccessibilityObservation: ((com.yuanav.navigation.GuidanceObservation) -> Unit)? = null
    }

    private lateinit var appearanceStore: YuaNavAppearanceStore
    private var lastScanMonotonicMs: Long = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        appearanceStore = YuaNavAppearanceStore(this)
        isServiceConnected = true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString() ?: return
        if (pkg != GoogleMapsIntentHandoffProvider.GOOGLE_MAPS_PACKAGE) return

        // Double consent gate: user must have accepted prominent disclosure AND enabled this optional source
        if (!::appearanceStore.isInitialized) {
            appearanceStore = YuaNavAppearanceStore(this)
        }
        if (!appearanceStore.accessibilitySourceConsented || !appearanceStore.accessibilitySourceEnabled) {
            return
        }

        val nowMono = SystemClock.elapsedRealtime()
        if ((nowMono - lastScanMonotonicMs) < MIN_SCAN_INTERVAL_MS) return
        lastScanMonotonicMs = nowMono

        val root = findMapsRootNode() ?: return
        try {
            val rootRect = Rect()
            root.getBoundsInScreen(rootRect)
            val winHeight = rootRect.height().takeIf { it > 0 } ?: resources.displayMetrics.heightPixels

            val snapshots = ArrayList<GoogleMapsAccessibilityParser.NodeTextSnapshot>(64)
            collectSnapshots(root, rootRect.top, 0, snapshots)

            val sessionId = HeadunitSessionStateHolder.fusionEngine.activeSessionId()
            val obs = GoogleMapsAccessibilityParser.parseWindowNodes(
                nodes = snapshots,
                windowHeightPx = winHeight,
                sessionId = sessionId,
                observedMonotonicMs = nowMono,
                nowEpochMs = System.currentTimeMillis()
            ) ?: return

            HeadunitSessionStateHolder.ingestGuidanceObservation(obs)
            onAccessibilityObservation?.invoke(obs)
        } finally {
            @Suppress("DEPRECATION")
            runCatching { root.recycle() }
        }
    }

    override fun onInterrupt() {
        // Passive read-only service; no gestures or speech to interrupt.
    }

    override fun onUnbind(intent: Intent?): Boolean {
        isServiceConnected = false
        HeadunitSessionStateHolder.onDataSourceDisconnected(GuidanceSourceKind.GOOGLE_MAPS_ACCESSIBILITY)
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        isServiceConnected = false
        HeadunitSessionStateHolder.onDataSourceDisconnected(GuidanceSourceKind.GOOGLE_MAPS_ACCESSIBILITY)
        super.onDestroy()
    }

    private fun findMapsRootNode(): AccessibilityNodeInfo? {
        // In split-screen multi-window, Google Maps may be in a non-focused adjacent window!
        // Retrieve strictly the Google Maps application window from `windows` if available.
        try {
            val allWindows = windows
            if (allWindows != null) {
                for (w in allWindows) {
                    val root = w.root ?: continue
                    if (root.packageName?.toString() == GoogleMapsIntentHandoffProvider.GOOGLE_MAPS_PACKAGE) {
                        return root
                    }
                    @Suppress("DEPRECATION")
                    runCatching { root.recycle() }
                }
            }
        } catch (_: Throwable) {
        }
        val active = rootInActiveWindow ?: return null
        return if (active.packageName?.toString() == GoogleMapsIntentHandoffProvider.GOOGLE_MAPS_PACKAGE) {
            active
        } else {
            @Suppress("DEPRECATION")
            runCatching { active.recycle() }
            null
        }
    }

    private fun collectSnapshots(
        node: AccessibilityNodeInfo,
        windowTopOffset: Int,
        depth: Int,
        out: MutableList<GoogleMapsAccessibilityParser.NodeTextSnapshot>
    ) {
        if (depth > MAX_DEPTH || out.size >= MAX_NODES) return

        val text = node.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }
        val desc = node.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }
        if (text != null || desc != null) {
            val r = Rect()
            node.getBoundsInScreen(r)
            out.add(
                GoogleMapsAccessibilityParser.NodeTextSnapshot(
                    text = text,
                    contentDescription = desc,
                    viewIdResourceName = node.viewIdResourceName,
                    boundsTop = (r.top - windowTopOffset).coerceAtLeast(0),
                    boundsBottom = (r.bottom - windowTopOffset).coerceAtLeast(0),
                    boundsLeft = r.left,
                    boundsRight = r.right,
                    className = node.className?.toString()
                )
            )
        }

        val count = node.childCount
        for (i in 0 until count) {
            if (out.size >= MAX_NODES) break
            val child = node.getChild(i) ?: continue
            try {
                collectSnapshots(child, windowTopOffset, depth + 1, out)
            } finally {
                @Suppress("DEPRECATION")
                runCatching { child.recycle() }
            }
        }
    }
}
