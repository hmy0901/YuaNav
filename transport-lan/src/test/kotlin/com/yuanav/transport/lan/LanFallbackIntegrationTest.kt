/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.transport.lan

import com.yuanav.protocol.SendResult
import com.yuanav.protocol.ShareLinkPayload
import com.yuanav.protocol.TrustedPeerCredential
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class LanFallbackIntegrationTest {

    @Test
    fun endToEndLanV2FirstPairOnceThenMultipleSilentEncryptedTransfers() = runTest {
        assertTrue(LanFallbackInfo.IS_FALLBACK_NON_BLE)
        assertTrue(LanFallbackInfo.requiresLocalNetworkRuntimePermission(37))

        val trustedStore = ConcurrentHashMap<String, TrustedPeerCredential>()
        val received = mutableListOf<ShareLinkPayload>()
        var latch = CountDownLatch(1)
        var headunitSas: String? = null

        val server = LanHeadunitFallbackServer(
            headunitIdentityId = "YN-HU-LAN-01",
            headunitDisplayName = "Test Headunit",
            port = 0,
            lookupTrustedPeer = { mobId -> trustedStore[mobId] },
            onPairingPending = { _, _, sas, _, decide ->
                headunitSas = sas
                decide(true)
            },
            onShareLinkReceived = { _, payload, isDup ->
                if (!isDup) {
                    received.add(payload)
                    latch.countDown()
                }
            },
            onStatus = {},
            onPairingCommitted = { mobId, mobName, masterKey ->
                trustedStore[mobId] = TrustedPeerCredential(mobId, mobName, masterKey)
                true
            }
        )

        val boundPort = server.start()
        try {
            val client = LanMobileFallbackClient("YN-MOB-LAN-01", "Galaxy S25 Ultra")
            val pair = client.startFirstPairOverLan("127.0.0.1", boundPort)
            assertNotNull(pair)
            assertEquals("Test Headunit", pair!!.headunitDisplayName)
            assertEquals("SAS codes must match on first LAN pairing", headunitSas, pair.sasCode)
            assertTrue("Atomic PAIR_COMMIT_ACK must succeed", pair.confirmAndCommit())

            val huCred = TrustedPeerCredential(pair.headunitIdentityId, pair.headunitDisplayName, pair.masterPairKey)

            // 3 consecutive silent reconnects & encrypted transfers WITHOUT re-pairing
            for (i in 1..3) {
                latch = CountDownLatch(1)
                val payload = ShareLinkPayload(
                    rawText = "台北 101 #$i\nhttps://maps.app.goo.gl/LanVerbatim$i",
                    rawUrl = "https://maps.app.goo.gl/LanVerbatim$i",
                    sentAtEpochMs = System.currentTimeMillis()
                )
                val sendRes = client.sendShareLinkOverLan("127.0.0.1", boundPort, huCred, payload)
                assertTrue("Transfer #$i expected Acked, got $sendRes", sendRes is SendResult.Acked)
                assertTrue(latch.await(3, TimeUnit.SECONDS))
                assertEquals(payload, received.last())
            }
            assertEquals(3, received.size)

            // Unpaired attacker must fail closed
            val attacker = LanMobileFallbackClient("YN-MOB-EVIL", "Evil")
            val evilRes = attacker.sendShareLinkOverLan(
                "127.0.0.1",
                boundPort,
                huCred,
                ShareLinkPayload("evil", "https://maps.app.goo.gl/evil", System.currentTimeMillis())
            )
            assertTrue("Unpaired peer must be rejected", evilRes is SendResult.Failed)
        } finally {
            server.stop()
        }
    }

    @Test
    fun failedTrustPersistenceRejectsPairCommit() = runTest {
        val savedCredentials = ConcurrentHashMap<String, TrustedPeerCredential>()
        val server = LanHeadunitFallbackServer(
            headunitIdentityId = "hu-storage-failure",
            headunitDisplayName = "Car",
            port = 0,
            lookupTrustedPeer = { savedCredentials[it] },
            onPairingPending = { _, _, _, _, decide -> decide(true) },
            onShareLinkReceived = { _, _, _ -> },
            onStatus = {},
            onPairingCommitted = { _, _, _ -> false }
        )
        val port = server.start()
        try {
            val client = LanMobileFallbackClient("mobile-storage-failure", "Phone")
            val pair = client.startFirstPairOverLan("127.0.0.1", port)!!
            assertFalse("A failed trust write must not receive PAIR_COMMIT_ACK", pair.confirmAndCommit())
            assertTrue(savedCredentials.isEmpty())
        } finally {
            server.stop()
        }
    }
}
