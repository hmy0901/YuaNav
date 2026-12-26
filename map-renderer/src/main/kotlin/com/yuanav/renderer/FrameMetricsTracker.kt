/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.renderer

data class RenderPerformanceStats(
    val fps: Float,
    val avgDrawMs: Float,
    val maxDrawMs: Float,
    val jankFrameCount: Int,
    val totalFrames: Long
)

/**
 * Lightweight circular telemetry buffer tracking real Canvas draw times & frame intervals.
 */
class FrameMetricsTracker(private val windowSize: Int = 60) {
    private val drawMsWindow = FloatArray(windowSize)
    private val frameDeltaMsWindow = FloatArray(windowSize)
    private var cursor = 0
    private var count = 0
    private var lastFrameStartNs = 0L
    private var jankCount = 0
    private var totalFrames = 0L

    fun recordFrame(frameStartNs: Long, drawDurationNs: Long) {
        val drawMs = drawDurationNs / 1_000_000f
        val deltaMs = if (lastFrameStartNs == 0L) 33.3f else ((frameStartNs - lastFrameStartNs) / 1_000_000f).coerceIn(1f, 1000f)
        lastFrameStartNs = frameStartNs

        drawMsWindow[cursor] = drawMs
        frameDeltaMsWindow[cursor] = deltaMs
        cursor = (cursor + 1) % windowSize
        if (count < windowSize) count++
        totalFrames++
        if (drawMs > 33.3f) jankCount++
    }

    fun snapshot(): RenderPerformanceStats {
        if (count == 0) return RenderPerformanceStats(0f, 0f, 0f, 0, 0L)
        var sumDraw = 0f
        var maxDraw = 0f
        var sumDelta = 0f
        for (i in 0 until count) {
            val d = drawMsWindow[i]
            sumDraw += d
            if (d > maxDraw) maxDraw = d
            sumDelta += frameDeltaMsWindow[i]
        }
        val avgDraw = sumDraw / count
        val avgDelta = (sumDelta / count).coerceAtLeast(1f)
        return RenderPerformanceStats(
            fps = 1000f / avgDelta,
            avgDrawMs = avgDraw,
            maxDrawMs = maxDraw,
            jankFrameCount = jankCount,
            totalFrames = totalFrames
        )
    }
}
