/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.routefilter

data class ScreenRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    fun intersects(other: ScreenRect, padding: Float = 0f): Boolean =
        !(right + padding <= other.left ||
            left - padding >= other.right ||
            bottom + padding <= other.top ||
            top - padding >= other.bottom)
}

data class LabelCandidate(
    val id: String,
    val text: String,
    val anchorX: Float,
    val anchorY: Float,
    val width: Float,
    val height: Float,
    val priority: LabelPriority,
    val isPoi: Boolean,
    val deduplicationKey: String = text
) {
    fun boundingBox(): ScreenRect = ScreenRect(
        left = anchorX - width / 2f,
        top = anchorY - height / 2f,
        right = anchorX + width / 2f,
        bottom = anchorY + height / 2f
    )
}

data class PlacedLabel(
    val candidate: LabelCandidate,
    val box: ScreenRect
)

/**
 * Deterministic greedy priority-based 2D label collision solver.
 * Guarantees higher-priority navigation labels (current road > next turn > upcoming route >
 * ramps > 1-hop adjacent roads > along-route POIs) never overlap and suppresses duplicate road names.
 */
object LabelCollisionSolver {
    fun solve(
        candidates: List<LabelCandidate>,
        viewportWidth: Float,
        viewportHeight: Float,
        minPaddingPx: Float = 8f,
        edgeMarginPx: Float = 12f,
        maxLabels: Int = 18
    ): List<PlacedLabel> {
        val sorted = candidates.sortedWith(
            compareByDescending<LabelCandidate> { it.priority.weight }
                .thenBy { it.isPoi }
                .thenBy { it.id }
        )

        val placed = ArrayList<PlacedLabel>(minOf(candidates.size, maxLabels))
        val placedKeys = HashSet<String>()

        for (candidate in sorted) {
            if (placed.size >= maxLabels) break
            if (candidate.deduplicationKey in placedKeys) continue

            val box = candidate.boundingBox()
            if (box.left < edgeMarginPx ||
                box.top < edgeMarginPx ||
                box.right > viewportWidth - edgeMarginPx ||
                box.bottom > viewportHeight - edgeMarginPx
            ) {
                continue
            }

            val collides = placed.any { it.box.intersects(box, minPaddingPx) }
            if (!collides) {
                placed.add(PlacedLabel(candidate, box))
                placedKeys.add(candidate.deduplicationKey)
            }
        }
        return placed
    }
}
