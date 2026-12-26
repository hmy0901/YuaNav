/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.renderer

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import com.yuanav.navigation.DayNightMode
import com.yuanav.navigation.GeoMath
import com.yuanav.navigation.GeoPoint
import com.yuanav.navigation.GpsStatus
import com.yuanav.navigation.InfoDensity
import com.yuanav.navigation.NavigationPreferences
import com.yuanav.navigation.NavigationSnapshot
import com.yuanav.navigation.RoadClass
import com.yuanav.navigation.TrafficLevel
import com.yuanav.routefilter.FilterMode
import com.yuanav.routefilter.LabelCandidate
import com.yuanav.routefilter.LabelCollisionSolver
import com.yuanav.routefilter.LabelPriority
import com.yuanav.routefilter.RoadVisibilityTier
import com.yuanav.routefilter.RouteAwareMapFilter
import com.yuanav.routefilter.RouteFilterResult
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/**
 * Native hardware-accelerated vector map Canvas View (zero WebView).
 *
 * Features:
 * - Painter's order rendering by elevation zLevel (underpass < surface < elevated bridge with casing)
 * - Route-aware topology filtering via RouteAwareMapFilter & 2D LabelCollisionSolver
 * - Speed-adaptive zoom & heading-up lower-third vehicle anchor
 * - Permanent "模擬導航" watermark when snapshot.isSimulated == true
 * - Non-removable attribution bar
 */
