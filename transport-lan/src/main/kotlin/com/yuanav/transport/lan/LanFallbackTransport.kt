/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.transport.lan

import com.yuanav.protocol.HeadunitPairingAndAuthServer
import com.yuanav.protocol.MessageType
import com.yuanav.protocol.MobilePairingAndAuthClient
import com.yuanav.protocol.ReliableEncryptedChannel
import com.yuanav.protocol.SendResult
import com.yuanav.protocol.SessionAuthOutcome
import com.yuanav.protocol.SessionRole
import com.yuanav.protocol.ShareLinkPayload
import com.yuanav.protocol.TrustedPeerCredential
import com.yuanav.protocol.WireEnvelope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket

/**
 * Optional LAN TCP fallback server (Wire Protocol v2).
 * Reuses the exact same permanent masterPairKey, atomic PAIR_COMMIT, and silent mutual reconnection
 * protocol as BLE GATT, while remaining explicitly labeled as non-BLE fallback.
 */
class LanHeadunitFallbackServer(
    private val headunitIdentityId: String,
    private val headunitDisplayName: String,
    private val port: Int = LanFallbackInfo.DEFAULT_PORT,
    private val lookupTrustedPeer: (mobileIdentityId: String) -> TrustedPeerCredential?,
    private val onPairingPending: (peerIdentityId: String, peerName: String, sasCode: String, masterPairKey: ByteArray, decide: (Boolean) -> Unit) -> Unit,
    private val onShareLinkReceived: (peerIdentityId: String, payload: ShareLinkPayload, isDuplicate: Boolean) -> Unit,
    private val onStatus: (String) -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val authServer = HeadunitPairingAndAuthServer(headunitIdentityId, headunitDisplayName, lookupTrustedPeer)
    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null

    fun start(): Int {
        stop()
        val ss = ServerSocket(port)
        serverSocket = ss
        val boundPort = ss.localPort
        onStatus("LAN 備援 v2 已啟動 (TCP:$boundPort) — 非 BLE 原始需求")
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
            s.soTimeout = 50_000
            val input = DataInputStream(s.getInputStream())
            val output = DataOutputStream(s.getOutputStream())
            val mode = input.readByte().toInt()

            if (mode == MODE_FIRST_PAIRING_V2) {
                val initEnv = readFrame(input)?.let { WireEnvelope.decode(it) } ?: return
                if (initEnv.type != MessageType.HANDSHAKE_INIT) return
                val pending = authServer.handleFirstPairInit(initEnv)
                writeFrame(output, pending.respEnvelope.encode())

                val decisionDeferred = CompletableDeferred<Boolean>()
                onPairingPending(
                    pending.mobileIdentityId,
                    pending.mobileDisplayName,
                    pending.material.initialSessionKeys.sasCode,
                    pending.material.masterPairKey
                ) { approved -> decisionDeferred.complete(approved) }

                val commitEnv = readFrame(input)?.let { WireEnvelope.decode(it) } ?: return
                val approved = withTimeoutOrNull(45_000L) { decisionDeferred.await() } == true
                val (_, ackOrReject) = authServer.verifyAndAckPairCommit(pending, commitEnv, approved)
                writeFrame(output, ackOrReject.encode())
                return
            }

            if (mode == MODE_SILENT_AUTH_DATA_V2) {
                val authInit = readFrame(input)?.let { WireEnvelope.decode(it) } ?: return
                if (authInit.type != MessageType.SESSION_AUTH_INIT) return
                val (pending, respOrReject) = authServer.handleSilentAuthInit(authInit)
                writeFrame(output, respOrReject.encode())
                if (pending == null) return

                val confirmEnv = readFrame(input)?.let { WireEnvelope.decode(it) } ?: return
                val outcome = authServer.verifySilentAuthConfirm(pending, confirmEnv)
                if (outcome !is SessionAuthOutcome.Authenticated) return

                val channel = ReliableEncryptedChannel(
                    role = SessionRole.HEADUNIT,
                    sessionKeys = outcome.freshSessionKeys,
                    maxTransportFrameBytes = { 512 },
                    sendRawChunk = { chunk ->
                        synchronized(output) {
                            writeFrame(output, chunk)
                        }
                    }
                )
                s.soTimeout = 10_000
                while (true) {
                    val frame = readFrame(input) ?: break
                    val msg = channel.onRawChunkReceived(frame)
                    if (msg != null && msg.type == MessageType.SHARE_LINK) {
                        onShareLinkReceived(outcome.peerIdentityId, ShareLinkPayload.decode(msg.plaintext), msg.isDuplicate)
                    }
                }
            }
        }
    }

    private fun readFrame(input: DataInputStream): ByteArray? {
        val len = try {
            input.readInt()
        } catch (_: Exception) {
            return null
        }
        if (len <= 0 || len > 16_384) return null
        return ByteArray(len).also { input.readFully(it) }
    }

    private fun writeFrame(output: DataOutputStream, bytes: ByteArray) {
        output.writeInt(bytes.size)
        output.write(bytes)
        output.flush()
    }

    companion object {
        const val MODE_FIRST_PAIRING_V2 = 10
        const val MODE_SILENT_AUTH_DATA_V2 = 11
    }
}

