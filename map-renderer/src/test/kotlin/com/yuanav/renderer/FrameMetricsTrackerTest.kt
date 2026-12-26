/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.renderer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameMetricsTrackerTest {
    @Test
    fun tracksRollingFpsDrawTimeAndJankFramesAccurately() {
        val tracker = FrameMetricsTracker(windowSize = 10)
        var tNs = 1_000_000_000L
        repeat(10) { i ->
            val drawNs = if (i == 9) 40_000_000L else 5_000_000L // 1 jank frame (>33.3ms)
            tracker.recordFrame(tNs, drawNs)
            tNs += 33_333_333L // ~30 FPS cadence
        }
        val stats = tracker.snapshot()
        assertEquals(10L, stats.totalFrames)
        assertEquals(1, stats.jankFrameCount)
        assertTrue("Expected ~30 FPS, got ${stats.fps}", stats.fps in 25f..35f)
        assertTrue("Expected avg draw ~8.5ms, got ${stats.avgDrawMs}", stats.avgDrawMs in 7f..10f)
        assertTrue("Expected max draw ~40ms, got ${stats.maxDrawMs}", stats.maxDrawMs in 39f..41f)
    }
}
