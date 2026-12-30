/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.transport.lan

import com.yuanav.protocol.HeadunitPairingAndAuthServer
import com.yuanav.protocol.MessageType
import com.yuanav.protocol.MobilePairingAndAuthClient
import com.yuanav.protocol.AckPayload
import com.yuanav.protocol.PeerCapabilities
import com.yuanav.protocol.PeerMetadataPayload
import com.yuanav.protocol.ReliableEncryptedChannel
import com.yuanav.protocol.SendResult
import com.yuanav.protocol.SessionAuthOutcome
import com.yuanav.protocol.SessionAuthTrailingExtension
import com.yuanav.protocol.SessionRole
import com.yuanav.protocol.ShareLinkPayload
import com.yuanav.protocol.StatusPingCapabilityCodec
import com.yuanav.protocol.StatusPingCapabilityMessage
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
import java.util.concurrent.ConcurrentHashMap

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
    private val onStatus: (String) -> Unit,
    localDisplayNameProvider: (() -> String)? = null,
    private val localMetadataProvider: (() -> SessionAuthTrailingExtension?)? = null,
    private val onPeerMetadata: (peerIdentityId: String, metadata: PeerMetadataPayload) -> Int =
        { _, _ -> AckPayload.STATUS_METADATA_UNAUTHORIZED }
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val authServer = HeadunitPairingAndAuthServer(
        headunitIdentityId,
        headunitDisplayName,
        lookupTrustedPeer,
        localDisplayNameProvider ?: { headunitDisplayName },
        localMetadataProvider
    )
    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null
    private val activeChannels = ConcurrentHashMap<String, ReliableEncryptedChannel>()
    private val metadataCapablePeers = ConcurrentHashMap.newKeySet<String>()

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
        activeChannels.clear()
        metadataCapablePeers.clear()
    }

    fun pushLocalDisplayNameIfConnected() {
        val extension = localMetadataProvider?.invoke() ?: return
        val payload = PeerMetadataPayload(
            extension.displayName, extension.nameRevision, extension.updatedAtEpochMs, extension.capabilitiesMask
        )
        activeChannels.forEach { (peerId, channel) ->
            if (metadataCapablePeers.contains(peerId)) {
                scope.launch { channel.sendPeerMetadataUpdate(payload) }
            }
        }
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
                    },
                    onControlOrMetadataReceived = { _, plaintext ->
                        onPeerMetadata(outcome.peerIdentityId, PeerMetadataPayload.decode(plaintext))
                    }
                )
                val metadataWaiters = ConcurrentHashMap<Int, CompletableDeferred<Int>>()
                activeChannels[outcome.peerIdentityId] = channel
                launchMetadataNegotiation(outcome.peerIdentityId, channel, metadataWaiters)
                s.soTimeout = 10_000
                try {
                    while (true) {
                        val frame = readFrame(input) ?: break
                        val msg = channel.onRawChunkReceived(frame) ?: continue
                        when (msg.type) {
                            MessageType.SHARE_LINK ->
                                onShareLinkReceived(outcome.peerIdentityId, ShareLinkPayload.decode(msg.plaintext), msg.isDuplicate)
                            MessageType.STATUS_PING -> when (val probe = StatusPingCapabilityCodec.decode(msg.plaintext)) {
                                is StatusPingCapabilityMessage.Request -> channel.sendEncryptedReliable(
                                    MessageType.STATUS_PING,
                                    StatusPingCapabilityCodec.encodeResponse(probe.nonce)
                                )
                                is StatusPingCapabilityMessage.Response ->
                                    metadataWaiters[probe.nonce]?.complete(probe.capabilitiesMask)
                                null -> Unit
                            }
                            else -> Unit
                        }
                    }
                } finally {
                    activeChannels.remove(outcome.peerIdentityId, channel)
                    metadataCapablePeers.remove(outcome.peerIdentityId)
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

    private fun launchMetadataNegotiation(
        peerIdentityId: String,
        channel: ReliableEncryptedChannel,
        waiters: ConcurrentHashMap<Int, CompletableDeferred<Int>>
    ) {
        scope.launch {
            repeat(2) {
                val nonce = StatusPingCapabilityCodec.newNonce()
                val waiter = CompletableDeferred<Int>()
                waiters[nonce] = waiter
                val sendJob = launch {
                    channel.sendEncryptedReliable(
                        MessageType.STATUS_PING,
                        StatusPingCapabilityCodec.encodeRequest(nonce)
                    )
                }
                val caps = withTimeoutOrNull(2_000L) { waiter.await() }
                waiters.remove(nonce)
                if (caps != null && (caps and PeerCapabilities.CAP_PEER_METADATA_V1) != 0) {
                    metadataCapablePeers.add(peerIdentityId)
                    val profile = localMetadataProvider?.invoke()
                    if (profile != null) {
                        channel.sendPeerMetadataSync(
                            PeerMetadataPayload(
                                profile.displayName, profile.nameRevision, profile.updatedAtEpochMs,
                                profile.capabilitiesMask
                            )
                        )
                    }
                    return@launch
                }
                sendJob.cancel()
            }
        }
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
    private val mobileDisplayName: String,
    localDisplayNameProvider: (() -> String)? = null,
    private val localMetadataProvider: (() -> SessionAuthTrailingExtension?)? = null,
    private val onPeerMetadata: (peerIdentityId: String, metadata: PeerMetadataPayload) -> Int =
        { _, _ -> AckPayload.STATUS_METADATA_UNAUTHORIZED }
) {
    private val authClient = MobilePairingAndAuthClient(
        mobileIdentityId,
        mobileDisplayName,
        localDisplayNameProvider ?: { mobileDisplayName },
        localMetadataProvider
    )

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
                    maxRetries = 3,
                    onControlOrMetadataReceived = { _, plaintext ->
                        onPeerMetadata(outcome.peerIdentityId, PeerMetadataPayload.decode(plaintext))
                    }
                )
                val metadataWaiters = ConcurrentHashMap<Int, CompletableDeferred<Int>>()
                val readerJob = launch {
                    while (isActive) {
                        val len = try {
                            inp.readInt()
                        } catch (_: Exception) {
                            break
                        }
                        if (len <= 0 || len > 4096) break
                        val buf = ByteArray(len).also { inp.readFully(it) }
                        val msg = try {
                            channel.onRawChunkReceived(buf)
                        } catch (_: Exception) {
                            null
                        } ?: continue
                        if (msg.type == MessageType.STATUS_PING) {
                            when (val probe = StatusPingCapabilityCodec.decode(msg.plaintext)) {
                                is StatusPingCapabilityMessage.Request -> channel.sendEncryptedReliable(
                                    MessageType.STATUS_PING,
                                    StatusPingCapabilityCodec.encodeResponse(probe.nonce)
                                )
                                is StatusPingCapabilityMessage.Response ->
                                    metadataWaiters[probe.nonce]?.complete(probe.capabilitiesMask)
                                else -> Unit
                            }
                        }
                    }
                }
                val probeJob = launch {
                    repeat(2) {
                        val nonce = StatusPingCapabilityCodec.newNonce()
                        val waiter = CompletableDeferred<Int>()
                        metadataWaiters[nonce] = waiter
                        val probeSend = launch {
                            channel.sendEncryptedReliable(
                                MessageType.STATUS_PING,
                                StatusPingCapabilityCodec.encodeRequest(nonce)
                            )
                        }
                        val caps = withTimeoutOrNull(2_000L) { waiter.await() }
                        metadataWaiters.remove(nonce)
                        if (caps != null && (caps and PeerCapabilities.CAP_PEER_METADATA_V1) != 0) {
                            val profile = localMetadataProvider?.invoke()
                            if (profile != null) {
                                channel.sendPeerMetadataSync(
                                    PeerMetadataPayload(
                                        profile.displayName, profile.nameRevision, profile.updatedAtEpochMs,
                                        profile.capabilitiesMask
                                    )
                                )
                            }
                            return@launch
                        }
                        probeSend.cancel()
                    }
                }
                val result = channel.sendShareLink(payload)
                probeJob.cancel()
                readerJob.cancel()
                result
            }
        } catch (e: Exception) {
            SendResult.Failed("LAN 備援傳送失敗：${e.message}", e)
        }
    }
}
