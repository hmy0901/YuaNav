/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.protocol

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression & security test suite for Wire Protocol v2 permanent pairing & silent reconnection
 * (Covers acceptance items T02, T03, T04, T05).
 */
class PermanentPairingAndReconnectTest {

    @Test
    fun firstTimePairOnceThenTenConsecutiveReconnectsAndSharesWithZeroSas() = runTest {
        val mobId = "YN-MOB-s25u-001"
        val huId = "YN-HU-tabs9-001"

        // Persistent stores surviving app restart, kill, BLE RPA rotation, and reboot
        val huTrustStore = LinkedHashMap<String, TrustedPeerCredential>()
        val mobTrustStore = LinkedHashMap<String, TrustedPeerCredential>()

        // 1. FIRST-TIME PAIRING (SAS confirmed ONCE + atomic PAIR_COMMIT / PAIR_COMMIT_ACK)
        val mobAuth1 = MobilePairingAndAuthClient(mobId, "Galaxy S25 Ultra")
        val huAuth1 = HeadunitPairingAndAuthServer(huId, "Galaxy Tab S9") { huTrustStore[it] }

        val pendingMob = mobAuth1.startFirstTimePairing(100L)
        val pendingHu = huAuth1.handleFirstPairInit(pendingMob.initEnvelope)
        val computedMob = mobAuth1.processFirstPairResponse(pendingMob, pendingHu.respEnvelope)

        assertEquals(
            "Both devices must display identical 6-digit SAS on first pairing",
            pendingHu.material.initialSessionKeys.sasCode,
            computedMob.material.initialSessionKeys.sasCode
        )

        val (huOk, ackEnv) = huAuth1.verifyAndAckPairCommit(pendingHu, computedMob.commitEnvelope, userApprovedSas = true)
        assertTrue("Headunit must accept valid PAIR_COMMIT", huOk)
        assertTrue("Mobile must verify PAIR_COMMIT_ACK", mobAuth1.verifyPairCommitAck(computedMob, ackEnv))

        // Persist ONLY long-term application-layer identity & masterPairKey (NO BLE MAC!)
        huTrustStore[mobId] = TrustedPeerCredential(mobId, "Galaxy S25 Ultra", pendingHu.material.masterPairKey)
        mobTrustStore[huId] = TrustedPeerCredential(huId, "Galaxy Tab S9", computedMob.material.masterPairKey)

        // 2. TEN CONSECUTIVE FULL RECONNECTS + SHARE DELIVERIES (simulating app restart & BLE RPA rotation)
        val seenSessionKeys = HashSet<String>()
        val deliveredUrls = mutableListOf<String>()

        for (i in 1..10) {
            // Fresh client/server instances every iteration (proves full restart & RPA-independence)
            val mobClient = MobilePairingAndAuthClient(mobId, "Galaxy S25 Ultra")
            val huServer = HeadunitPairingAndAuthServer(huId, "Galaxy Tab S9") { huTrustStore[it] }

            val pendingSilent = mobClient.startSilentReconnectAuth(mobTrustStore[huId]!!, 1000L + i)
            val (huPendingAuth, respEnv) = huServer.handleSilentAuthInit(pendingSilent.initEnvelope)
            assertNotNull("Iteration $i: trusted mobile must pass silent init auth", huPendingAuth)

            val (mobOutcome, confirmEnv) = mobClient.finishSilentReconnectAuth(pendingSilent, respEnv)
            assertTrue("Iteration $i: mobile must authenticate headunit silently", mobOutcome is SessionAuthOutcome.Authenticated)
            assertNotNull(confirmEnv)

            val huOutcome = huServer.verifySilentAuthConfirm(huPendingAuth!!, confirmEnv!!)
            assertTrue("Iteration $i: headunit must verify mobile confirm", huOutcome is SessionAuthOutcome.Authenticated)

            val mobKeys = (mobOutcome as SessionAuthOutcome.Authenticated).freshSessionKeys
            val huKeys = (huOutcome as SessionAuthOutcome.Authenticated).freshSessionKeys
            assertEquals("Both sides must derive identical fresh session keys", mobKeys, huKeys)

            // Forward secrecy & AEAD nonce uniqueness: EVERY reconnect MUST yield unique keys!
            val keyFingerprint = ProtocolCrypto.bytesToHex(mobKeys.mobileToHeadunitKey)
            assertTrue("Session key must be unique per reconnect (iteration $i)", seenSessionKeys.add(keyFingerprint))

            // Transmit verbatim ShareLinkPayload over 20-byte BLE MTU chunks and confirm encrypted ACK
            lateinit var mobCh: ReliableEncryptedChannel
            lateinit var huCh: ReliableEncryptedChannel
            var receivedThisTurn = 0

            huCh = ReliableEncryptedChannel(
                role = SessionRole.HEADUNIT,
                sessionKeys = huKeys,
                maxTransportFrameBytes = { 20 },
                sendRawChunk = { chunk -> mobCh.onRawChunkReceived(chunk) }
            )
            mobCh = ReliableEncryptedChannel(
                role = SessionRole.MOBILE,
                sessionKeys = mobKeys,
                maxTransportFrameBytes = { 20 },
                sendRawChunk = { chunk ->
                    val msg = huCh.onRawChunkReceived(chunk)
                    if (msg != null && msg.type == MessageType.SHARE_LINK && !msg.isDuplicate) {
                        receivedThisTurn++
                        deliveredUrls.add(ShareLinkPayload.decode(msg.plaintext).rawUrl!!)
                    }
                }
            )

            val url = "https://maps.app.goo.gl/Dest$i"
            val sendRes = mobCh.sendShareLink(ShareLinkPayload("目的地 #$i\n$url", url, System.currentTimeMillis()))
            assertTrue("Iteration $i: must receive encrypted ACK", sendRes is SendResult.Acked)
            assertEquals("Iteration $i: must trigger navigation exactly once", 1, receivedThisTurn)
        }

        assertEquals(10, deliveredUrls.size)
        assertEquals(10, seenSessionKeys.size)
    }

