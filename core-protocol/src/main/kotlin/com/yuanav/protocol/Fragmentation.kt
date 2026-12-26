/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.protocol

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Transport-layer chunk frame engineered to fit inside the minimum BLE GATT ATT payload (20 bytes).
 * Layout:
 * [0]    CHUNK_MAGIC (0xA5)
 * [1]    transferId (UByte)
 * [2..3] chunkIndex (UShort)
 * [4..5] chunkCount (UShort)
 * [6..]  data bytes (1..maxChunkPayload)
 */
data class TransportChunk(
    val transferId: Int,
    val chunkIndex: Int,
    val chunkCount: Int,
    val data: ByteArray
) {
    fun encode(): ByteArray {
        val out = ByteArray(ProtocolConstants.CHUNK_HEADER_SIZE + data.size)
        val buf = ByteBuffer.wrap(out).order(ByteOrder.BIG_ENDIAN)
        buf.put(ProtocolConstants.CHUNK_MAGIC)
        buf.put((transferId and 0xFF).toByte())
        buf.putShort(chunkIndex.toShort())
        buf.putShort(chunkCount.toShort())
        buf.put(data)
        return out
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is TransportChunk) return false
        return transferId == other.transferId &&
            chunkIndex == other.chunkIndex &&
            chunkCount == other.chunkCount &&
            data.contentEquals(other.data)
    }

    override fun hashCode(): Int {
        var r = transferId
        r = 31 * r + chunkIndex
        r = 31 * r + chunkCount
        r = 31 * r + data.contentHashCode()
        return r
    }

    companion object {
        fun decode(bytes: ByteArray): TransportChunk {
            if (bytes.size <= ProtocolConstants.CHUNK_HEADER_SIZE) {
                throw ProtocolFormatException("Chunk too short: ${bytes.size}")
            }
            if (bytes[0] != ProtocolConstants.CHUNK_MAGIC) {
                throw ProtocolFormatException("Invalid chunk magic")
            }
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
            buf.position(1)
            val transferId = buf.get().toInt() and 0xFF
            val chunkIndex = buf.getShort().toInt() and 0xFFFF
            val chunkCount = buf.getShort().toInt() and 0xFFFF
            if (chunkCount <= 0 || chunkIndex >= chunkCount) {
                throw ProtocolFormatException("Invalid chunk bounds: $chunkIndex/$chunkCount")
            }
            val data = bytes.copyOfRange(ProtocolConstants.CHUNK_HEADER_SIZE, bytes.size)
            return TransportChunk(transferId, chunkIndex, chunkCount, data)
        }
    }
}

object FrameFragmenter {
    /**
     * Splits an encoded WireEnvelope into transport chunks whose encoded size never exceeds [maxTransportFrameBytes].
     * Defaults to 20 bytes (minimum BLE GATT ATT MTU 23 minus 3-byte ATT header).
     */
    fun fragment(
        encodedEnvelope: ByteArray,
        transferId: Int,
        maxTransportFrameBytes: Int = ProtocolConstants.MIN_BLE_ATT_PAYLOAD_BYTES
    ): List<TransportChunk> {
        require(maxTransportFrameBytes > ProtocolConstants.CHUNK_HEADER_SIZE) {
            "maxTransportFrameBytes ($maxTransportFrameBytes) must exceed chunk header (${ProtocolConstants.CHUNK_HEADER_SIZE})"
        }
        require(encodedEnvelope.isNotEmpty()) { "Cannot fragment empty envelope" }

        val maxDataPerChunk = maxTransportFrameBytes - ProtocolConstants.CHUNK_HEADER_SIZE
        val totalChunks = (encodedEnvelope.size + maxDataPerChunk - 1) / maxDataPerChunk
        require(totalChunks <= 0xFFFF) { "Too many chunks: $totalChunks" }

        val result = ArrayList<TransportChunk>(totalChunks)
        for (i in 0 until totalChunks) {
            val start = i * maxDataPerChunk
            val end = minOf(start + maxDataPerChunk, encodedEnvelope.size)
            result.add(
                TransportChunk(
                    transferId = transferId and 0xFF,
                    chunkIndex = i,
                    chunkCount = totalChunks,
                    data = encodedEnvelope.copyOfRange(start, end)
                )
            )
        }
        return result
    }
}

/**
 * Reassembles out-of-order and duplicate transport chunks with bounded memory and stale timeout eviction.
 */
class ChunkReassembler(
    private val staleTimeoutMs: Long = 15_000L,
    private val maxConcurrentTransfers: Int = 8,
    private val maxAssembledBytes: Int = ProtocolConstants.MAX_PAYLOAD_BYTES + 128,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    private data class AssemblyBuffer(
        val chunkCount: Int,
        val chunks: Array<ByteArray?> = arrayOfNulls(chunkCount),
        var receivedCount: Int = 0,
        var totalBytes: Int = 0,
        var updatedAtMs: Long
    )

    private val active = LinkedHashMap<Int, AssemblyBuffer>()

    @Synchronized
    fun onChunk(rawChunk: ByteArray): ByteArray? {
        val now = clockMs()
        evictStale(now)

        val chunk = TransportChunk.decode(rawChunk)
        val existing = active[chunk.transferId]
        val buffer = if (existing == null || existing.chunkCount != chunk.chunkCount) {
            if (active.size >= maxConcurrentTransfers && !active.containsKey(chunk.transferId)) {
                val oldestKey = active.keys.first()
                active.remove(oldestKey)
            }
            AssemblyBuffer(chunkCount = chunk.chunkCount, updatedAtMs = now).also {
                active[chunk.transferId] = it
            }
        } else {
            existing
        }

        buffer.updatedAtMs = now
        if (buffer.chunks[chunk.chunkIndex] == null) {
            val newTotal = buffer.totalBytes + chunk.data.size
            if (newTotal > maxAssembledBytes) {
                active.remove(chunk.transferId)
                throw ProtocolFormatException("Assembled envelope exceeds max bytes: $newTotal")
            }
            buffer.chunks[chunk.chunkIndex] = chunk.data
            buffer.totalBytes = newTotal
            buffer.receivedCount++
        }

        if (buffer.receivedCount == buffer.chunkCount) {
            active.remove(chunk.transferId)
            val assembled = ByteArray(buffer.totalBytes)
            var offset = 0
            for (part in buffer.chunks) {
                val bytes = part ?: throw ProtocolFormatException("Missing chunk during assembly")
                System.arraycopy(bytes, 0, assembled, offset, bytes.size)
                offset += bytes.size
            }
            return assembled
        }
        return null
    }

    @Synchronized
    fun activeTransferCount(): Int {
        evictStale(clockMs())
        return active.size
    }

    private fun evictStale(now: Long) {
        val it = active.entries.iterator()
        while (it.hasNext()) {
            if (now - it.next().value.updatedAtMs > staleTimeoutMs) {
                it.remove()
            }
        }
    }
}
