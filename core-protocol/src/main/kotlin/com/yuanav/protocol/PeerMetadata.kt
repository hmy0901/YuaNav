/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.protocol

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.security.SecureRandom

object PeerCapabilities {
    const val CAP_PEER_METADATA_V1: Int = 0x00000001
    const val CAP_SESSION_AUTH_EXT_V1: Int = 0x00000002
    const val LOCAL_MASK: Int = CAP_PEER_METADATA_V1 or CAP_SESSION_AUTH_EXT_V1
}

data class PeerMetadataPayload(
    val displayName: String,
    val nameRevision: Long,
    val updatedAtEpochMs: Long,
    val capabilityMask: Int,
    val flags: Int = 0
) {
    fun encode(): ByteArray {
        val normalized = DisplayNameRules.normalizeAndValidate(displayName)
        val name = normalized.toByteArray(StandardCharsets.UTF_8)
        require(name.isNotEmpty() && name.size <= DisplayNameRules.MAX_UTF8_BYTES)
        require(nameRevision >= 0L && updatedAtEpochMs >= 0L)
        require(flags in 0..0xFF)
        return ByteBuffer.allocate(8 + name.size + 8 + 8 + 4)
            .order(ByteOrder.BIG_ENDIAN)
            .put(MAGIC)
            .put(SCHEMA_VERSION.toByte())
            .put(flags.toByte())
            .putShort(name.size.toShort())
            .put(name)
            .putLong(nameRevision)
            .putLong(updatedAtEpochMs)
            .putInt(capabilityMask)
            .array()
    }

    companion object {
        const val SCHEMA_VERSION = 1
        private val MAGIC = byteArrayOf(0x59, 0x4E, 0x4D, 0x31)
        const val MAX_ENCODED_BYTES = 124

        fun decode(bytes: ByteArray): PeerMetadataPayload {
            if (bytes.size !in 29..MAX_ENCODED_BYTES) throw ProtocolFormatException("Invalid peer metadata size")
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
            val magic = ByteArray(4).also { buf.get(it) }
            if (!magic.contentEquals(MAGIC)) throw ProtocolFormatException("Invalid peer metadata magic")
            val version = buf.get().toInt() and 0xFF
            if (version != SCHEMA_VERSION) throw ProtocolFormatException("Unsupported peer metadata schema")
            val flags = buf.get().toInt() and 0xFF
            val nameLen = buf.short.toInt() and 0xFFFF
            if (nameLen !in 1..DisplayNameRules.MAX_UTF8_BYTES ||
                buf.remaining() != nameLen + 20
            ) {
                throw ProtocolFormatException("Invalid peer metadata name length")
            }
            val name = ByteArray(nameLen).also { buf.get(it) }
            val revision = buf.long
            val updated = buf.long
            val caps = buf.int
            if (revision < 0L || updated < 0L || buf.hasRemaining()) {
                throw ProtocolFormatException("Invalid peer metadata values")
            }
            return PeerMetadataPayload(DisplayNameRules.decodeUtf8(name), revision, updated, caps, flags)
        }
    }
}

data class SessionAuthTrailingExtension(
    val capabilitiesMask: Int,
    val nameRevision: Long,
    val updatedAtEpochMs: Long,
    val displayName: String
) {
    fun encode(): ByteArray {
        val name = DisplayNameRules.normalizeAndValidate(displayName).toByteArray(StandardCharsets.UTF_8)
        require(name.size <= DisplayNameRules.MAX_UTF8_BYTES)
        require(nameRevision >= 0 && updatedAtEpochMs >= 0)
        return ByteBuffer.allocate(4 + 1 + 1 + 4 + 8 + 8 + 2 + name.size + 1)
            .order(ByteOrder.BIG_ENDIAN)
            .put(MAGIC).put(1).put(0)
            .putInt(capabilitiesMask).putLong(nameRevision).putLong(updatedAtEpochMs)
            .putShort(name.size.toShort()).put(name).put(0)
            .array()
    }

    companion object {
        private val MAGIC = byteArrayOf(0x59, 0x4E, 0x4D, 0x31)

        /** Parses only the unauthenticated trailing hint; malformed data is intentionally ignored. */
        fun decodeHint(encodedPayload: ByteArray): SessionAuthTrailingExtension? {
            return try {
                val buf = ByteBuffer.wrap(encodedPayload).order(ByteOrder.BIG_ENDIAN)
                repeat(5) {
                    if (buf.remaining() < 4) return null
                    val len = buf.int
                    if (len < 0 || len > buf.remaining()) return null
                    buf.position(buf.position() + len)
                }
                if (buf.remaining() < 28) return null
                val magic = ByteArray(4).also { buf.get(it) }
                if (!magic.contentEquals(MAGIC) || buf.get().toInt() != 1) return null
                buf.get()
                val caps = buf.int
                val revision = buf.long
                val updated = buf.long
                val len = buf.short.toInt() and 0xFFFF
                if (revision < 0 || updated < 0 || len !in 1..DisplayNameRules.MAX_UTF8_BYTES ||
                    buf.remaining() != len + 1
                ) return null
                val name = DisplayNameRules.decodeUtf8(ByteArray(len).also { buf.get(it) })
                if (buf.get().toInt() != 0 || buf.hasRemaining()) return null
                SessionAuthTrailingExtension(caps, revision, updated, name)
            } catch (_: Exception) {
                null
            }
        }
    }
}

sealed class StatusPingCapabilityMessage {
    data class Request(val nonce: Int, val capabilitiesMask: Int) : StatusPingCapabilityMessage()
    data class Response(val nonce: Int, val capabilitiesMask: Int) : StatusPingCapabilityMessage()
}

object StatusPingCapabilityCodec {
    private val magic = byteArrayOf(0x59, 0x4E, 0x4D, 0x31)
    const val REQUEST = 1
    const val RESPONSE = 2
    const val ENCODED_SIZE = 13

    fun newNonce(): Int = SecureRandom().nextInt()
    fun encodeRequest(nonce: Int, capabilitiesMask: Int = PeerCapabilities.LOCAL_MASK): ByteArray =
        encode(REQUEST, nonce, capabilitiesMask)
    fun encodeResponse(nonce: Int, capabilitiesMask: Int = PeerCapabilities.LOCAL_MASK): ByteArray =
        encode(RESPONSE, nonce, capabilitiesMask)

    fun decode(bytes: ByteArray): StatusPingCapabilityMessage? {
        if (bytes.size != ENCODED_SIZE) return null
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        val actualMagic = ByteArray(4).also { buf.get(it) }
        if (!actualMagic.contentEquals(magic)) return null
        val subtype = buf.get().toInt() and 0xFF
        val nonce = buf.int
        val capabilities = buf.int
        return when (subtype) {
            REQUEST -> StatusPingCapabilityMessage.Request(nonce, capabilities)
            RESPONSE -> StatusPingCapabilityMessage.Response(nonce, capabilities)
            else -> null
        }
    }

    private fun encode(subtype: Int, nonce: Int, capabilitiesMask: Int): ByteArray =
        ByteBuffer.allocate(ENCODED_SIZE).order(ByteOrder.BIG_ENDIAN)
            .put(magic).put(subtype.toByte()).putInt(nonce).putInt(capabilitiesMask).array()
}
