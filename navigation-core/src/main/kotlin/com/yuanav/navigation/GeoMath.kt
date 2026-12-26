/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.navigation

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

object GeoMath {
    private const val EARTH_RADIUS_M = 6_371_000.0
    private const val METERS_PER_DEG_LAT = 111_320.0

    fun distanceMeters(a: GeoPoint, b: GeoPoint): Double {
        val dLat = Math.toRadians(b.lat - a.lat)
        val dLng = Math.toRadians(b.lng - a.lng)
        val lat1 = Math.toRadians(a.lat)
        val lat2 = Math.toRadians(b.lat)
        val sinDLat = sin(dLat / 2.0)
        val sinDLng = sin(dLng / 2.0)
        val h = sinDLat * sinDLat + cos(lat1) * cos(lat2) * sinDLng * sinDLng
        val c = 2.0 * atan2(sqrt(h), sqrt((1.0 - h).coerceAtLeast(0.0)))
        return EARTH_RADIUS_M * c
    }

    fun bearingDegrees(from: GeoPoint, to: GeoPoint): Double {
        val lat1 = Math.toRadians(from.lat)
        val lat2 = Math.toRadians(to.lat)
        val dLng = Math.toRadians(to.lng - from.lng)
        val y = sin(dLng) * cos(lat2)
        val x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(dLng)
        val deg = Math.toDegrees(atan2(y, x))
        return (deg + 360.0) % 360.0
    }

    /**
     * Projects [point] into local East/North meters relative to [origin].
     */
    fun toLocalMeters(origin: GeoPoint, point: GeoPoint): Pair<Double, Double> {
        val cosLat = cos(Math.toRadians(origin.lat))
        val eastM = (point.lng - origin.lng) * METERS_PER_DEG_LAT * cosLat
        val northM = (point.lat - origin.lat) * METERS_PER_DEG_LAT
        return eastM to northM
    }

    fun polylineLengthMeters(points: List<GeoPoint>): Double {
        if (points.size < 2) return 0.0
        var sum = 0.0
        for (i in 0 until points.lastIndex) {
            sum += distanceMeters(points[i], points[i + 1])
        }
        return sum
    }

    data class PolylineProjection(
        val closestPoint: GeoPoint,
        val crossTrackDistanceMeters: Double,
        val distanceAlongMeters: Double,
        val segmentIndex: Int
    )

    fun projectOntoPolyline(point: GeoPoint, polyline: List<GeoPoint>): PolylineProjection {
        if (polyline.isEmpty()) {
            return PolylineProjection(point, Double.MAX_VALUE, 0.0, 0)
        }
        if (polyline.size == 1) {
            return PolylineProjection(polyline[0], distanceMeters(point, polyline[0]), 0.0, 0)
        }
        var bestDist = Double.MAX_VALUE
        var bestPoint = polyline[0]
        var bestAlong = 0.0
        var bestIdx = 0
        var cumulative = 0.0

        for (i in 0 until polyline.lastIndex) {
            val a = polyline[i]
            val b = polyline[i + 1]
            val segLen = distanceMeters(a, b)
            val (bx, by) = toLocalMeters(a, b)
            val (px, py) = toLocalMeters(a, point)
            val lenSq = bx * bx + by * by
            val t = if (lenSq < 1e-6) 0.0 else ((px * bx + py * by) / lenSq).coerceIn(0.0, 1.0)
            val projX = bx * t
            val projY = by * t
            val d = hypot(px - projX, py - projY)
            if (d < bestDist) {
                bestDist = d
                bestPoint = GeoPoint(a.lat + (b.lat - a.lat) * t, a.lng + (b.lng - a.lng) * t)
                bestAlong = cumulative + segLen * t
                bestIdx = i
            }
            cumulative += segLen
        }

        return PolylineProjection(
            closestPoint = bestPoint,
            crossTrackDistanceMeters = bestDist,
            distanceAlongMeters = bestAlong,
            segmentIndex = bestIdx
        )
    }
}
