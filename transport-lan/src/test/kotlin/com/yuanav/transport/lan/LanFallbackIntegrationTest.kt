/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.transport.lan

import com.yuanav.protocol.SendResult
import com.yuanav.protocol.SessionKeys
import com.yuanav.protocol.ShareLinkPayload
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class LanFallbackIntegrationTest {

    @Test
    fun endToEndLanFallbackEcdhPairingAndEncryptedShareLinkTransfer() = runTest {
        assertTrue(LanFallbackInfo.IS_FALLBACK_NON_BLE)
        assertTrue(LanFallbackInfo.requiresLocalNetworkRuntimePermission(37))

        val authorizedKeys = ConcurrentHashMap<String, SessionKeys>()
        val receivedLatch = CountDownLatch(1)
        var receivedPayload: ShareLinkPayload? = null
        var headunitSas: String? = null

        val server = LanHeadunitFallbackServer(
            headunitDeviceId = "HU-TEST-01",
            headunitDisplayName = "Test Headunit",
            port = 0, // ephemeral localhost port
            resolveAuthorizedPeerKeys = { peerId -> authorizedKeys[peerId] },
            onPairingPending = { peerId, _, sas, keys ->
                headunitSas = sas
                authorizedKeys[peerId] = keys
            },
            onShareLinkReceived = { _, payload, isDup ->
                if (!isDup) {
                    receivedPayload = payload
                    receivedLatch.countDown()
                }
            },
            onStatus = {}
        )

        val boundPort = server.start()
        try {
            val client = LanMobileFallbackClient("MOB-TEST-01", "Pixel Test")
            val paired = client.pairOverLan("127.0.0.1", boundPort)
            assertNotNull(paired)
            val (huName, mobKeys) = paired!!
            assertEquals("Test Headunit", huName)
            assertEquals("SAS codes must match across ECDH handshake", headunitSas, mobKeys.sasCode)

            val rawShare = ShareLinkPayload(
                rawText = "台北 101\nhttps://maps.app.goo.gl/TestVerbatim",
                rawUrl = "https://maps.app.goo.gl/TestVerbatim",
                sentAtEpochMs = System.currentTimeMillis()
            )
            val sendRes = client.sendShareLinkOverLan("127.0.0.1", boundPort, mobKeys, rawShare)
            assertTrue("Expected encrypted ACK over LAN fallback, got $sendRes", sendRes is SendResult.Acked)
            assertTrue(receivedLatch.await(3, TimeUnit.SECONDS))
            assertEquals("Payload must arrive verbatim", rawShare, receivedPayload)
        } finally {
            server.stop()
        }
    }
}
