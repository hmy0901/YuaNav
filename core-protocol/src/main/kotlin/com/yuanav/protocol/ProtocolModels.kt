/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.protocol

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets

object ProtocolConstants {
    const val MAGIC_0: Byte = 0x59 // 'Y'
    const val MAGIC_1: Byte = 0x4E // 'N'
    const val PROTOCOL_VERSION_V1: Byte = 1
    const val PROTOCOL_VERSION_V2: Byte = 2
    const val PROTOCOL_VERSION: Byte = PROTOCOL_VERSION_V2
    const val ENVELOPE_HEADER_SIZE = 24
    const val ENVELOPE_CRC_SIZE = 4
    const val MAX_PAYLOAD_BYTES = 16_384
    const val CHUNK_MAGIC: Byte = 0xA5.toByte()
    const val CHUNK_HEADER_SIZE = 6
    const val MIN_BLE_ATT_PAYLOAD_BYTES = 20
}

object EnvelopeFlags {
    const val NONE: Byte = 0x00
    const val ENCRYPTED: Byte = 0x01
    const val ACK_REQUIRED: Byte = 0x02
    const val CONTROL: Byte = 0x04
}

enum class MessageType(val code: Byte) {
    HANDSHAKE_INIT(1),
    HANDSHAKE_RESP(2),
    PAIR_CONFIRM(3),
    SHARE_LINK(4),
    NAV_COMMAND(5),
    STATUS_PING(6),
    ACK(7),
    NACK(8),
    ERROR(9),
    // Wire Protocol v2 permanent pairing & silent mutual auth
    PAIR_COMMIT(10),
    PAIR_COMMIT_ACK(11),
    SESSION_AUTH_INIT(12),
    SESSION_AUTH_RESP(13),
    SESSION_AUTH_CONFIRM(14),
    AUTH_REJECTED(15),
    PEER_METADATA_UPDATE(16),
    PEER_METADATA_SYNC(17);

    companion object {
        fun fromCode(code: Byte): MessageType =
            entries.firstOrNull { it.code == code }
                ?: throw ProtocolFormatException("Unknown MessageType code: $code")
    }
}

class ProtocolFormatException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Pure Kotlin Castagnoli CRC-32C (compatible with Android API 29+ and JVM 17).
 */
object Crc32C {
    private const val POLY = 0x82F63B78.toInt()
    private val table = IntArray(256).also { tbl ->
        for (i in 0 until 256) {
            var crc = i
            repeat(8) {
                crc = if ((crc and 1) != 0) (crc ushr 1) xor POLY else (crc ushr 1)
            }
            tbl[i] = crc
        }
    }

    fun compute(data: ByteArray, offset: Int = 0, length: Int = data.size - offset): Int {
        var crc = -1
        val end = offset + length
        for (i in offset until end) {
            crc = table[(crc xor data[i].toInt()) and 0xFF] xor (crc ushr 8)
        }
        return crc.inv()
    }
}

/**
 * Versioned YuaNav Wire Envelope (supports v1 & v2 with explicit version negotiation).
 * Binary layout (Big Endian):
 * [0..1]   Magic ("YN")
 * [2]      Version (1 or 2)
 * [3]      Flags
 * [4]      MessageType
 * [5]      Reserved (0)
 * [6..13]  MessageId (Long)
 * [14..21] Counter (Long, monotonic anti-replay counter)
 * [22..23] PayloadLength (UShort)
 * [24..24+N-1] Payload bytes (ciphertext+GCM tag if ENCRYPTED flag set)
 * [24+N..24+N+3] CRC-32C over bytes [0..24+N-1]
 */
