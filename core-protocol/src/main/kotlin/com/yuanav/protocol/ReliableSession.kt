/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.protocol

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Combined anti-replay counter window + bounded LRU message-ID deduplication store.
 */
class ReplayAndDedupGuard(
    private val maxDedupEntries: Int = 256,
    private val replayWindowSize: Int = 64
) {
    enum class CheckResult {
        ACCEPTED,
        DUPLICATE_MESSAGE_ID,
        REJECTED_REPLAY_COUNTER
    }

    private var highestCounter: Long = -1L
    private var replayBitmap: Long = 0L

    private val seenMessageIds = object : LinkedHashMap<Long, AckPayload>(maxDedupEntries, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, AckPayload>?): Boolean =
            size > maxDedupEntries
    }

    @Synchronized
    fun checkAndRecord(messageId: Long, counter: Long): Pair<CheckResult, AckPayload?> {
        val cachedAck = seenMessageIds[messageId]
        if (cachedAck != null) {
            return CheckResult.DUPLICATE_MESSAGE_ID to cachedAck
        }
        if (counter < 0L) {
            return CheckResult.REJECTED_REPLAY_COUNTER to null
        }

        if (highestCounter < 0L) {
            highestCounter = counter
            replayBitmap = 1L
        } else if (counter > highestCounter) {
            val shift = counter - highestCounter
            replayBitmap = if (shift >= replayWindowSize) {
                1L
            } else {
                (replayBitmap shl shift.toInt()) or 1L
            }
            highestCounter = counter
        } else {
            val diff = highestCounter - counter
            if (diff >= replayWindowSize) {
                return CheckResult.REJECTED_REPLAY_COUNTER to null
            }
            val mask = 1L shl diff.toInt()
            if ((replayBitmap and mask) != 0L) {
                return CheckResult.REJECTED_REPLAY_COUNTER to null
            }
            replayBitmap = replayBitmap or mask
        }

        return CheckResult.ACCEPTED to null
    }

    @Synchronized
    fun recordAck(messageId: Long, ack: AckPayload) {
        seenMessageIds[messageId] = ack
    }
}

enum class SessionRole {
    MOBILE,
    HEADUNIT
}

sealed class SendResult {
    data class Acked(val ack: AckPayload, val attempts: Int) : SendResult()
    data class TimedOut(val messageId: Long, val attempts: Int) : SendResult()
    data class Failed(val reason: String, val cause: Throwable? = null) : SendResult()
}

data class DecryptedMessage(
    val type: MessageType,
    val messageId: Long,
    val counter: Long,
    val plaintext: ByteArray,
    val isDuplicate: Boolean
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is DecryptedMessage) return false
        return type == other.type &&
            messageId == other.messageId &&
            counter == other.counter &&
            plaintext.contentEquals(other.plaintext) &&
            isDuplicate == other.isDuplicate
    }

    override fun hashCode(): Int {
        var r = type.hashCode()
        r = 31 * r + messageId.hashCode()
        r = 31 * r + counter.hashCode()
        r = 31 * r + plaintext.contentHashCode()
        r = 31 * r + isDuplicate.hashCode()
        return r
    }
}

/**
 * Reliable, encrypted, fragmented session channel running over any chunk-based transport (BLE GATT or LAN).
 */
