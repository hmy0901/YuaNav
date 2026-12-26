/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.transport.lan

import com.yuanav.protocol.EnvelopeFlags
import com.yuanav.protocol.FrameFragmenter
import com.yuanav.protocol.HandshakePayload
import com.yuanav.protocol.MessageType
import com.yuanav.protocol.ProtocolCrypto
import com.yuanav.protocol.ReliableEncryptedChannel
import com.yuanav.protocol.SendResult
import com.yuanav.protocol.SessionKeys
import com.yuanav.protocol.SessionRole
import com.yuanav.protocol.ShareLinkPayload
import com.yuanav.protocol.WireEnvelope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicInteger

/**
 * Optional LAN TCP fallback server for headunits whose BLE Peripheral hardware is disabled by MCU.
 * Reuses the exact same ECDH P-256 + HKDF-SHA256 + AES-256-GCM + SAS wire protocol as BLE.
 */
class LanHeadunitFallbackServer(
    private val headunitDeviceId: String,
    private val headunitDisplayName: String,
    private val port: Int = LanFallbackInfo.DEFAULT_PORT,
    private val resolveAuthorizedPeerKeys: (peerId: String) -> SessionKeys?,
    private val onPairingPending: (peerId: String, peerName: String, sasCode: String, keys: SessionKeys) -> Unit,
    private val onShareLinkReceived: (peerId: String, payload: ShareLinkPayload, isDuplicate: Boolean) -> Unit,
    private val onStatus: (String) -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null
    private val transferSeq = AtomicInteger(1)

    fun start(): Int {
        stop()
        val ss = ServerSocket(port)
        serverSocket = ss
        val boundPort = ss.localPort
        onStatus("LAN 備援已啟動 (TCP:$boundPort) — 非 BLE 原始需求")
        acceptJob = scope.launch {
            while (isActive && !ss.isClosed) {
                val client = try {
                    ss.accept()
                } catch (_: Exception) {
                    break
                }
                launch { handleClient(client) }
            }
        }
        return boundPort
    }

    fun stop() {
        acceptJob?.cancel()
        acceptJob = null
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        serverSocket = null
    }

    private suspend fun handleClient(socket: Socket) {
        socket.use { s ->
            s.soTimeout = 10_000
            val input = DataInputStream(s.getInputStream())
            val output = DataOutputStream(s.getOutputStream())
            val peerId = input.readUTF()
            val mode = input.readByte().toInt()

            if (mode == MODE_PAIRING) {
                val len = input.readInt()
                if (len <= 0 || len > 16_384) return
                val raw = ByteArray(len)
                input.readFully(raw)
                val env = WireEnvelope.decode(raw)
                if (env.type != MessageType.HANDSHAKE_INIT) return
                val init = HandshakePayload.decode(env.payload)
                val kp = ProtocolCrypto.generateEcdhKeyPair()
                val nonce = ProtocolCrypto.generateNonce(16)
                val shared = ProtocolCrypto.computeEcdhSharedSecret(kp.private, init.publicKeyDer)
                val keys = ProtocolCrypto.deriveSessionKeys(
                    shared,
                    init.publicKeyDer,
                    kp.public.encoded,
                    init.nonce,
                    nonce
                )
                val resp = WireEnvelope(
                    flags = EnvelopeFlags.CONTROL,
                    type = MessageType.HANDSHAKE_RESP,
                    messageId = env.messageId,
                    counter = 0L,
                    payload = HandshakePayload(headunitDeviceId, headunitDisplayName, kp.public.encoded, nonce).encode()
                ).encode()
                output.writeInt(resp.size)
                output.write(resp)
                output.flush()
                onPairingPending(peerId, init.displayName, keys.sasCode, keys)
                return
            }

            if (mode == MODE_ENCRYPTED_DATA) {
                val keys = resolveAuthorizedPeerKeys(peerId) ?: return
                val channel = ReliableEncryptedChannel(
                    role = SessionRole.HEADUNIT,
                    sessionKeys = keys,
                    maxTransportFrameBytes = { 512 },
                    sendRawChunk = { chunk ->
                        synchronized(output) {
                            output.writeInt(chunk.size)
                            output.write(chunk)
                            output.flush()
                        }
                    }
                )
                while (true) {
                    val frameLen = try {
                        input.readInt()
                    } catch (_: Exception) {
                        break
                    }
                    if (frameLen <= 0 || frameLen > 4096) break
                    val frame = ByteArray(frameLen)
                    input.readFully(frame)
                    val msg = channel.onRawChunkReceived(frame)
                    if (msg != null && msg.type == MessageType.SHARE_LINK) {
                        onShareLinkReceived(peerId, ShareLinkPayload.decode(msg.plaintext), msg.isDuplicate)
                    }
                }
            }
        }
    }

    companion object {
        const val MODE_PAIRING = 1
        const val MODE_ENCRYPTED_DATA = 2
    }
}

