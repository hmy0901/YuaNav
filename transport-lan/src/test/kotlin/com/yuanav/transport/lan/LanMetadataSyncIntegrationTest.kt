/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.transport.lan

import com.yuanav.protocol.AckPayload
import com.yuanav.protocol.PeerCapabilities
import com.yuanav.protocol.PeerMetadataPayload
import com.yuanav.protocol.SendResult
import com.yuanav.protocol.SessionAuthTrailingExtension
import com.yuanav.protocol.ShareLinkPayload
import com.yuanav.protocol.TrustedPeerCredential
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class LanMetadataSyncIntegrationTest {
    @Test
    fun silentLanSessionSyncsRevisionsWithoutChangingPairingKey() = runTest {
        val savedCredentials = ConcurrentHashMap<String, TrustedPeerCredential>()
        val savedMetadata = ConcurrentHashMap<String, PeerMetadataPayload>()
        val received = CountDownLatch(1)
        val metadataReceived = CountDownLatch(2)
        val phoneProfile = SessionAuthTrailingExtension(PeerCapabilities.LOCAL_MASK, 2, 200, "Phone Renamed")
        val headunitProfile = SessionAuthTrailingExtension(PeerCapabilities.LOCAL_MASK, 3, 300, "Car Renamed")
        val server = LanHeadunitFallbackServer(
            headunitIdentityId = "hu-test",
            headunitDisplayName = "Car",
            port = 0,
            lookupTrustedPeer = { savedCredentials[it] },
            onPairingPending = { _, _, _, _, decide -> decide(true) },
            onShareLinkReceived = { _, _, duplicate -> if (!duplicate) received.countDown() },
            onStatus = {},
            localDisplayNameProvider = { headunitProfile.displayName },
            localMetadataProvider = { headunitProfile },
            onPeerMetadata = { peerId, metadata ->
                if (peerId != "mob-test") AckPayload.STATUS_METADATA_UNAUTHORIZED
                else {
                    savedMetadata[peerId] = metadata
                    metadataReceived.countDown()
                    AckPayload.STATUS_OK
                }
            },
            onPairingCommitted = { peerId, peerName, key ->
                savedCredentials[peerId] = TrustedPeerCredential(peerId, peerName, key)
                true
            }
        )
        val port = server.start()
        try {
            val clientMetadata = ConcurrentHashMap<String, PeerMetadataPayload>()
            val client = LanMobileFallbackClient(
                "mob-test",
                "Phone",
                localDisplayNameProvider = { phoneProfile.displayName },
                localMetadataProvider = { phoneProfile },
                onPeerMetadata = { peerId, metadata ->
                    if (peerId != "hu-test") AckPayload.STATUS_METADATA_UNAUTHORIZED
                    else {
                        clientMetadata[peerId] = metadata
                        metadataReceived.countDown()
                        AckPayload.STATUS_OK
                    }
                }
            )
            val pair = client.startFirstPairOverLan("127.0.0.1", port)!!
            assertFalse("Trust must not be stored before PAIR_COMMIT is verified", savedCredentials.containsKey("mob-test"))
            assertTrue(pair.confirmAndCommit())
            assertTrue(savedCredentials.containsKey("mob-test"))
            val keyBeforeReconnect = pair.masterPairKey.copyOf()
            val result = client.sendShareLinkOverLan(
                "127.0.0.1",
                port,
                TrustedPeerCredential(pair.headunitIdentityId, "Car", pair.masterPairKey),
                ShareLinkPayload("destination", null, System.currentTimeMillis())
            )
            assertTrue("Share must complete independently of metadata negotiation: $result", result is SendResult.Acked)
            assertTrue(received.await(3, TimeUnit.SECONDS))
            assertTrue("Both sides should apply authenticated metadata", metadataReceived.await(4, TimeUnit.SECONDS))

            assertEquals(keyBeforeReconnect.toList(), pair.masterPairKey.toList())
            assertEquals("Phone Renamed", savedMetadata["mob-test"]?.displayName)
            assertEquals("Car Renamed", clientMetadata["hu-test"]?.displayName)
        } finally {
            server.stop()
        }
    }
}