    @Test
    fun failClosedAgainstUnpairedSpoofedTamperedCancelledAndWipedPeers() {
        val mobId = "YN-MOB-legit"
        val huId = "YN-HU-legit"
        val legitKey = ProtocolCrypto.generateNonce(32)
        val wrongKey = ProtocolCrypto.generateNonce(32)

        val huTrust = mutableMapOf(mobId to TrustedPeerCredential(mobId, "Galaxy S25 Ultra", legitKey))
        val huServer = HeadunitPairingAndAuthServer(huId, "Galaxy Tab S9") { huTrust[it] }

        // A. Unpaired unknown device with spoofed identical display name -> REJECTED
        val attacker = MobilePairingAndAuthClient("YN-MOB-attacker", "Galaxy S25 Ultra")
        val attackerInit = attacker.startSilentReconnectAuth(TrustedPeerCredential(huId, "Galaxy Tab S9", wrongKey), 1L)
        val (attPending, attResp) = huServer.handleSilentAuthInit(attackerInit.initEnvelope)
        assertNull(attPending)
        assertEquals(MessageType.AUTH_REJECTED, attResp.type)
        assertEquals(AuthRejectedPayload.REASON_UNKNOWN_PEER, AuthRejectedPayload.decode(attResp.payload).reasonCode)

        // B. Known identityId but wrong masterPairKey (key replaced or impersonation) -> REJECTED
        val imposter = MobilePairingAndAuthClient(mobId, "Galaxy S25 Ultra")
        val impInit = imposter.startSilentReconnectAuth(TrustedPeerCredential(huId, "Galaxy Tab S9", wrongKey), 2L)
        val (impPending, impResp) = huServer.handleSilentAuthInit(impInit.initEnvelope)
        assertNull(impPending)
        assertEquals(MessageType.AUTH_REJECTED, impResp.type)
        assertEquals(AuthRejectedPayload.REASON_KEY_MISMATCH, AuthRejectedPayload.decode(impResp.payload).reasonCode)

        // C. Single-side wiped / unpaired headunit -> Mobile receives RePairRequired
        huTrust.clear()
        val legitMobile = MobilePairingAndAuthClient(mobId, "Galaxy S25 Ultra")
        val wipeInit = legitMobile.startSilentReconnectAuth(TrustedPeerCredential(huId, "Galaxy Tab S9", legitKey), 3L)
        val (_, wipeResp) = huServer.handleSilentAuthInit(wipeInit.initEnvelope)
        val (wipeOutcome, _) = legitMobile.finishSilentReconnectAuth(wipeInit, wipeResp)
        assertTrue(wipeOutcome is SessionAuthOutcome.Rejected)
        assertTrue((wipeOutcome as SessionAuthOutcome.Rejected).requiresRePairing)

        // D. Headunit user cancels first-time SAS pairing -> Mobile MUST NOT commit trust
        val pairPending = legitMobile.startFirstTimePairing(4L)
        val huPair = huServer.handleFirstPairInit(pairPending.initEnvelope)
        val computed = legitMobile.processFirstPairResponse(pairPending, huPair.respEnvelope)
        val (ok, cancelEnv) = huServer.verifyAndAckPairCommit(huPair, computed.commitEnvelope, userApprovedSas = false)
        assertFalse(ok)
        assertFalse(legitMobile.verifyPairCommitAck(computed, cancelEnv))
    }

    @Test
    fun pendingShareQueueEnforcesBoundsDeduplicationCancellationAndExpiry() {
        var now = 100_000L
        val q = BoundedPendingShareQueue(maxItems = 3, ttlMs = 60_000L, clockMs = { now })

        val p1 = ShareLinkPayload("A", "https://maps.app.goo.gl/A", now)
        val item1 = q.enqueue("hu-1", p1)
        val dup1 = q.enqueue("hu-1", p1)
        assertEquals("Duplicate pending destination must deduplicate", item1.queueId, dup1.queueId)
        assertEquals(1, q.activeItems().size)

        q.enqueue("hu-1", ShareLinkPayload("B", "https://maps.app.goo.gl/B", now))
        q.enqueue("hu-1", ShareLinkPayload("C", "https://maps.app.goo.gl/C", now))
        q.enqueue("hu-1", ShareLinkPayload("D", "https://maps.app.goo.gl/D", now))
        assertEquals("Queue must stay bounded at maxItems=3", 3, q.activeItems().size)
        assertNotEquals("Oldest item A should have been evicted", "A", q.activeItems().first().payload.rawText)

        // Cancel one explicitly
        assertTrue(q.remove(q.activeItems().first().queueId))
        assertEquals(2, q.activeItems().size)

        // Expire after TTL -> stale destinations never fire unexpectedly later
        now += 61_000L
        assertEquals(0, q.activeItems().size)
    }
}