data class LanFirstPairResult(
    val headunitIdentityId: String,
    val headunitDisplayName: String,
    val sasCode: String,
    val masterPairKey: ByteArray,
    val confirmAndCommit: suspend () -> Boolean
)

class LanMobileFallbackClient(
    private val mobileIdentityId: String,
    private val mobileDisplayName: String
) {
    private val authClient = MobilePairingAndAuthClient(mobileIdentityId, mobileDisplayName)

    suspend fun startFirstPairOverLan(
        host: String,
        port: Int = LanFallbackInfo.DEFAULT_PORT
    ): LanFirstPairResult? = withContext(Dispatchers.IO) {
        val socket = Socket()
        socket.connect(InetSocketAddress(host, port), 5_000)
        socket.soTimeout = 50_000
        val out = DataOutputStream(socket.getOutputStream())
        val inp = DataInputStream(socket.getInputStream())
        out.writeByte(LanHeadunitFallbackServer.MODE_FIRST_PAIRING_V2)

        val pending = authClient.startFirstTimePairing(System.currentTimeMillis())
        val initBytes = pending.initEnvelope.encode()
        out.writeInt(initBytes.size)
        out.write(initBytes)
        out.flush()

        val respLen = inp.readInt()
        if (respLen <= 0 || respLen > 16_384) {
            socket.close()
            return@withContext null
        }
        val respBytes = ByteArray(respLen).also { inp.readFully(it) }
        val computed = authClient.processFirstPairResponse(pending, WireEnvelope.decode(respBytes))

        LanFirstPairResult(
            headunitIdentityId = computed.headunitIdentityId,
            headunitDisplayName = computed.headunitDisplayName,
            sasCode = computed.material.initialSessionKeys.sasCode,
            masterPairKey = computed.material.masterPairKey,
            confirmAndCommit = {
                withContext(Dispatchers.IO) {
                    socket.use {
                        val commitBytes = computed.commitEnvelope.encode()
                        out.writeInt(commitBytes.size)
                        out.write(commitBytes)
                        out.flush()
                        val ackLen = inp.readInt()
                        if (ackLen <= 0 || ackLen > 16_384) return@withContext false
                        val ackBytes = ByteArray(ackLen).also { inp.readFully(it) }
                        authClient.verifyPairCommitAck(computed, WireEnvelope.decode(ackBytes))
                    }
                }
            }
        )
    }

    /**
     * Silent mutual authentication + fresh forward-secret session keys over LAN fallback (ZERO SAS).
     */
    suspend fun sendShareLinkOverLan(
        host: String,
        port: Int = LanFallbackInfo.DEFAULT_PORT,
        trustedPeer: TrustedPeerCredential,
        payload: ShareLinkPayload
    ): SendResult = withContext(Dispatchers.IO) {
        try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(host, port), 5_000)
                socket.soTimeout = 5_000
                val out = DataOutputStream(socket.getOutputStream())
                val inp = DataInputStream(socket.getInputStream())
                out.writeByte(LanHeadunitFallbackServer.MODE_SILENT_AUTH_DATA_V2)

                val pending = authClient.startSilentReconnectAuth(trustedPeer, System.currentTimeMillis())
                val initBytes = pending.initEnvelope.encode()
                out.writeInt(initBytes.size)
                out.write(initBytes)
                out.flush()

                val respLen = inp.readInt()
                if (respLen <= 0 || respLen > 16_384) return@withContext SendResult.Failed("無效的驗證回應")
                val respBytes = ByteArray(respLen).also { inp.readFully(it) }
                val (outcome, confirmEnv) = authClient.finishSilentReconnectAuth(pending, WireEnvelope.decode(respBytes))
                if (outcome !is SessionAuthOutcome.Authenticated || confirmEnv == null) {
                    val reason = (outcome as? SessionAuthOutcome.Rejected)?.detail ?: "驗證失敗"
                    return@withContext SendResult.Failed("LAN 備援雙向驗證失敗：$reason")
                }

                val confirmBytes = confirmEnv.encode()
                out.writeInt(confirmBytes.size)
                out.write(confirmBytes)
                out.flush()

                val channel = ReliableEncryptedChannel(
                    role = SessionRole.MOBILE,
                    sessionKeys = outcome.freshSessionKeys,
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
                        val buf = ByteArray(len).also { inp.readFully(it) }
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
