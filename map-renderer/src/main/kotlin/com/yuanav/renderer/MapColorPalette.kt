/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.renderer

import android.graphics.Color

data class MapColorPalette(
    val background: Int,
    val backgroundRoadOutline: Int,
    val adjacentRoadOutline: Int,
    val bridgeCasing: Int,
    val activeRouteCasing: Int,
    val activeRouteFreeFlow: Int,
    val activeRouteModerate: Int,
    val activeRouteHeavy: Int,
    val activeRouteCongested: Int,
    val vehicleFill: Int,
    val vehicleStroke: Int,
    val gpsHalo: Int,
    val gpsLostHalo: Int,
    val routeLabelBg: Int,
    val routeLabelText: Int,
    val adjacentLabelBg: Int,
    val adjacentLabelText: Int,
    val poiLabelBg: Int,
    val poiLabelText: Int,
    val attributionBg: Int,
    val attributionText: Int
)

object MapPalettes {
    val NIGHT = MapColorPalette(
        background = Color.parseColor("#0F1722"),
        backgroundRoadOutline = Color.parseColor("#253447"),
        adjacentRoadOutline = Color.parseColor("#3B526E"),
        bridgeCasing = Color.parseColor("#080D14"),
        activeRouteCasing = Color.parseColor("#0B3B5E"),
        activeRouteFreeFlow = Color.parseColor("#25C6FF"),
        activeRouteModerate = Color.parseColor("#FFB703"),
        activeRouteHeavy = Color.parseColor("#FB5607"),
        activeRouteCongested = Color.parseColor("#E63946"),
        vehicleFill = Color.parseColor("#FFFFFF"),
        vehicleStroke = Color.parseColor("#00A8E8"),
        gpsHalo = Color.parseColor("#4425C6FF"),
        gpsLostHalo = Color.parseColor("#66E63946"),
        routeLabelBg = Color.parseColor("#E6102A43"),
        routeLabelText = Color.parseColor("#FFFFFF"),
        adjacentLabelBg = Color.parseColor("#CC1D2D3E"),
        adjacentLabelText = Color.parseColor("#D8E6F3"),
        poiLabelBg = Color.parseColor("#D92B213A"),
        poiLabelText = Color.parseColor("#FFD166"),
        attributionBg = Color.parseColor("#B30B111A"),
        attributionText = Color.parseColor("#CBD5E1")
    )

    val DAY = MapColorPalette(
        background = Color.parseColor("#EEF2F6"),
        backgroundRoadOutline = Color.parseColor("#CBD5E1"),
        adjacentRoadOutline = Color.parseColor("#94A3B8"),
        bridgeCasing = Color.parseColor("#64748B"),
        activeRouteCasing = Color.parseColor("#034078"),
        activeRouteFreeFlow = Color.parseColor("#0284C7"),
        activeRouteModerate = Color.parseColor("#D97706"),
        activeRouteHeavy = Color.parseColor("#EA580C"),
        activeRouteCongested = Color.parseColor("#DC2626"),
        vehicleFill = Color.parseColor("#0F172A"),
        vehicleStroke = Color.parseColor("#0284C7"),
        gpsHalo = Color.parseColor("#330284C7"),
        gpsLostHalo = Color.parseColor("#55DC2626"),
        routeLabelBg = Color.parseColor("#F00F172A"),
        routeLabelText = Color.parseColor("#FFFFFF"),
        adjacentLabelBg = Color.parseColor("#E8FFFFFF"),
        adjacentLabelText = Color.parseColor("#1E293B"),
        poiLabelBg = Color.parseColor("#F0FFFBEB"),
        poiLabelText = Color.parseColor("#92400E"),
        attributionBg = Color.parseColor("#CCFFFFFF"),
        attributionText = Color.parseColor("#334155")
    )
}