class LanMobileFallbackClient(
    private val mobileDeviceId: String,
    private val mobileDisplayName: String
) {
    suspend fun pairOverLan(host: String, port: Int = LanFallbackInfo.DEFAULT_PORT): Pair<String, SessionKeys>? =
        withContext(Dispatchers.IO) {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(host, port), 5_000)
                socket.soTimeout = 5_000
                val out = DataOutputStream(socket.getOutputStream())
                val inp = DataInputStream(socket.getInputStream())
                out.writeUTF(mobileDeviceId)
                out.writeByte(LanHeadunitFallbackServer.MODE_PAIRING)

                val kp = ProtocolCrypto.generateEcdhKeyPair()
                val nonce = ProtocolCrypto.generateNonce(16)
                val env = WireEnvelope(
                    flags = EnvelopeFlags.CONTROL,
                    type = MessageType.HANDSHAKE_INIT,
                    messageId = System.currentTimeMillis(),
                    counter = 0L,
                    payload = HandshakePayload(mobileDeviceId, mobileDisplayName, kp.public.encoded, nonce).encode()
                ).encode()
                out.writeInt(env.size)
                out.write(env)
                out.flush()

                val respLen = inp.readInt()
                if (respLen <= 0 || respLen > 16_384) return@withContext null
                val respBytes = ByteArray(respLen)
                inp.readFully(respBytes)
                val respEnv = WireEnvelope.decode(respBytes)
                if (respEnv.type != MessageType.HANDSHAKE_RESP) return@withContext null
                val resp = HandshakePayload.decode(respEnv.payload)
                val shared = ProtocolCrypto.computeEcdhSharedSecret(kp.private, resp.publicKeyDer)
                val keys = ProtocolCrypto.deriveSessionKeys(
                    shared,
                    kp.public.encoded,
                    resp.publicKeyDer,
                    nonce,
                    resp.nonce
                )
                resp.displayName to keys
            }
        }

    suspend fun sendShareLinkOverLan(
        host: String,
        port: Int = LanFallbackInfo.DEFAULT_PORT,
        sessionKeys: SessionKeys,
        payload: ShareLinkPayload
    ): SendResult = withContext(Dispatchers.IO) {
        try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(host, port), 5_000)
                socket.soTimeout = 5_000
                val out = DataOutputStream(socket.getOutputStream())
                val inp = DataInputStream(socket.getInputStream())
                out.writeUTF(mobileDeviceId)
                out.writeByte(LanHeadunitFallbackServer.MODE_ENCRYPTED_DATA)
                out.flush()

                val channel = ReliableEncryptedChannel(
                    role = SessionRole.MOBILE,
                    sessionKeys = sessionKeys,
                    maxTransportFrameBytes = { 512 },
                    sendRawChunk = { chunk ->
                        synchronized(out) {
                            out.writeInt(chunk.size)
                            out.write(chunk)
                            out.flush()
                        }
                    },
                    ackTimeoutMs = 3_000L,
                    maxRetries = 3
                )
                val readerJob = launch {
                    while (isActive) {
                        val len = try {
                            inp.readInt()
                        } catch (_: Exception) {
                            break
                        }
                        if (len <= 0 || len > 4096) break
                        val buf = ByteArray(len)
                        inp.readFully(buf)
                        channel.onRawChunkReceived(buf)
                    }
                }
                val result = channel.sendShareLink(payload)
                readerJob.cancel()
                result
            }
        } catch (e: Exception) {
            SendResult.Failed("LAN 備援傳送失敗：${e.message}", e)
        }
    }
}