data class WireEnvelope(
    val version: Byte = ProtocolConstants.PROTOCOL_VERSION,
    val flags: Byte,
    val type: MessageType,
    val messageId: Long,
    val counter: Long,
    val payload: ByteArray
) {
    fun headerBytes(): ByteArray {
        require(payload.size <= ProtocolConstants.MAX_PAYLOAD_BYTES) {
            "Payload exceeds max size (${payload.size} > ${ProtocolConstants.MAX_PAYLOAD_BYTES})"
        }
        return ByteBuffer.allocate(ProtocolConstants.ENVELOPE_HEADER_SIZE)
            .order(ByteOrder.BIG_ENDIAN)
            .put(ProtocolConstants.MAGIC_0)
            .put(ProtocolConstants.MAGIC_1)
            .put(version)
            .put(flags)
            .put(type.code)
            .put(0.toByte())
            .putLong(messageId)
            .putLong(counter)
            .putShort(payload.size.toShort())
            .array()
    }

    fun encode(): ByteArray {
        val header = headerBytes()
        val total = header.size + payload.size + ProtocolConstants.ENVELOPE_CRC_SIZE
        val out = ByteArray(total)
        System.arraycopy(header, 0, out, 0, header.size)
        System.arraycopy(payload, 0, out, header.size, payload.size)
        val crc = Crc32C.compute(out, 0, header.size + payload.size)
        ByteBuffer.wrap(out, header.size + payload.size, 4)
            .order(ByteOrder.BIG_ENDIAN)
            .putInt(crc)
        return out
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is WireEnvelope) return false
        return version == other.version &&
            flags == other.flags &&
            type == other.type &&
            messageId == other.messageId &&
            counter == other.counter &&
            payload.contentEquals(other.payload)
    }

    override fun hashCode(): Int {
        var result = version.toInt()
        result = 31 * result + flags.toInt()
        result = 31 * result + type.hashCode()
        result = 31 * result + messageId.hashCode()
        result = 31 * result + counter.hashCode()
        result = 31 * result + payload.contentHashCode()
        return result
    }

    companion object {
        fun decode(bytes: ByteArray): WireEnvelope {
            val minSize = ProtocolConstants.ENVELOPE_HEADER_SIZE + ProtocolConstants.ENVELOPE_CRC_SIZE
            if (bytes.size < minSize) {
                throw ProtocolFormatException("Envelope too short: ${bytes.size} bytes")
            }
            if (bytes[0] != ProtocolConstants.MAGIC_0 || bytes[1] != ProtocolConstants.MAGIC_1) {
                throw ProtocolFormatException("Invalid envelope magic bytes")
            }
            val version = bytes[2]
            if (version != ProtocolConstants.PROTOCOL_VERSION_V1 && version != ProtocolConstants.PROTOCOL_VERSION_V2) {
                throw ProtocolFormatException("Unsupported protocol version: $version")
            }
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
            buf.position(3)
            val flags = buf.get()
            val type = MessageType.fromCode(buf.get())
            buf.get() // reserved
            val messageId = buf.getLong()
            val counter = buf.getLong()
            val payloadLen = buf.getShort().toInt() and 0xFFFF
            if (payloadLen > ProtocolConstants.MAX_PAYLOAD_BYTES) {
                throw ProtocolFormatException("Payload length exceeds limit: $payloadLen")
            }
            val expectedTotal = ProtocolConstants.ENVELOPE_HEADER_SIZE + payloadLen + ProtocolConstants.ENVELOPE_CRC_SIZE
            if (bytes.size != expectedTotal) {
                throw ProtocolFormatException("Envelope size mismatch: actual=${bytes.size}, expected=$expectedTotal")
            }
            val computedCrc = Crc32C.compute(bytes, 0, ProtocolConstants.ENVELOPE_HEADER_SIZE + payloadLen)
            val wireCrc = ByteBuffer.wrap(bytes, ProtocolConstants.ENVELOPE_HEADER_SIZE + payloadLen, 4)
                .order(ByteOrder.BIG_ENDIAN)
                .getInt()
            if (computedCrc != wireCrc) {
                throw ProtocolFormatException("CRC-32C mismatch")
            }
            val payload = bytes.copyOfRange(
                ProtocolConstants.ENVELOPE_HEADER_SIZE,
                ProtocolConstants.ENVELOPE_HEADER_SIZE + payloadLen
            )
            return WireEnvelope(version, flags, type, messageId, counter, payload)
        }
    }
}

