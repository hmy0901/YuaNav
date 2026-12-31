/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.headunit

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View
import androidx.annotation.StringRes
import com.yuanav.navigation.ManeuverType

/** Square-spined, chamfered maneuvers on a centered 48-unit grid. */
class ManeuverArrowView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var maneuver: ManeuverType = ManeuverType.UNKNOWN
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    var arrowColor: Int = context.getColor(R.color.hu_text)
        set(value) {
            field = value
            spine.color = value
            fill.color = value
            invalidate()
        }

    private val spine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = arrowColor
        style = Paint.Style.STROKE
        strokeWidth = 6f
        strokeCap = Paint.Cap.BUTT
        strokeJoin = Paint.Join.MITER
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = arrowColor }
    private val path = Path()
    private val head = Path().apply {
        moveTo(0f, 0f)
        lineTo(-11f, 13f)
        lineTo(11f, 13f)
        close()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (maneuver == ManeuverType.UNKNOWN || width == 0 || height == 0) return

        val size = minOf(width, height).toFloat()
        canvas.save()
        canvas.translate((width - size) / 2f, (height - size) / 2f)
        canvas.scale(size / 48f, size / 48f)
        if (maneuver in rightHandManeuvers) {
            canvas.translate(48f, 0f)
            canvas.scale(-1f, 1f)
        }

        path.rewind()
        when (maneuver) {
            ManeuverType.STRAIGHT, ManeuverType.MERGE -> {
                path.moveTo(24f, 44f)
                path.lineTo(24f, 15f)
                if (maneuver == ManeuverType.MERGE) {
                    path.moveTo(8f, 41f)
                    path.lineTo(24f, 25f)
                    path.lineTo(40f, 41f)
                }
                drawArrow(canvas, 24f, 3f, 0f)
            }
            ManeuverType.LEFT, ManeuverType.RIGHT -> {
                path.moveTo(33f, 44f)
                path.lineTo(33f, 29f)
                path.lineTo(27f, 23f)
                path.lineTo(15f, 23f)
                drawArrow(canvas, 3f, 23f, -90f)
            }
            ManeuverType.SLIGHT_LEFT, ManeuverType.SLIGHT_RIGHT -> {
                path.moveTo(33f, 44f)
                path.lineTo(33f, 30f)
                path.lineTo(15f, 12f)
                drawArrow(canvas, 7f, 4f, -45f)
            }
            ManeuverType.SHARP_LEFT, ManeuverType.SHARP_RIGHT -> {
                path.moveTo(37f, 44f)
                path.lineTo(37f, 15f)
                path.lineTo(32f, 10f)
                path.lineTo(25f, 10f)
                path.lineTo(15f, 20f)
                drawArrow(canvas, 6f, 29f, -135f)
            }
            ManeuverType.U_TURN_LEFT, ManeuverType.U_TURN_RIGHT -> {
                path.moveTo(36f, 44f)
                path.lineTo(36f, 17f)
                path.lineTo(29f, 10f)
                path.lineTo(19f, 10f)
                path.lineTo(12f, 17f)
                path.lineTo(12f, 31f)
                drawArrow(canvas, 12f, 43f, 180f)
            }
            ManeuverType.RAMP_LEFT, ManeuverType.RAMP_RIGHT -> {
                path.moveTo(34f, 44f)
                path.lineTo(34f, 32f)
                path.lineTo(13f, 11f)
                path.moveTo(34f, 32f)
                path.lineTo(34f, 13f)
                drawArrow(canvas, 5f, 3f, -45f)
            }
            ManeuverType.ROUNDABOUT -> {
                path.moveTo(24f, 46f)
                path.lineTo(24f, 36f)
                path.lineTo(14f, 36f)
                path.lineTo(8f, 30f)
                path.lineTo(8f, 18f)
                path.lineTo(15f, 11f)
                path.lineTo(29f, 11f)
                path.lineTo(37f, 19f)
                path.lineTo(37f, 25f)
                drawArrow(canvas, 37f, 37f, 180f)
            }
            ManeuverType.ARRIVE -> {
                path.moveTo(24f, 43f)
                path.lineTo(11f, 29f)
                path.lineTo(11f, 13f)
                path.lineTo(18f, 6f)
                path.lineTo(30f, 6f)
                path.lineTo(37f, 13f)
                path.lineTo(37f, 29f)
                path.close()
                canvas.drawPath(path, spine)
                canvas.drawRect(20f, 16f, 28f, 24f, fill)
            }
            ManeuverType.UNKNOWN -> Unit
        }
        canvas.restore()
    }

    private fun drawArrow(canvas: Canvas, tipX: Float, tipY: Float, rotation: Float) {
        canvas.drawPath(path, spine)
        canvas.save()
        canvas.translate(tipX, tipY)
        canvas.rotate(rotation)
        canvas.drawPath(head, fill)
        canvas.restore()
    }

    private companion object {
        val rightHandManeuvers = setOf(
            ManeuverType.RIGHT, ManeuverType.SLIGHT_RIGHT, ManeuverType.SHARP_RIGHT,
            ManeuverType.U_TURN_RIGHT, ManeuverType.RAMP_RIGHT
        )
    }
}

@StringRes
internal fun ManeuverType.directionLabel(): Int? = when (this) {
    ManeuverType.STRAIGHT -> R.string.guidance_straight
    ManeuverType.LEFT -> R.string.guidance_left
    ManeuverType.RIGHT -> R.string.guidance_right
    ManeuverType.SLIGHT_LEFT -> R.string.guidance_slight_left
    ManeuverType.SLIGHT_RIGHT -> R.string.guidance_slight_right
    ManeuverType.SHARP_LEFT -> R.string.guidance_sharp_left
    ManeuverType.SHARP_RIGHT -> R.string.guidance_sharp_right
    ManeuverType.U_TURN_LEFT -> R.string.guidance_u_turn_left
    ManeuverType.U_TURN_RIGHT -> R.string.guidance_u_turn_right
    ManeuverType.RAMP_LEFT -> R.string.guidance_ramp_left
    ManeuverType.RAMP_RIGHT -> R.string.guidance_ramp_right
    ManeuverType.MERGE -> R.string.guidance_merge
    ManeuverType.ROUNDABOUT -> R.string.guidance_roundabout
    ManeuverType.ARRIVE -> R.string.guidance_arrived
    ManeuverType.UNKNOWN -> null
}

internal fun ManeuverType.displayDirection(context: Context, roundaboutExitNumber: Int? = null): String? {
    val direction = directionLabel()?.let(context::getString) ?: return null
    if (this != ManeuverType.ROUNDABOUT || roundaboutExitNumber == null || roundaboutExitNumber <= 0) {
        return direction
    }
    return context.getString(R.string.guidance_step_with_direction,
        direction, context.getString(R.string.guidance_roundabout_exit, roundaboutExitNumber))
}
