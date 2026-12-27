/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.protocol

/**
 * Bounded, expiring, deduplicated pending-share queue for temporarily unreachable headunits (P0-B).
 * Prevents stale destinations from accidentally launching navigation much later.
 */
data class PendingShareItem(
    val queueId: Long,
    val targetPeerIdentityId: String,
    val payload: ShareLinkPayload,
    val enqueuedAtEpochMs: Long,
    val expiresAtEpochMs: Long,
    val attempts: Int = 0
)

class BoundedPendingShareQueue(
    private val maxItems: Int = 5,
    private val ttlMs: Long = 10 * 60_000L, // 10 minutes max validity
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    private val items = ArrayDeque<PendingShareItem>()
    private var nextId = 1L

    @Synchronized
    fun enqueue(targetPeerIdentityId: String, payload: ShareLinkPayload): PendingShareItem {
        val now = clockMs()
        purgeExpiredLocked(now)

        // Deduplicate identical rawText/rawUrl targeting same headunit within active queue
        val existing = items.firstOrNull {
            it.targetPeerIdentityId == targetPeerIdentityId &&
                it.payload.rawText == payload.rawText &&
                it.payload.rawUrl == payload.rawUrl
        }
        if (existing != null) return existing

        while (items.size >= maxItems) {
            items.removeFirst()
        }
        val item = PendingShareItem(
            queueId = nextId++,
            targetPeerIdentityId = targetPeerIdentityId,
            payload = payload,
            enqueuedAtEpochMs = now,
            expiresAtEpochMs = now + ttlMs
        )
        items.addLast(item)
        return item
    }

    @Synchronized
    fun activeItems(): List<PendingShareItem> {
        purgeExpiredLocked(clockMs())
        return items.toList()
    }

    @Synchronized
    fun remove(queueId: Long): Boolean = items.removeAll { it.queueId == queueId }

    @Synchronized
    fun clear() {
        items.clear()
    }

    @Synchronized
    fun markAttempt(queueId: Long): PendingShareItem? {
        purgeExpiredLocked(clockMs())
        val idx = items.indexOfFirst { it.queueId == queueId }
        if (idx < 0) return null
        val updated = items[idx].copy(attempts = items[idx].attempts + 1)
        items[idx] = updated
        return updated
    }

    private fun purgeExpiredLocked(now: Long) {
        items.removeAll { now >= it.expiresAtEpochMs }
    }
}