/**
 * Raw share payload transmitted verbatim from Mobile to Headunit.
 */
data class ShareLinkPayload(
    val rawText: String,
    val rawUrl: String?,
    val sentAtEpochMs: Long,
    val sourceHint: String = "android.intent.action.SEND"
) {
    fun encode(): ByteArray {
        val rawTextBytes = rawText.toByteArray(StandardCharsets.UTF_8)
        val rawUrlBytes = (rawUrl ?: "").toByteArray(StandardCharsets.UTF_8)
        val sourceBytes = sourceHint.toByteArray(StandardCharsets.UTF_8)
        val total = 8 + 4 + rawTextBytes.size + 4 + rawUrlBytes.size + 1 + 4 + sourceBytes.size
        require(total <= ProtocolConstants.MAX_PAYLOAD_BYTES) { "Share payload too large: $total" }
        return ByteBuffer.allocate(total)
            .order(ByteOrder.BIG_ENDIAN)
            .putLong(sentAtEpochMs)
            .putInt(rawTextBytes.size).put(rawTextBytes)
            .put(if (rawUrl != null) 1.toByte() else 0.toByte())
            .putInt(rawUrlBytes.size).put(rawUrlBytes)
            .putInt(sourceBytes.size).put(sourceBytes)
            .array()
    }

    companion object {
        fun decode(bytes: ByteArray): ShareLinkPayload {
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
            if (buf.remaining() < 21) throw ProtocolFormatException("Truncated ShareLinkPayload")
            val sentAt = buf.getLong()
            val rawText = readUtf8(buf)
            val hasUrl = buf.get().toInt() != 0
            val urlStr = readUtf8(buf)
            val sourceHint = readUtf8(buf)
            return ShareLinkPayload(
                rawText = rawText,
                rawUrl = if (hasUrl) urlStr else null,
                sentAtEpochMs = sentAt,
                sourceHint = sourceHint
            )
        }

        private fun readUtf8(buf: ByteBuffer): String {
            if (buf.remaining() < 4) throw ProtocolFormatException("Truncated length prefix")
            val len = buf.getInt()
            if (len < 0 || len > buf.remaining()) {
                throw ProtocolFormatException("Invalid string length: $len")
            }
            val arr = ByteArray(len)
            buf.get(arr)
            return String(arr, StandardCharsets.UTF_8)
        }
    }
}

data class AckPayload(
    val ackedMessageId: Long,
    val statusCode: Int,
    val detail: String = ""
) {
    fun encode(): ByteArray {
        val detailBytes = detail.toByteArray(StandardCharsets.UTF_8)
        return ByteBuffer.allocate(8 + 4 + 4 + detailBytes.size)
            .order(ByteOrder.BIG_ENDIAN)
            .putLong(ackedMessageId)
            .putInt(statusCode)
            .putInt(detailBytes.size)
            .put(detailBytes)
            .array()
    }

    companion object {
        const val STATUS_OK = 0
        const val STATUS_DUPLICATE = 1
        const val STATUS_REJECTED_REPLAY = 2
        const val STATUS_REJECTED_UNAUTHORIZED = 3
        const val STATUS_BAD_FORMAT = 4
        const val STATUS_METADATA_STALE = 5
        const val STATUS_METADATA_CONFLICT = 6
        const val STATUS_METADATA_UNAUTHORIZED = 7

        fun decode(bytes: ByteArray): AckPayload {
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
            if (buf.remaining() < 16) throw ProtocolFormatException("Truncated AckPayload")
            val msgId = buf.getLong()
            val status = buf.getInt()
            val len = buf.getInt()
            if (len < 0 || len > buf.remaining()) throw ProtocolFormatException("Invalid ACK detail length")
            val arr = ByteArray(len)
            buf.get(arr)
            return AckPayload(msgId, status, String(arr, StandardCharsets.UTF_8))
        }
    }
}