class ReliableEncryptedChannel(
    private val role: SessionRole,
    private val sessionKeys: SessionKeys,
    private val maxTransportFrameBytes: () -> Int = { ProtocolConstants.MIN_BLE_ATT_PAYLOAD_BYTES },
    private val sendRawChunk: suspend (ByteArray) -> Unit,
    private val ackTimeoutMs: Long = 2_000L,
    private val maxRetries: Int = 3,
    private val retryBackoffMs: Long = 250L,
    private val maxClockSkewMs: Long = 5 * 60_000L,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val onControlOrMetadataReceived: suspend (MessageType, ByteArray) -> Int =
        { _, _ -> AckPayload.STATUS_METADATA_UNAUTHORIZED }
) {
    private val txCounter = AtomicLong(1L)
    private val msgIdGenerator = AtomicLong((clockMs() and 0xFFFFFFL) shl 20)
    private val transferIdGen = AtomicInteger(1)
    private val reassembler = ChunkReassembler(clockMs = clockMs)
    private val replayGuard = ReplayAndDedupGuard()
    private val pendingAcks = ConcurrentHashMap<Long, CompletableDeferred<AckPayload>>()
    private val sendMutex = Mutex()

    private val txKey: ByteArray
        get() = if (role == SessionRole.MOBILE) sessionKeys.mobileToHeadunitKey else sessionKeys.headunitToMobileKey
    private val txSalt: ByteArray
        get() = if (role == SessionRole.MOBILE) sessionKeys.ivSaltMobileToHeadunit else sessionKeys.ivSaltHeadunitToMobile
    private val rxKey: ByteArray
        get() = if (role == SessionRole.MOBILE) sessionKeys.headunitToMobileKey else sessionKeys.mobileToHeadunitKey
    private val rxSalt: ByteArray
        get() = if (role == SessionRole.MOBILE) sessionKeys.ivSaltHeadunitToMobile else sessionKeys.ivSaltMobileToHeadunit

    suspend fun sendEncryptedReliable(type: MessageType, plaintext: ByteArray): SendResult {
        val metadataMessage = type == MessageType.PEER_METADATA_UPDATE || type == MessageType.PEER_METADATA_SYNC
        val pendingMessageIds = mutableListOf<Long>()
        var messageId = 0L
        var envelope: WireEnvelope? = null
        var deferred: CompletableDeferred<AckPayload>? = null
        var createFreshEnvelope = true
        try {
            for (attempt in 1..maxRetries) {
                if (createFreshEnvelope) {
                    messageId = msgIdGenerator.incrementAndGet()
                    val counter = txCounter.getAndIncrement()
                    val flags = (EnvelopeFlags.ENCRYPTED.toInt() or EnvelopeFlags.ACK_REQUIRED.toInt()).toByte()
                    val aad = ProtocolCrypto.buildEnvelopeAad(
                        ProtocolConstants.PROTOCOL_VERSION,
                        flags,
                        type,
                        messageId,
                        counter
                    )
                    val ciphertext = ProtocolCrypto.encryptAesGcm(txKey, txSalt, counter, plaintext, aad)
                    envelope = WireEnvelope(
                        flags = flags,
                        type = type,
                        messageId = messageId,
                        counter = counter,
                        payload = ciphertext
                    )
                    deferred = CompletableDeferred<AckPayload>()
                    pendingAcks[messageId] = deferred!!
                    pendingMessageIds += messageId
                    createFreshEnvelope = false
                }
                val transferId = transferIdGen.getAndIncrement() and 0xFF
                val chunks = FrameFragmenter.fragment(envelope!!.encode(), transferId, maxTransportFrameBytes())
                sendMutex.withLock {
                    for (chunk in chunks) sendRawChunk(chunk.encode())
                }
                val ack = withTimeoutOrNull(ackTimeoutMs) { deferred!!.await() }
                if (ack != null) {
                    if (metadataMessage && ack.statusCode == AckPayload.STATUS_BAD_FORMAT && attempt < maxRetries) {
                        createFreshEnvelope = true
                        continue
                    }
                    return SendResult.Acked(ack, attempt)
                }
                if (attempt < maxRetries) {
                    delay(retryBackoffMs * attempt)
                }
            }
            return SendResult.TimedOut(messageId, maxRetries)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            return SendResult.Failed(e.message ?: "Transport send failure", e)
        } finally {
            pendingMessageIds.forEach { pendingAcks.remove(it) }
        }
    }

    suspend fun sendShareLink(payload: ShareLinkPayload): SendResult =
        sendEncryptedReliable(MessageType.SHARE_LINK, payload.encode())

    suspend fun sendPeerMetadataUpdate(payload: PeerMetadataPayload): SendResult =
        sendEncryptedReliable(MessageType.PEER_METADATA_UPDATE, payload.encode())

    suspend fun sendPeerMetadataSync(payload: PeerMetadataPayload): SendResult =
        sendEncryptedReliable(MessageType.PEER_METADATA_SYNC, payload.encode())

    suspend fun sendCapabilityProbe(nonce: Int = StatusPingCapabilityCodec.newNonce()): SendResult =
        sendEncryptedReliable(
            MessageType.STATUS_PING,
            StatusPingCapabilityCodec.encodeRequest(nonce)
        )

    /**
     * Feeds an incoming raw transport chunk. When a complete encrypted envelope is reassembled:
     * - ACKs complete pending outbound sends.
     * - Data messages are decrypted, anti-replay verified, deduplicated, auto-ACKed, and returned.
     */
    suspend fun onRawChunkReceived(rawChunk: ByteArray): DecryptedMessage? {
        val assembled = reassembler.onChunk(rawChunk) ?: return null
        val envelope = WireEnvelope.decode(assembled)

        val isEncrypted = (envelope.flags.toInt() and EnvelopeFlags.ENCRYPTED.toInt()) != 0
        if (!isEncrypted) {
            throw SecurityException("Unencrypted frame rejected on encrypted channel")
        }

        val aad = ProtocolCrypto.buildEnvelopeAad(
            envelope.version,
            envelope.flags,
            envelope.type,
            envelope.messageId,
            envelope.counter
        )
        val plaintext = ProtocolCrypto.decryptAesGcm(
            rxKey,
            rxSalt,
            envelope.counter,
            envelope.payload,
            aad
        )

        if (envelope.type == MessageType.ACK || envelope.type == MessageType.NACK) {
            val ack = AckPayload.decode(plaintext)
            pendingAcks[ack.ackedMessageId]?.complete(ack)
            return null
        }

        val (checkResult, cachedAck) = replayGuard.checkAndRecord(envelope.messageId, envelope.counter)
        when (checkResult) {
            ReplayAndDedupGuard.CheckResult.DUPLICATE_MESSAGE_ID -> {
                val ackToResend = cachedAck ?: AckPayload(envelope.messageId, AckPayload.STATUS_DUPLICATE, "duplicate")
                sendEncryptedAck(ackToResend)
                return DecryptedMessage(envelope.type, envelope.messageId, envelope.counter, plaintext, isDuplicate = true)
            }
            ReplayAndDedupGuard.CheckResult.REJECTED_REPLAY_COUNTER -> {
                sendEncryptedAck(AckPayload(envelope.messageId, AckPayload.STATUS_REJECTED_REPLAY, "replay"))
                throw SecurityException("Replay detected for counter=${envelope.counter}, messageId=${envelope.messageId}")
            }
            ReplayAndDedupGuard.CheckResult.ACCEPTED -> {
                if (envelope.type == MessageType.SHARE_LINK) {
                    val share = ShareLinkPayload.decode(plaintext)
                    val skew = kotlin.math.abs(clockMs() - share.sentAtEpochMs)
                    if (skew > maxClockSkewMs) {
                        sendEncryptedAck(AckPayload(envelope.messageId, AckPayload.STATUS_REJECTED_REPLAY, "stale_timestamp"))
                        throw SecurityException("Stale SHARE_LINK timestamp skew=${skew}ms")
                    }
                }
                val status = if (envelope.type == MessageType.PEER_METADATA_UPDATE ||
                    envelope.type == MessageType.PEER_METADATA_SYNC
                ) {
                    try {
                        onControlOrMetadataReceived(envelope.type, plaintext)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        AckPayload.STATUS_BAD_FORMAT
                    }
                } else {
                    AckPayload.STATUS_OK
                }
                val ack = AckPayload(envelope.messageId, status, if (status == AckPayload.STATUS_OK) "ok" else "metadata_rejected")
                replayGuard.recordAck(envelope.messageId, ack)
                if ((envelope.flags.toInt() and EnvelopeFlags.ACK_REQUIRED.toInt()) != 0) {
                    sendEncryptedAck(ack)
                }
                return DecryptedMessage(envelope.type, envelope.messageId, envelope.counter, plaintext, isDuplicate = false)
            }
        }
    }

    private suspend fun sendEncryptedAck(ack: AckPayload) {
        val messageId = msgIdGenerator.incrementAndGet()
        val counter = txCounter.getAndIncrement()
        val flags = (EnvelopeFlags.ENCRYPTED.toInt() or EnvelopeFlags.CONTROL.toInt()).toByte()
        val aad = ProtocolCrypto.buildEnvelopeAad(
            ProtocolConstants.PROTOCOL_VERSION,
            flags,
            MessageType.ACK,
            messageId,
            counter
        )
        val ciphertext = ProtocolCrypto.encryptAesGcm(txKey, txSalt, counter, ack.encode(), aad)
        val envelope = WireEnvelope(
            flags = flags,
            type = MessageType.ACK,
            messageId = messageId,
            counter = counter,
            payload = ciphertext
        )
        val chunks = FrameFragmenter.fragment(
            envelope.encode(),
            transferIdGen.getAndIncrement() and 0xFF,
            maxTransportFrameBytes()
        )
        sendMutex.withLock {
            for (chunk in chunks) {
                sendRawChunk(chunk.encode())
            }
        }
    }
}
