/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.fixtures

object LinkTestCorpus {
    const val SHARE_SHORT_TEXT_TW = "台北 101\nhttps://maps.app.goo.gl/Taipei101Demo"
    const val PLACE_EXACT_PIN_VS_VIEWPORT =
        "https://www.google.com/maps/place/%E5%8F%B0%E5%8C%97101/@25.0400000,121.5500000,14z/data=!4m6!3m5!1s0x3442abb6da9c9e1f:0x1206bcf082fd10a6!8m2!3d25.0339639!4d121.5644722!16zL20vMDF5XzU4"
    const val ROUTE_UNIVERSAL_API1 =
        "https://www.google.com/maps/dir/?api=1&origin=Taipei+Main+Station&destination=25.033964,121.564472&waypoints=SOGO+Zhongxiao|Sun+Yat-sen+Memorial+Hall&travelmode=driving"
    const val VIEWPORT_ONLY_AMBIGUOUS =
        "https://www.google.com/maps/@25.033964,121.564472,16z"
    const val COORD_QUERY_URL =
        "https://maps.google.com/?q=25.033964,121.564472"
    const val MALICIOUS_SSRF_LOCALHOST =
        "https://127.0.0.1/maps/place/secret"
    const val MALICIOUS_DOMAIN_SPOOF =
        "https://maps.google.com.evil.example/maps/place/spoof"
    const val MALICIOUS_HTTP_DOWNGRADE =
        "http://maps.app.goo.gl/abc123"
}