data class HandshakePayload(
    val deviceId: String,
    val displayName: String,
    val publicKeyDer: ByteArray,
    val nonce: ByteArray
) {
    fun encode(): ByteArray {
        val idBytes = deviceId.toByteArray(StandardCharsets.UTF_8)
        val nameBytes = displayName.toByteArray(StandardCharsets.UTF_8)
        val total = 4 + idBytes.size + 4 + nameBytes.size + 4 + publicKeyDer.size + 4 + nonce.size
        return ByteBuffer.allocate(total)
            .order(ByteOrder.BIG_ENDIAN)
            .putInt(idBytes.size).put(idBytes)
            .putInt(nameBytes.size).put(nameBytes)
            .putInt(publicKeyDer.size).put(publicKeyDer)
            .putInt(nonce.size).put(nonce)
            .array()
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is HandshakePayload) return false
        return deviceId == other.deviceId &&
            displayName == other.displayName &&
            publicKeyDer.contentEquals(other.publicKeyDer) &&
            nonce.contentEquals(other.nonce)
    }

    override fun hashCode(): Int {
        var r = deviceId.hashCode()
        r = 31 * r + displayName.hashCode()
        r = 31 * r + publicKeyDer.contentHashCode()
        r = 31 * r + nonce.contentHashCode()
        return r
    }

    companion object {
        fun decode(bytes: ByteArray): HandshakePayload {
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
            val id = String(readBytes(buf), StandardCharsets.UTF_8)
            val name = String(readBytes(buf), StandardCharsets.UTF_8)
            val pub = readBytes(buf)
            val nonce = readBytes(buf)
            return HandshakePayload(id, name, pub, nonce)
        }

        private fun readBytes(buf: ByteBuffer): ByteArray {
            if (buf.remaining() < 4) throw ProtocolFormatException("Truncated HandshakePayload")
            val len = buf.getInt()
            if (len < 0 || len > buf.remaining()) throw ProtocolFormatException("Invalid field length: $len")
            val arr = ByteArray(len)
            buf.get(arr)
            return arr
        }
    }
}

/**
 * Atomic pairing confirmation MAC exchanged after user confirms 6-digit SAS.
 */
data class PairCommitPayload(
    val identityId: String,
    val commitMac: ByteArray
) {
    fun encode(): ByteArray {
        val idBytes = identityId.toByteArray(StandardCharsets.UTF_8)
        return ByteBuffer.allocate(4 + idBytes.size + 4 + commitMac.size)
            .order(ByteOrder.BIG_ENDIAN)
            .putInt(idBytes.size).put(idBytes)
            .putInt(commitMac.size).put(commitMac)
            .array()
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PairCommitPayload) return false
        return identityId == other.identityId && commitMac.contentEquals(other.commitMac)
    }

    override fun hashCode(): Int = 31 * identityId.hashCode() + commitMac.contentHashCode()

    companion object {
        fun decode(bytes: ByteArray): PairCommitPayload {
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
            val idLen = if (buf.remaining() >= 4) buf.getInt() else throw ProtocolFormatException("Truncated PairCommit")
            if (idLen < 0 || idLen > buf.remaining()) throw ProtocolFormatException("Invalid PairCommit id length")
            val idBytes = ByteArray(idLen).also { buf.get(it) }
            val macLen = if (buf.remaining() >= 4) buf.getInt() else throw ProtocolFormatException("Truncated PairCommit mac")
            if (macLen < 0 || macLen > buf.remaining()) throw ProtocolFormatException("Invalid PairCommit mac length")
            val mac = ByteArray(macLen).also { buf.get(it) }
            return PairCommitPayload(String(idBytes, StandardCharsets.UTF_8), mac)
        }
    }
}

/**
 * Silent reconnection mutual authentication message (v2).
 * Carries stable application-layer identity, fresh ephemeral ECDH public key, fresh 16-byte nonce,
 * and an HMAC-SHA256 proof computed with the persistent masterPairKey.
 */
