/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.navigation.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GoogleMapsWebSecurityPolicyTest {

    @Test
    fun allowsOnlyOfficialHttpsGoogleMapsOriginsAndBlocksUntrustedOrCleartext() {
        assertEquals(
            WebNavigationDecision.ALLOW_IN_WEBVIEW,
            GoogleMapsWebSecurityPolicy.evaluateTopLevelNavigation(
                "https://www.google.com/maps/dir/?api=1&destination=Taipei+101&travelmode=driving"
            )
        )
        assertEquals(
            WebNavigationDecision.ALLOW_IN_WEBVIEW,
            GoogleMapsWebSecurityPolicy.evaluateTopLevelNavigation("https://maps.google.com/?q=25.0339,121.5644")
        )
        assertEquals(
            WebNavigationDecision.ALLOW_IN_WEBVIEW,
            GoogleMapsWebSecurityPolicy.evaluateTopLevelNavigation("https://maps.app.goo.gl/abc123")
        )
        assertEquals(
            WebNavigationDecision.ALLOW_IN_WEBVIEW,
            GoogleMapsWebSecurityPolicy.evaluateTopLevelNavigation("https://www.google.com.tw/maps/dir/Taipei+101")
        )
        assertEquals(
            WebNavigationDecision.ALLOW_IN_WEBVIEW,
            GoogleMapsWebSecurityPolicy.evaluateTopLevelNavigation("https://consent.google.com/m?continue=https://www.google.com/maps")
        )

        // Cleartext HTTP, file://, content://, javascript:, lookalike domains MUST be blocked
        assertEquals(
            WebNavigationDecision.BLOCK_UNTRUSTED,
            GoogleMapsWebSecurityPolicy.evaluateTopLevelNavigation("http://www.google.com/maps/")
        )
        assertEquals(
            WebNavigationDecision.BLOCK_UNTRUSTED,
            GoogleMapsWebSecurityPolicy.evaluateTopLevelNavigation("file:///etc/passwd")
        )
        assertEquals(
            WebNavigationDecision.BLOCK_UNTRUSTED,
            GoogleMapsWebSecurityPolicy.evaluateTopLevelNavigation("content://com.android.contacts/data")
        )
        assertEquals(
            WebNavigationDecision.BLOCK_UNTRUSTED,
            GoogleMapsWebSecurityPolicy.evaluateTopLevelNavigation("javascript:alert(1)")
        )
        assertEquals(
            WebNavigationDecision.BLOCK_UNTRUSTED,
            GoogleMapsWebSecurityPolicy.evaluateTopLevelNavigation("https://www.google.com.evil.example/maps/")
        )
        assertEquals(
            WebNavigationDecision.BLOCK_UNTRUSTED,
            GoogleMapsWebSecurityPolicy.evaluateTopLevelNavigation("https://www.google.com/search?q=other")
        )
    }

    @Test
    fun detectsExternalAppJumpSchemesExplicitlyInsteadOfSilentFailure() {
        assertEquals(
            WebNavigationDecision.EXTERNAL_APP_JUMP_ATTEMPT,
            GoogleMapsWebSecurityPolicy.evaluateTopLevelNavigation("intent://maps.google.com/#Intent;package=com.google.android.apps.maps;end")
        )
        assertEquals(
            WebNavigationDecision.EXTERNAL_APP_JUMP_ATTEMPT,
            GoogleMapsWebSecurityPolicy.evaluateTopLevelNavigation("google.navigation:q=25.0339,121.5644")
        )
        assertEquals(
            WebNavigationDecision.EXTERNAL_APP_JUMP_ATTEMPT,
            GoogleMapsWebSecurityPolicy.evaluateTopLevelNavigation("geo:25.0339,121.5644")
        )
    }

    @Test
    fun geolocationOriginIsScopedStrictlyToOfficialGoogleMapsHttps() {
        assertTrue(GoogleMapsWebSecurityPolicy.isTrustedGeolocationOrigin("https://www.google.com"))
        assertTrue(GoogleMapsWebSecurityPolicy.isTrustedGeolocationOrigin("https://maps.google.com/"))
        assertFalse(GoogleMapsWebSecurityPolicy.isTrustedGeolocationOrigin("http://www.google.com"))
        assertFalse(GoogleMapsWebSecurityPolicy.isTrustedGeolocationOrigin("https://evil.example"))
        assertFalse(GoogleMapsWebSecurityPolicy.isTrustedGeolocationOrigin(null))
    }

    @Test
    fun buildsOfficialDirectionsUrlWithLanguageAndClampsTextZoomPresets() {
        val spec = GoogleMapsWebSecurityPolicy.buildDirectionsUrl(
            destinationQuery = "台北101",
            originLatLng = 25.0478 to 121.5170,
            appLanguageTag = "zh-TW"
        )
        assertTrue(spec.url.startsWith("https://www.google.com/maps/dir/?api=1"))
        assertTrue(spec.url.contains("travelmode=driving"))
        assertTrue(spec.url.contains("dir_action=navigate"))
        assertTrue(spec.url.contains("hl=zh-TW"))
        assertEquals("zh-TW", spec.appliedLanguageTag)

        assertEquals(100, GoogleMapsWebSecurityPolicy.clampWebTextZoom(90))
        assertEquals(125, GoogleMapsWebSecurityPolicy.clampWebTextZoom(125))
        assertEquals(150, GoogleMapsWebSecurityPolicy.clampWebTextZoom(180))
    }
}
