/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.protocol

import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DisplayNameAndPeerMetadataTest {
    @Test
    fun graphemeNfcUtf8AndPercentBoundaries() {
        assertEquals("é", DisplayNameRules.normalizeAndValidate(" e\u0301 "))
        assertEquals(24, DisplayNameRules.normalizeAndValidate("家".repeat(24)).let { it.codePointCount(0, it.length) })
        assertFails { DisplayNameRules.normalizeAndValidate("家".repeat(25)) }
        assertEquals(24, DisplayNameRules.normalizeAndValidate("😀".repeat(24)).let { it.codePointCount(0, it.length) })
        assertEquals("🇺🇸".repeat(12), DisplayNameRules.normalizeAndValidate("🇺🇸".repeat(12)))
        assertFails { DisplayNameRules.normalizeAndValidate("a".repeat(97)) }
        assertFails { DisplayNameRules.normalizeAndValidate(("a" + "\u1AB0".repeat(8)).repeat(4)) }
        assertEquals("A|50% 😀", DisplayNameRules.percentDecodeField("A%7C50%25 😀"))
        assertEquals("A%7C50%25", DisplayNameRules.percentEncodeField("A|50%"))
        assertEquals("👨‍👩‍👧‍👦", DisplayNameRules.truncateToGraphemes("👨‍👩‍👧‍👦x", 1))
    }

    @Test
    fun rejectsControlsBidiZeroWidthAndMisusedJoiners() {
        listOf(
            "a\nb", "a\u0000b", "a\u0085b", "a\u2028b", "a\u202Eb",
            "a\u2066b", "a\u200Eb", "a\u061Cb", "a\u200Bb", "a\uFEFFb",
            "a\u200Cb", "a\u2060b", "a\u180Eb", "a\u00ADb", "a\u200Db",
            "a\u2063b", "\nName", "Name\t", "\u034FName", "\uFE0F"
        ).forEach { assertFails(it) { DisplayNameRules.normalizeAndValidate(it) } }
        assertEquals("👩‍🚀", DisplayNameRules.normalizeAndValidate("👩‍🚀"))
        assertEquals("⬛", DisplayNameRules.normalizeAndValidate("\u2B1B"))
        assertEquals("⬜", DisplayNameRules.normalizeAndValidate("\u2B1C"))
        assertFails { DisplayNameRules.decodeUtf8(byteArrayOf(0xC3.toByte(), 0x28)) }
    }

    @Test
    fun peerMetadataHasStrictBoundariesAndSessionExtensionStaysOptional() {
        val metadata = PeerMetadataPayload("YuaNav|Phone", Long.MAX_VALUE, 123L, 0x7FFFFFFF)
        assertEquals(metadata, PeerMetadataPayload.decode(metadata.encode()))
        assertFails { PeerMetadataPayload.decode(metadata.encode() + byteArrayOf(0)) }
        assertFails { PeerMetadataPayload.decode(byteArrayOf(0, 0, 0)) }

        val base = SessionAuthPayload("id", "name", byteArrayOf(1), byteArrayOf(2), byteArrayOf(3))
        val extension = SessionAuthTrailingExtension(1, 2, 3, "名")
        val extendedBytes = base.encodeWithExtension(extension)
        assertEquals(base, SessionAuthPayload.decode(extendedBytes))
        assertEquals(extension, SessionAuthTrailingExtension.decodeHint(extendedBytes))
        assertNull(SessionAuthTrailingExtension.decodeHint(base.encode()))
        assertNull(SessionAuthTrailingExtension.decodeHint(extendedBytes + byteArrayOf(1)))
    }

    @Test
    fun statusPingCapabilityCodecIsBoundedAndRoundTrips() {
        val req = StatusPingCapabilityCodec.encodeRequest(1234)
        assertEquals(StatusPingCapabilityMessage.Request(1234, PeerCapabilities.LOCAL_MASK), StatusPingCapabilityCodec.decode(req))
        val resp = StatusPingCapabilityCodec.encodeResponse(1234, PeerCapabilities.CAP_PEER_METADATA_V1)
        assertEquals(
            StatusPingCapabilityMessage.Response(1234, PeerCapabilities.CAP_PEER_METADATA_V1),
            StatusPingCapabilityCodec.decode(resp)
        )
        assertNull(StatusPingCapabilityCodec.decode(resp.copyOf(resp.size - 1)))
        assertFalse(StatusPingCapabilityCodec.decode(byteArrayOf()) != null)
    }

    @Test
    fun metadataPreAckHookCanRejectBeforeSenderSeesSuccess() = runTest {
        val keyPair = ProtocolCrypto.generateEcdhKeyPair()
        val peerKeyPair = ProtocolCrypto.generateEcdhKeyPair()
        val shared = ProtocolCrypto.computeEcdhSharedSecret(keyPair.private, peerKeyPair.public.encoded)
        val keys = ProtocolCrypto.deriveSessionKeys(
            shared, keyPair.public.encoded, peerKeyPair.public.encoded,
            ProtocolCrypto.generateNonce(16), ProtocolCrypto.generateNonce(16)
        )
        lateinit var sender: ReliableEncryptedChannel
        val receiver = ReliableEncryptedChannel(
            role = SessionRole.HEADUNIT,
            sessionKeys = keys,
            maxTransportFrameBytes = { 256 },
            sendRawChunk = { sender.onRawChunkReceived(it) },
            onControlOrMetadataReceived = { _, _ -> AckPayload.STATUS_METADATA_CONFLICT }
        )
        sender = ReliableEncryptedChannel(
            role = SessionRole.MOBILE,
            sessionKeys = keys,
            maxTransportFrameBytes = { 256 },
            sendRawChunk = { receiver.onRawChunkReceived(it) }
        )
        val result = sender.sendPeerMetadataSync(PeerMetadataPayload("Phone", 1, 1, 1))
        assertTrue(result is SendResult.Acked)
        assertEquals(AckPayload.STATUS_METADATA_CONFLICT, (result as SendResult.Acked).ack.statusCode)
    }

    @Test
    fun metadataCallbackDefaultsToUnauthorizedAndCancellationPropagates() = runTest {
        val keyPair = ProtocolCrypto.generateEcdhKeyPair()
        val peerKeyPair = ProtocolCrypto.generateEcdhKeyPair()
        val shared = ProtocolCrypto.computeEcdhSharedSecret(keyPair.private, peerKeyPair.public.encoded)
        val keys = ProtocolCrypto.deriveSessionKeys(
            shared, keyPair.public.encoded, peerKeyPair.public.encoded,
            ProtocolCrypto.generateNonce(16), ProtocolCrypto.generateNonce(16)
        )
        lateinit var sender: ReliableEncryptedChannel
        val receiver = ReliableEncryptedChannel(
            role = SessionRole.HEADUNIT,
            sessionKeys = keys,
            maxTransportFrameBytes = { 256 },
            sendRawChunk = { sender.onRawChunkReceived(it) }
        )
        sender = ReliableEncryptedChannel(
            role = SessionRole.MOBILE,
            sessionKeys = keys,
            maxTransportFrameBytes = { 256 },
            sendRawChunk = { receiver.onRawChunkReceived(it) }
        )
        val result = sender.sendPeerMetadataUpdate(PeerMetadataPayload("Phone", 1, 1, 1))
        assertTrue(result is SendResult.Acked)
        assertEquals(AckPayload.STATUS_METADATA_UNAUTHORIZED, (result as SendResult.Acked).ack.statusCode)

        val cancellable = ReliableEncryptedChannel(
            role = SessionRole.MOBILE,
            sessionKeys = keys,
            maxTransportFrameBytes = { 256 },
            sendRawChunk = { awaitCancellation() }
        )
        val send = async { cancellable.sendShareLink(ShareLinkPayload("text", null, 1)) }
        yield()
        send.cancelAndJoin()
        assertTrue(send.isCancelled)
    }

    private fun assertFails(action: () -> Any?) {
        try {
            action()
            throw AssertionError("Expected validation failure")
        } catch (_: IllegalArgumentException) {
            // expected
        } catch (_: ProtocolFormatException) {
            // expected
        }
    }

    private fun assertFails(message: String, action: () -> Any?) = assertFails(action)
}