data class SessionAuthPayload(
    val identityId: String,
    val displayName: String,
    val ephemeralPublicKeyDer: ByteArray,
    val nonce: ByteArray,
    val proofMac: ByteArray
) {
    fun encode(): ByteArray {
        val idBytes = identityId.toByteArray(StandardCharsets.UTF_8)
        val nameBytes = displayName.toByteArray(StandardCharsets.UTF_8)
        val total = 4 + idBytes.size + 4 + nameBytes.size + 4 + ephemeralPublicKeyDer.size + 4 + nonce.size + 4 + proofMac.size
        return ByteBuffer.allocate(total)
            .order(ByteOrder.BIG_ENDIAN)
            .putInt(idBytes.size).put(idBytes)
            .putInt(nameBytes.size).put(nameBytes)
            .putInt(ephemeralPublicKeyDer.size).put(ephemeralPublicKeyDer)
            .putInt(nonce.size).put(nonce)
            .putInt(proofMac.size).put(proofMac)
            .array()
    }

    fun encodeWithExtension(extension: SessionAuthTrailingExtension): ByteArray =
        encode() + extension.encode()

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SessionAuthPayload) return false
        return identityId == other.identityId &&
            displayName == other.displayName &&
            ephemeralPublicKeyDer.contentEquals(other.ephemeralPublicKeyDer) &&
            nonce.contentEquals(other.nonce) &&
            proofMac.contentEquals(other.proofMac)
    }

    override fun hashCode(): Int {
        var r = identityId.hashCode()
        r = 31 * r + displayName.hashCode()
        r = 31 * r + ephemeralPublicKeyDer.contentHashCode()
        r = 31 * r + nonce.contentHashCode()
        r = 31 * r + proofMac.contentHashCode()
        return r
    }

    companion object {
        fun decode(bytes: ByteArray): SessionAuthPayload {
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
            val id = String(readBytes(buf), StandardCharsets.UTF_8)
            val name = String(readBytes(buf), StandardCharsets.UTF_8)
            val pub = readBytes(buf)
            val nonce = readBytes(buf)
            val mac = readBytes(buf)
            return SessionAuthPayload(id, name, pub, nonce, mac)
        }

        private fun readBytes(buf: ByteBuffer): ByteArray {
            if (buf.remaining() < 4) throw ProtocolFormatException("Truncated SessionAuthPayload")
            val len = buf.getInt()
            if (len < 0 || len > buf.remaining()) throw ProtocolFormatException("Invalid SessionAuthPayload field length: $len")
            return ByteArray(len).also { buf.get(it) }
        }
    }
}

data class AuthRejectedPayload(
    val reasonCode: Int,
    val message: String
) {
    fun encode(): ByteArray {
        val msgBytes = message.toByteArray(StandardCharsets.UTF_8)
        return ByteBuffer.allocate(4 + 4 + msgBytes.size)
            .order(ByteOrder.BIG_ENDIAN)
            .putInt(reasonCode)
            .putInt(msgBytes.size)
            .put(msgBytes)
            .array()
    }

    companion object {
        const val REASON_UNKNOWN_PEER = 1
        const val REASON_INVALID_PROOF = 2
        const val REASON_PAIRING_CANCELLED = 3
        const val REASON_KEY_MISMATCH = 4
        const val REASON_STORAGE_FAILURE = 5

        fun decode(bytes: ByteArray): AuthRejectedPayload {
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
            if (buf.remaining() < 8) throw ProtocolFormatException("Truncated AuthRejectedPayload")
            val code = buf.getInt()
            val len = buf.getInt()
            if (len < 0 || len > buf.remaining()) throw ProtocolFormatException("Invalid AuthRejected message length")
            val arr = ByteArray(len).also { buf.get(it) }
            return AuthRejectedPayload(code, String(arr, StandardCharsets.UTF_8))
        }
    }
}
