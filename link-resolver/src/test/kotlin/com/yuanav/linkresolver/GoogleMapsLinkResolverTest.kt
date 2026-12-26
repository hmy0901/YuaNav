/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.linkresolver

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GoogleMapsLinkResolverTest {

    @Test
    fun resolvesShortUrlAndDistinguishesExactPinFromViewportCenter() = runTest {
        val longUrl =
            "https://www.google.com/maps/place/%E5%8F%B0%E5%8C%97101/@25.0400000,121.5500000,14z/data=!4m6!3m5!1s0x3442abb6da9c9e1f:0x1206bcf082fd10a6!8m2!3d25.0339639!4d121.5644722"
        val mockHttp = object : HttpRedirectClient {
            override suspend fun probeRedirect(url: String): RedirectStep =
                if (url.contains("maps.app.goo.gl")) RedirectStep.Redirect(longUrl, 302)
                else RedirectStep.FinalResponse(200)
        }

        val resolver = GoogleMapsLinkResolver(mockHttp)
        val result = resolver.resolve("台北 101\nhttps://maps.app.goo.gl/Taipei101Demo")

        assertTrue("Expected Resolved, got $result", result is LinkResolutionResult.Resolved)
        val resolved = result as LinkResolutionResult.Resolved
        assertEquals(ResolutionConfidence.EXACT_PIN, resolved.confidence)
        assertEquals(1, resolved.redirectCount)
        assertEquals("台北 101", resolved.destination.label)

        // Pin MUST be !3d!4d, NEVER @25.0400,121.5500!
        val pin = resolved.destination.pinCoordinate!!
        assertEquals(25.0339639, pin.lat, 1e-6)
        assertEquals(121.5644722, pin.lng, 1e-6)

        val viewport = resolved.destination.viewportHint!!
        assertEquals(25.0400000, viewport.lat, 1e-6)
        assertEquals(121.5500000, viewport.lng, 1e-6)
    }

    @Test
    fun viewportOnlyUrlNeverGuessesDestinationAndRequestsConfirmation() = runTest {
        val resolver = GoogleMapsLinkResolver(object : HttpRedirectClient {
            override suspend fun probeRedirect(url: String) = RedirectStep.FinalResponse(200)
        })
        val result = resolver.resolve("https://www.google.com/maps/@25.033964,121.564472,16z")

        assertTrue("Viewport-only link must require confirmation, got $result", result is LinkResolutionResult.NeedsConfirmation)
        val confirm = result as LinkResolutionResult.NeedsConfirmation
        assertNull("Must NEVER copy viewport center into pinCoordinate", confirm.destination?.pinCoordinate)
        assertNotNull(confirm.destination?.viewportHint)
        assertEquals("https://www.google.com/maps/@25.033964,121.564472,16z", confirm.fallbackOpenInGoogleMapsUrl)
    }

    @Test
    fun parsesUniversalRouteShareWithWaypointsAndTravelMode() = runTest {
        val resolver = GoogleMapsLinkResolver(object : HttpRedirectClient {
            override suspend fun probeRedirect(url: String) = RedirectStep.FinalResponse(200)
        })
        val url = "https://www.google.com/maps/dir/?api=1&origin=Taipei+Station&destination=25.033964,121.564472&waypoints=SOGO|SYS+Memorial&travelmode=driving"
        val result = resolver.resolve(url)

        assertTrue(result is LinkResolutionResult.Resolved)
        val r = result as LinkResolutionResult.Resolved
        assertTrue(r.destination.isRouteShare)
        assertEquals(TravelMode.DRIVING, r.destination.travelMode)
        assertEquals("Taipei Station", r.destination.origin)
        assertEquals(listOf("SOGO", "SYS Memorial"), r.destination.waypoints)
        assertEquals(25.033964, r.destination.pinCoordinate!!.lat, 1e-6)
    }

    @Test
    fun securityValidatorBlocksSsrfDomainSpoofHttpAndRedirectLoops() = runTest {
        val resolver = GoogleMapsLinkResolver(object : HttpRedirectClient {
            override suspend fun probeRedirect(url: String) =
                RedirectStep.Redirect("https://maps.app.goo.gl/loop", 302)
        })

        // 1. SSRF loopback & private IP
        assertTrue(resolver.resolve("https://127.0.0.1/maps/place/x") is LinkResolutionResult.RejectedSecurity)
        assertTrue(resolver.resolve("https://192.168.1.1/maps/place/x") is LinkResolutionResult.RejectedSecurity)
        assertTrue(resolver.resolve("https://localhost/maps/place/x") is LinkResolutionResult.RejectedSecurity)

        // 2. Domain spoofing & non-HTTPS downgrade
        assertTrue(resolver.resolve("https://maps.google.com.evil.example/maps/place/x") is LinkResolutionResult.RejectedSecurity)
        assertTrue(resolver.resolve("http://maps.app.goo.gl/abc") is LinkResolutionResult.RejectedSecurity)
        assertTrue(resolver.resolve("https://user:pass@www.google.com/maps/place/x") is LinkResolutionResult.RejectedSecurity)

        // 3. Redirect loop limit (>5)
        assertTrue(resolver.resolve("https://maps.app.goo.gl/start") is LinkResolutionResult.RejectedSecurity)

        // 4. Oversized input (>8192)
        assertTrue(resolver.resolve("a".repeat(9_000)) is LinkResolutionResult.RejectedSecurity)
    }

    @Test
    fun networkFailureOnShortUrlFallsBackSafelyWithoutGuessing() = runTest {
        val resolver = GoogleMapsLinkResolver(object : HttpRedirectClient {
            override suspend fun probeRedirect(url: String) = RedirectStep.NetworkError("timeout")
        })
        val result = resolver.resolve("台北 101\nhttps://maps.app.goo.gl/offline123")
        assertTrue(result is LinkResolutionResult.NeedsConfirmation)
        val confirm = result as LinkResolutionResult.NeedsConfirmation
        assertNull(confirm.destination?.pinCoordinate)
        assertEquals("https://maps.app.goo.gl/offline123", confirm.fallbackOpenInGoogleMapsUrl)
    }
}