class YuaNavMapView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val routeFilter = RouteAwareMapFilter()
    val metricsTracker = FrameMetricsTracker()

    private var snapshot: NavigationSnapshot? = null
    private var preferences: NavigationPreferences = NavigationPreferences()
    private var cachedFilterResult: RouteFilterResult? = null
    private var palette: MapColorPalette = MapPalettes.NIGHT

    // User manual pan offset in screen pixels (resets on recenter)
    private var panOffsetX = 0f
    private var panOffsetY = 0f
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    var showDebugTelemetry: Boolean = false

    private val roadPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val casingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    }
    private val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val reusablePath = Path()
    private val reusableRect = RectF()
    private val density = resources.displayMetrics.density

    var lastFilterResult: RouteFilterResult? = null
        private set

    private var cachedFilterRouteId: String? = null
    private var cachedFilterSegIdx: Int = -1
    private var cachedFilterDensity: InfoDensity? = null

    fun updateState(newSnapshot: NavigationSnapshot, newPrefs: NavigationPreferences) {
        snapshot = newSnapshot
        preferences = newPrefs
        palette = resolvePalette(newPrefs.dayNightMode)
        val route = newSnapshot.activeRoute
        if (route == null) {
            cachedFilterResult = null
            cachedFilterRouteId = null
            cachedFilterSegIdx = -1
        } else if (route.routeId != cachedFilterRouteId ||
            newSnapshot.currentRouteSegmentIndex != cachedFilterSegIdx ||
            newPrefs.infoDensity != cachedFilterDensity
        ) {
            cachedFilterResult = routeFilter.filter(
                graph = route.roadGraph,
                activeRouteSegmentIds = route.routeSegmentIds,
                currentRouteSegmentIndex = newSnapshot.currentRouteSegmentIndex,
                activeRoutePolyline = route.fullPolyline,
                pois = route.pois,
                infoDensity = newPrefs.infoDensity
            )
            cachedFilterRouteId = route.routeId
            cachedFilterSegIdx = newSnapshot.currentRouteSegmentIndex
            cachedFilterDensity = newPrefs.infoDensity
        }
        lastFilterResult = cachedFilterResult
        invalidate()
    }

    fun recenter() {
        panOffsetX = 0f
        panOffsetY = 0f
        invalidate()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastTouchX = event.x
                lastTouchY = event.y
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                panOffsetX += (event.x - lastTouchX)
                panOffsetY += (event.y - lastTouchY)
                lastTouchX = event.x
                lastTouchY = event.y
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onDraw(canvas: Canvas) {
        val frameStartNs = System.nanoTime()
        super.onDraw(canvas)

        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        canvas.drawColor(palette.background)

        val snap = snapshot
        val filterResult = cachedFilterResult
        val origin = snap?.vehiclePosition
            ?: snap?.activeRoute?.fullPolyline?.firstOrNull()
            ?: GeoPoint(25.0416, 121.5450)

        // Speed-adaptive zoom: smoothly zooms out at expressway speeds (>18 m/s ~ 65 km/h)
        val effectiveZoom = computeEffectiveZoom(preferences.zoomLevel, snap?.speedMps, preferences.speedAdaptiveZoom)
        // Pixels per meter at this zoom level (tuned so zoom 16.5 ~ 0.95 px/m * density)
        val pxPerMeter = (0.45 * 2.0.pow((effectiveZoom - 15.5).toDouble()) * density).toFloat().coerceIn(0.08f, 6.0f)

        val headingDeg = snap?.headingDegrees ?: 0.0
        val headingRad = Math.toRadians(headingDeg)
        val cosH = cos(headingRad).toFloat()
        val sinH = sin(headingRad).toFloat()

        // Anchor vehicle in lower third for forward road visibility
        val anchorX = w * 0.5f + panOffsetX
        val anchorY = h * 0.68f + panOffsetY

        fun project(pt: GeoPoint): Pair<Float, Float> {
            val (eastM, northM) = GeoMath.toLocalMeters(origin, pt)
            val e = eastM.toFloat()
            val n = northM.toFloat()
            // Heading-up rotation: rotate world vector by -heading so heading points UP (-Y)
            val rx = e * cosH - n * sinH
            val ry = e * sinH + n * cosH
            return (anchorX + rx * pxPerMeter) to (anchorY - ry * pxPerMeter)
        }

        val labelCandidates = ArrayList<LabelCandidate>(32)

        if (filterResult != null) {
            // 1. Draw non-route road outlines in zLevel order (elevated roads get subtle casing)
            for (filtered in filterResult.roads) {
                if (filtered.tier == RoadVisibilityTier.ACTIVE_ROUTE) continue
                val seg = filtered.segment
                if (seg.geometry.size < 2) continue
                buildPath(seg.geometry, ::project)

                val baseWidth = when (seg.roadClass) {
                    RoadClass.EXPRESSWAY -> 9f * density
                    RoadClass.ARTERIAL -> 6.5f * density
                    RoadClass.RAMP -> 5f * density
                    else -> 4f * density
                }
                if (seg.zLevel > 0) {
                    casingPaint.color = palette.bridgeCasing
                    casingPaint.strokeWidth = baseWidth + 4f * density
                    canvas.drawPath(reusablePath, casingPaint)
                }
                roadPaint.color = if (filtered.tier == RoadVisibilityTier.DIRECTLY_ADJACENT_1HOP) {
                    palette.adjacentRoadOutline
                } else {
                    palette.backgroundRoadOutline
                }
                roadPaint.strokeWidth = baseWidth
                canvas.drawPath(reusablePath, roadPaint)

                val labelPrio = filtered.labelPriority
                if (filtered.showLabel && labelPrio != null) {
                    addRoadLabelCandidate(seg.id, seg.name, seg.geometry, labelPrio, ::project, labelCandidates)
                }
            }

            // 2. Draw active navigation route segments prominently with casing & traffic colors
            for (filtered in filterResult.roads) {
                if (filtered.tier != RoadVisibilityTier.ACTIVE_ROUTE) continue
                val seg = filtered.segment
                if (seg.geometry.size < 2) continue
                buildPath(seg.geometry, ::project)

                val routeWidth = 11.5f * density
                casingPaint.color = if (seg.zLevel > 0) palette.bridgeCasing else palette.activeRouteCasing
                casingPaint.strokeWidth = routeWidth + 5f * density
                canvas.drawPath(reusablePath, casingPaint)

                roadPaint.color = when (seg.trafficLevel) {
                    TrafficLevel.MODERATE -> palette.activeRouteModerate
                    TrafficLevel.HEAVY -> palette.activeRouteHeavy
                    TrafficLevel.CONGESTED -> palette.activeRouteCongested
                    else -> palette.activeRouteFreeFlow
                }
                roadPaint.strokeWidth = routeWidth
                canvas.drawPath(reusablePath, roadPaint)

                val labelPrio = filtered.labelPriority
                if (filtered.showLabel && labelPrio != null) {
                    addRoadLabelCandidate(seg.id, seg.name, seg.geometry, labelPrio, ::project, labelCandidates)
                }
            }

            // 3. Draw along-route POI dots and queue labels
            for (fPoi in filterResult.visiblePois) {
                val (px, py) = project(fPoi.poi.location)
                if (px in -20f..(w + 20f) && py in -20f..(h + 20f)) {
                    fillPaint.color = palette.poiLabelText
                    canvas.drawCircle(px, py, 5.5f * density, fillPaint)
                    val label = fPoi.poi.name
                    val ts = 11.5f * density * preferences.textScale.multiplier
                    textPaint.textSize = ts
                    val tw = textPaint.measureText(label) + 14f * density
                    val th = ts + 10f * density
                    labelCandidates.add(
                        LabelCandidate(
                            id = "poi_${fPoi.poi.id}",
                            text = label,
                            anchorX = px,
                            anchorY = py - th * 0.75f,
                            width = tw,
                            height = th,
                            priority = fPoi.labelPriority,
                            isPoi = true
                        )
                    )
                }
            }

            // 4. Solve 2D label collisions and render non-overlapping road & POI pills
            val placed = LabelCollisionSolver.solve(
                candidates = labelCandidates,
                viewportWidth = w,
                viewportHeight = h - 42f * density, // keep attribution strip unobstructed
                minPaddingPx = 6f * density,
                edgeMarginPx = 10f * density
            )
            for (item in placed) {
                val c = item.candidate
                val isRoute = c.priority.weight >= LabelPriority.UPCOMING_ROUTE_ROAD.weight
                badgeBgPaint.color = when {
                    c.isPoi -> palette.poiLabelBg
                    isRoute -> palette.routeLabelBg
                    else -> palette.adjacentLabelBg
                }
                reusableRect.set(item.box.left, item.box.top, item.box.right, item.box.bottom)
                canvas.drawRoundRect(reusableRect, 6f * density, 6f * density, badgeBgPaint)

                textPaint.color = when {
                    c.isPoi -> palette.poiLabelText
                    isRoute -> palette.routeLabelText
                    else -> palette.adjacentLabelText
                }
                textPaint.textSize = (if (isRoute) 13f else 11.5f) * density * preferences.textScale.multiplier
                textPaint.textAlign = Paint.Align.CENTER
                val textY = item.box.top + (item.box.bottom - item.box.top) / 2f -
                    (textPaint.descent() + textPaint.ascent()) / 2f
                canvas.drawText(c.text, c.anchorX, textY, textPaint)
            }
        } else {
            // Empty/unloaded vector grid state (e.g. Google Maps Handoff or Idle)
            textPaint.color = palette.attributionText
            textPaint.textSize = 16f * density * preferences.textScale.multiplier
            textPaint.textAlign = Paint.Align.CENTER
            val msg = snap?.statusBanner ?: "待命中：請由手機分享 Google Maps 連結或啟動模擬導航"
            canvas.drawText(msg, w * 0.5f, h * 0.48f, textPaint)
        }

        // 5. Draw Vehicle Marker & GPS accuracy halo
        val vehiclePos = snap?.vehiclePosition
        if (vehiclePos != null) {
            val (vx, vy) = project(vehiclePos)
            fillPaint.color = if (snap.gpsStatus is GpsStatus.Lost) palette.gpsLostHalo else palette.gpsHalo
            canvas.drawCircle(vx, vy, 22f * density, fillPaint)

            // Forward-pointing vehicle navigation chevron (points UP in heading-up mode)
            reusablePath.reset()
            val sz = 13f * density
            reusablePath.moveTo(vx, vy - sz)
            reusablePath.lineTo(vx + sz * 0.78f, vy + sz * 0.85f)
            reusablePath.lineTo(vx, vy + sz * 0.4f)
            reusablePath.lineTo(vx - sz * 0.78f, vy + sz * 0.85f)
            reusablePath.close()

            fillPaint.color = palette.vehicleFill
            canvas.drawPath(reusablePath, fillPaint)
            roadPaint.color = palette.vehicleStroke
            roadPaint.strokeWidth = 2.5f * density
            canvas.drawPath(reusablePath, roadPaint)
        }

        // 6. Mandatory PERMANENT "模擬導航" badge when simulated data is displayed
        if (snap?.isSimulated == true) {
            drawBadge(
                canvas = canvas,
                text = "模擬導航 • SIMULATED DATA",
                left = 12f * density,
                top = 12f * density,
                bgColor = Color.parseColor("#D9B91C1C"),
                textColor = Color.WHITE,
                textSizeSp = 12.5f
            )
        }

        // 7. Degraded topology badge if road graph lacks full topology
        if (filterResult != null && filterResult.mode == FilterMode.DEGRADED_CORRIDOR_ONLY) {
            drawBadge(
                canvas = canvas,
                text = "降級模式：缺少完整道路拓撲",
                left = 12f * density,
                top = if (snap?.isSimulated == true) 46f * density else 12f * density,
                bgColor = Color.parseColor("#D9B45309"),
                textColor = Color.WHITE,
                textSizeSp = 11.5f
            )
        }

        // 8. Optional FPS / filter stats pill (for real performance telemetry verification)
        if (showDebugTelemetry) {
            val stats = metricsTracker.snapshot()
            val suppressed = filterResult?.let {
                "隱藏路名:${it.suppressedRoadLabelsCount} 隱藏商家:${it.suppressedPoisCount}"
            } ?: ""
            val telemetry = String.format(
                "%.1f FPS | %.1fms | %s",
                stats.fps,
                stats.avgDrawMs,
                suppressed
            )
            drawBadge(
                canvas = canvas,
                text = telemetry,
                left = 12f * density,
                top = h - 68f * density,
                bgColor = Color.parseColor("#B3000000"),
                textColor = Color.parseColor("#86EFAC"),
                textSizeSp = 10.5f
            )
        }

        // 9. Mandatory non-removable map attribution strip (bottom-left)
        val attribution = snap?.attributionText ?: "YuaNav Native Vector Renderer"
        drawBadge(
            canvas = canvas,
            text = attribution,
            left = 10f * density,
            top = h - 34f * density,
            bgColor = palette.attributionBg,
            textColor = palette.attributionText,
            textSizeSp = 10.5f
        )

        metricsTracker.recordFrame(frameStartNs, System.nanoTime() - frameStartNs)
    }

    private fun addRoadLabelCandidate(
        segId: String,
        name: String,
        geometry: List<GeoPoint>,
        priority: LabelPriority,
        project: (GeoPoint) -> Pair<Float, Float>,
        out: MutableList<LabelCandidate>
    ) {
        if (name.isBlank() || geometry.isEmpty()) return
        val midPt = geometry[geometry.size / 2]
        val (mx, my) = project(midPt)
        val isRoute = priority.weight >= LabelPriority.UPCOMING_ROUTE_ROAD.weight
        val ts = (if (isRoute) 13f else 11.5f) * density * preferences.textScale.multiplier
        textPaint.textSize = ts
        val tw = textPaint.measureText(name) + 16f * density
        val th = ts + 10f * density
        out.add(
            LabelCandidate(
                id = "road_$segId",
                text = name,
                anchorX = mx,
                anchorY = my,
                width = tw,
                height = th,
                priority = priority,
                isPoi = false,
                deduplicationKey = name
            )
        )
    }

    private fun buildPath(geometry: List<GeoPoint>, project: (GeoPoint) -> Pair<Float, Float>) {
        reusablePath.reset()
        geometry.forEachIndexed { idx, pt ->
            val (x, y) = project(pt)
            if (idx == 0) reusablePath.moveTo(x, y) else reusablePath.lineTo(x, y)
        }
    }

    private fun drawBadge(
        canvas: Canvas,
        text: String,
        left: Float,
        top: Float,
        bgColor: Int,
        textColor: Int,
        textSizeSp: Float
    ) {
        textPaint.textSize = textSizeSp * density
        textPaint.textAlign = Paint.Align.LEFT
        val padH = 9f * density
        val padV = 5f * density
        val tw = textPaint.measureText(text)
        val th = textPaint.descent() - textPaint.ascent()
        reusableRect.set(left, top, left + tw + padH * 2f, top + th + padV * 2f)
        badgeBgPaint.color = bgColor
        canvas.drawRoundRect(reusableRect, 6f * density, 6f * density, badgeBgPaint)
        textPaint.color = textColor
        canvas.drawText(text, left + padH, top + padV - textPaint.ascent(), textPaint)
    }

    private fun computeEffectiveZoom(baseZoom: Float, speedMps: Double?, adaptive: Boolean): Float {
        if (!adaptive || speedMps == null) return baseZoom.coerceIn(13.0f, 19.0f)
        val speedKmh = speedMps * 3.6
        val adjustment = when {
            speedKmh >= 80.0 -> -1.1f
            speedKmh >= 55.0 -> -0.6f
            speedKmh <= 20.0 -> 0.4f
            else -> 0f
        }
        return (baseZoom + adjustment).coerceIn(13.0f, 19.0f)
    }

    private fun resolvePalette(mode: DayNightMode): MapColorPalette = when (mode) {
        DayNightMode.DAY -> MapPalettes.DAY
        DayNightMode.NIGHT -> MapPalettes.NIGHT
        DayNightMode.AUTO -> {
            val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
            if (hour in 6..17) MapPalettes.DAY else MapPalettes.NIGHT
        }
    }
}
