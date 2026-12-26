/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.protocol

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ProtocolAndReliabilityTest {

    private fun establishTestKeys(): SessionKeys {
        val mobKp = ProtocolCrypto.generateEcdhKeyPair()
        val huKp = ProtocolCrypto.generateEcdhKeyPair()
        val mobNonce = ProtocolCrypto.generateNonce(16)
        val huNonce = ProtocolCrypto.generateNonce(16)

        val mobSecret = ProtocolCrypto.computeEcdhSharedSecret(mobKp.private, huKp.public.encoded)
        val huSecret = ProtocolCrypto.computeEcdhSharedSecret(huKp.private, mobKp.public.encoded)
        assertArrayEquals(mobSecret, huSecret)

        val mobKeys = ProtocolCrypto.deriveSessionKeys(mobSecret, mobKp.public.encoded, huKp.public.encoded, mobNonce, huNonce)
        val huKeys = ProtocolCrypto.deriveSessionKeys(huSecret, mobKp.public.encoded, huKp.public.encoded, mobNonce, huNonce)
        assertEquals(mobKeys, huKeys)
        assertEquals(6, mobKeys.sasCode.length)
        return mobKeys
    }

    @Test
    fun ecdhSasChangesUnderMitmPublicKeySubstitution() {
        val mobKp = ProtocolCrypto.generateEcdhKeyPair()
        val huKp = ProtocolCrypto.generateEcdhKeyPair()
        val mitmKp = ProtocolCrypto.generateEcdhKeyPair()
        val mobNonce = ProtocolCrypto.generateNonce(16)
        val huNonce = ProtocolCrypto.generateNonce(16)

        val secretMobMitm = ProtocolCrypto.computeEcdhSharedSecret(mobKp.private, mitmKp.public.encoded)
        val secretHuMitm = ProtocolCrypto.computeEcdhSharedSecret(huKp.private, mitmKp.public.encoded)

        val mobKeys = ProtocolCrypto.deriveSessionKeys(secretMobMitm, mobKp.public.encoded, mitmKp.public.encoded, mobNonce, huNonce)
        val huKeys = ProtocolCrypto.deriveSessionKeys(secretHuMitm, mitmKp.public.encoded, huKp.public.encoded, mobNonce, huNonce)
        assertNotEquals("MITM must result in mismatched SAS code", mobKeys.sasCode, huKeys.sasCode)
    }

    @Test
    fun envelopeDetectsCrcCorruptionAndVersionMismatch() {
        val env = WireEnvelope(
            flags = EnvelopeFlags.ENCRYPTED,
            type = MessageType.SHARE_LINK,
            messageId = 42L,
            counter = 1L,
            payload = "hello".toByteArray()
        )
        val bytes = env.encode()
        assertEquals(env, WireEnvelope.decode(bytes))

        // Flip a payload byte -> CRC must reject
        val corrupted = bytes.copyOf()
        corrupted[ProtocolConstants.ENVELOPE_HEADER_SIZE] = (corrupted[ProtocolConstants.ENVELOPE_HEADER_SIZE].toInt() xor 0xFF).toByte()
        try {
            WireEnvelope.decode(corrupted)
            fail("Expected CRC mismatch")
        } catch (_: ProtocolFormatException) {
            // expected
        }

        // Unsupported version
        val badVer = bytes.copyOf()
        badVer[2] = 99
        try {
            WireEnvelope.decode(badVer)
            fail("Expected unsupported version")
        } catch (_: ProtocolFormatException) {
            // expected
        }
    }

    @Test
    fun aesGcmRejectsTamperedAadOrCiphertext() {
        val keys = establishTestKeys()
        val aad = ProtocolCrypto.buildEnvelopeAad(1, EnvelopeFlags.ENCRYPTED, MessageType.SHARE_LINK, 100L, 1L)
        val ct = ProtocolCrypto.encryptAesGcm(keys.mobileToHeadunitKey, keys.ivSaltMobileToHeadunit, 1L, "台北101".toByteArray(), aad)

        val pt = ProtocolCrypto.decryptAesGcm(keys.mobileToHeadunitKey, keys.ivSaltMobileToHeadunit, 1L, ct, aad)
        assertEquals("台北101", String(pt))

        // Tamper AAD (wrong messageId)
        val badAad = ProtocolCrypto.buildEnvelopeAad(1, EnvelopeFlags.ENCRYPTED, MessageType.SHARE_LINK, 101L, 1L)
        try {
            ProtocolCrypto.decryptAesGcm(keys.mobileToHeadunitKey, keys.ivSaltMobileToHeadunit, 1L, ct, badAad)
            fail("Expected AAD authentication failure")
        } catch (_: SecurityException) {
            // expected
        }
    }

    @Test
    fun minimum20ByteBleMtuFragmentationHandlesOutOfOrderDuplicatesAndStaleTimeout() {
        val longShare = ShareLinkPayload(
            rawText = "台北 101 觀景台\nhttps://www.google.com/maps/place/%E5%8F%B0%E5%8C%97101/@25.033964,121.564472,17z/data=!8m2!3d25.0339639!4d121.5644722",
            rawUrl = "https://www.google.com/maps/place/%E5%8F%B0%E5%8C%97101/@25.033964,121.564472,17z/data=!8m2!3d25.0339639!4d121.5644722",
            sentAtEpochMs = 1_700_000_000_000L
        )
        val encoded = WireEnvelope(
            flags = EnvelopeFlags.NONE,
            type = MessageType.SHARE_LINK,
            messageId = 7L,
            counter = 1L,
            payload = longShare.encode()
        ).encode()

        val chunks = FrameFragmenter.fragment(encoded, transferId = 3, maxTransportFrameBytes = 20)
        assertTrue("Long URL must split into multiple 20-byte chunks", chunks.size > 10)
        assertTrue("Every chunk must fit in 20-byte BLE ATT payload", chunks.all { it.encode().size <= 20 })

        var now = 1_000L
        val reassembler = ChunkReassembler(staleTimeoutMs = 5_000L, clockMs = { now })

        // Feed reversed order + duplicate chunk
        val reversed = chunks.reversed()
        var assembled: ByteArray? = null
        for ((idx, chunk) in reversed.withIndex()) {
            val res = reassembler.onChunk(chunk.encode())
            if (idx == 0) {
                // Inject duplicate of first chunk
                assertNull(reassembler.onChunk(chunk.encode()))
            }
            if (idx < reversed.lastIndex) assertNull(res) else assembled = res
        }
        assertNotNull(assembled)
        assertArrayEquals(encoded, assembled)

        // Test stale transfer eviction
        assertNull(reassembler.onChunk(chunks.first().encode()))
        assertEquals(1, reassembler.activeTransferCount())
        now += 6_000L
        assertEquals(0, reassembler.activeTransferCount())
    }

    @Test
    fun reliableChannelHandlesRetryDedupReplayAndStaleTimestamp() = runTest {
        val keys = establishTestKeys()
        var now = 1_798_000_000_000L
        val headunitReceived = mutableListOf<Pair<ShareLinkPayload, Boolean>>()
        val capturedWireChunks = mutableListOf<ByteArray>()

        lateinit var mobileChannel: ReliableEncryptedChannel
        lateinit var headunitChannel: ReliableEncryptedChannel

        var dropFirstAttempt = true
        var droppedPackets = 0

        headunitChannel = ReliableEncryptedChannel(
            role = SessionRole.HEADUNIT,
            sessionKeys = keys,
            maxTransportFrameBytes = { 20 },
            sendRawChunk = { ackChunk -> mobileChannel.onRawChunkReceived(ackChunk) },
            clockMs = { now }
        )

        mobileChannel = ReliableEncryptedChannel(
            role = SessionRole.MOBILE,
            sessionKeys = keys,
            maxTransportFrameBytes = { 20 },
            sendRawChunk = { chunk ->
                capturedWireChunks.add(chunk)
                if (dropFirstAttempt) {
                    droppedPackets++
                    return@ReliableEncryptedChannel // simulate packet loss on attempt 1!
                }
                val msg = headunitChannel.onRawChunkReceived(chunk)
                if (msg != null && msg.type == MessageType.SHARE_LINK) {
                    headunitReceived.add(ShareLinkPayload.decode(msg.plaintext) to msg.isDuplicate)
                }
            },
            ackTimeoutMs = 80L,
            maxRetries = 3,
            retryBackoffMs = 10L,
            clockMs = { now }
        )

        // First attempt drops, wait — flip dropFirstAttempt right after first timeout via custom hook
        var chunksInAttempt = 0
        val samplePayload = ShareLinkPayload(
            rawText = "台北 101\nhttps://maps.app.goo.gl/Demo101",
            rawUrl = "https://maps.app.goo.gl/Demo101",
            sentAtEpochMs = now
        )

        // Use a dedicated channel that drops attempt #1 chunks and delivers attempt #2
        val attemptOneChunks = mutableListOf<ByteArray>()
        val deliveredChunks = mutableListOf<ByteArray>()
        val mobileWithDrop = ReliableEncryptedChannel(
            role = SessionRole.MOBILE,
            sessionKeys = keys,
            maxTransportFrameBytes = { 64 },
            sendRawChunk = { chunk ->
                chunksInAttempt++
                if (chunksInAttempt <= 2) {
                    attemptOneChunks.add(chunk)
                } else {
                    deliveredChunks.add(chunk)
                    val msg = headunitChannel.onRawChunkReceived(chunk)
                    if (msg != null && msg.type == MessageType.SHARE_LINK) {
                        headunitReceived.add(ShareLinkPayload.decode(msg.plaintext) to msg.isDuplicate)
                    }
                }
            },
            ackTimeoutMs = 60L,
            maxRetries = 3,
            retryBackoffMs = 10L,
            clockMs = { now }
        )
        // Re-point headunit ACK sink to mobileWithDrop
        headunitChannel = ReliableEncryptedChannel(
            role = SessionRole.HEADUNIT,
            sessionKeys = keys,
            maxTransportFrameBytes = { 64 },
            sendRawChunk = { ackChunk -> mobileWithDrop.onRawChunkReceived(ackChunk) },
            clockMs = { now }
        )

        val result = mobileWithDrop.sendShareLink(samplePayload)
        assertTrue("Expected Acked after retry, got $result", result is SendResult.Acked)
        val acked = result as SendResult.Acked
        assertTrue("Must have retried at least once", acked.attempts >= 2)
        assertEquals(1, headunitReceived.size)
        assertEquals(samplePayload, headunitReceived[0].first)
        assertFalse(headunitReceived[0].second)

        // Re-injecting exact same delivered chunks must be flagged as duplicate (not re-executed!)
        var dupResult: DecryptedMessage? = null
        for (c in deliveredChunks) {
            dupResult = headunitChannel.onRawChunkReceived(c)
        }
        assertNotNull(dupResult)
        assertTrue("Duplicate retransmission must be deduplicated", dupResult!!.isDuplicate)

        // Replay attack: forge same counter=1 with different messageId (simulating counter replay after LRU eviction)
        val guard = ReplayAndDedupGuard(maxDedupEntries = 2, replayWindowSize = 64)
        assertEquals(ReplayAndDedupGuard.CheckResult.ACCEPTED, guard.checkAndRecord(10L, 1L).first)
        assertEquals(ReplayAndDedupGuard.CheckResult.ACCEPTED, guard.checkAndRecord(11L, 2L).first)
        assertEquals(ReplayAndDedupGuard.CheckResult.ACCEPTED, guard.checkAndRecord(12L, 3L).first)
        assertEquals(ReplayAndDedupGuard.CheckResult.REJECTED_REPLAY_COUNTER, guard.checkAndRecord(99L, 1L).first)

        // Stale timestamp attack (>5 min old SHARE_LINK)
        val stalePayload = ShareLinkPayload("old", "https://maps.app.goo.gl/old", sentAtEpochMs = now - 600_000L)
        val staleSend = mobileWithDrop.sendShareLink(stalePayload)
        assertTrue("Stale message must be rejected by receiver (timeout/failed)", staleSend !is SendResult.Acked || (staleSend as SendResult.Acked).ack.statusCode != AckPayload.STATUS_OK)
    }
}
