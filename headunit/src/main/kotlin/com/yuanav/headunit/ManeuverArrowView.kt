/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.headunit

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View
import com.yuanav.navigation.ManeuverType

/**
 * High-contrast native vector maneuver arrow drawn directly on Canvas.
 */
class ManeuverArrowView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var maneuver: ManeuverType = ManeuverType.UNKNOWN
        set(value) {
            field = value
            invalidate()
        }

    var arrowColor: Int = Color.parseColor("#38BDF8")
        set(value) {
            field = value
            paint.color = value
            fillPaint.color = value
            invalidate()
        }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = arrowColor
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = arrowColor
        style = Paint.Style.FILL
    }
    private val path = Path()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val s = minOf(w, h)
        val cx = w * 0.5f
        val cy = h * 0.5f
        paint.strokeWidth = (s * 0.13f).coerceAtLeast(4f)
        path.reset()

        when (maneuver) {
            ManeuverType.STRAIGHT, ManeuverType.MERGE -> {
                path.moveTo(cx, h * 0.85f)
                path.lineTo(cx, h * 0.22f)
                canvas.drawPath(path, paint)
                drawHead(canvas, cx, h * 0.14f, 0f, s * 0.24f)
            }
            ManeuverType.LEFT -> {
                path.moveTo(w * 0.65f, h * 0.85f)
                path.lineTo(w * 0.65f, h * 0.42f)
                path.lineTo(w * 0.26f, h * 0.42f)
                canvas.drawPath(path, paint)
                drawHead(canvas, w * 0.16f, h * 0.42f, -90f, s * 0.22f)
            }
            ManeuverType.RIGHT -> {
                path.moveTo(w * 0.35f, h * 0.85f)
                path.lineTo(w * 0.35f, h * 0.42f)
                path.lineTo(w * 0.74f, h * 0.42f)
                canvas.drawPath(path, paint)
                drawHead(canvas, w * 0.84f, h * 0.42f, 90f, s * 0.22f)
            }
            ManeuverType.SLIGHT_LEFT, ManeuverType.RAMP_LEFT -> {
                path.moveTo(w * 0.62f, h * 0.85f)
                path.lineTo(w * 0.62f, h * 0.52f)
                path.lineTo(w * 0.30f, h * 0.24f)
                canvas.drawPath(path, paint)
                drawHead(canvas, w * 0.24f, h * 0.19f, -45f, s * 0.22f)
            }
            ManeuverType.SLIGHT_RIGHT, ManeuverType.RAMP_RIGHT -> {
                path.moveTo(w * 0.38f, h * 0.85f)
                path.lineTo(w * 0.38f, h * 0.52f)
                path.lineTo(w * 0.70f, h * 0.24f)
                canvas.drawPath(path, paint)
                drawHead(canvas, w * 0.76f, h * 0.19f, 45f, s * 0.22f)
            }
            ManeuverType.SHARP_LEFT -> {
                path.moveTo(w * 0.68f, h * 0.82f)
                path.lineTo(w * 0.68f, h * 0.30f)
                path.lineTo(w * 0.28f, h * 0.60f)
                canvas.drawPath(path, paint)
                drawHead(canvas, w * 0.22f, h * 0.65f, -135f, s * 0.21f)
            }
            ManeuverType.SHARP_RIGHT -> {
                path.moveTo(w * 0.32f, h * 0.82f)
                path.lineTo(w * 0.32f, h * 0.30f)
                path.lineTo(w * 0.72f, h * 0.60f)
                canvas.drawPath(path, paint)
                drawHead(canvas, w * 0.78f, h * 0.65f, 135f, s * 0.21f)
            }
            ManeuverType.U_TURN_LEFT, ManeuverType.U_TURN_RIGHT -> {
                path.moveTo(w * 0.70f, h * 0.84f)
                path.lineTo(w * 0.70f, h * 0.36f)
                path.quadTo(w * 0.70f, h * 0.18f, w * 0.50f, h * 0.18f)
                path.quadTo(w * 0.30f, h * 0.18f, w * 0.30f, h * 0.36f)
                path.lineTo(w * 0.30f, h * 0.66f)
                canvas.drawPath(path, paint)
                drawHead(canvas, w * 0.30f, h * 0.76f, 180f, s * 0.21f)
            }
            ManeuverType.ROUNDABOUT -> {
                canvas.drawCircle(cx, cy, s * 0.24f, paint)
                drawHead(canvas, cx, h * 0.15f, 0f, s * 0.18f)
            }
            ManeuverType.ARRIVE -> {
                canvas.drawCircle(cx, cy * 0.85f, s * 0.22f, fillPaint)
                path.moveTo(cx, cy * 0.85f + s * 0.22f)
                path.lineTo(cx, h * 0.86f)
                canvas.drawPath(path, paint)
            }
            ManeuverType.UNKNOWN -> {
                canvas.drawCircle(cx, cy, s * 0.16f, paint)
            }
        }
    }

    private fun drawHead(canvas: Canvas, tipX: Float, tipY: Float, rotationDeg: Float, size: Float) {
        canvas.save()
        canvas.translate(tipX, tipY)
        canvas.rotate(rotationDeg)
        val tri = Path().apply {
            moveTo(0f, 0f)
            lineTo(-size * 0.65f, size)
            lineTo(size * 0.65f, size)
            close()
        }
        canvas.drawPath(tri, fillPaint)
        canvas.restore()
    }
}
