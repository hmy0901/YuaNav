/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.transport.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.os.ParcelUuid
import com.yuanav.protocol.AckPayload
import com.yuanav.protocol.ChunkReassembler
import com.yuanav.protocol.FrameFragmenter
import com.yuanav.protocol.MessageType
import com.yuanav.protocol.MobilePairingAndAuthClient
import com.yuanav.protocol.PeerCapabilities
import com.yuanav.protocol.PeerMetadataPayload
import com.yuanav.protocol.ProtocolConstants
import com.yuanav.protocol.ProtocolCrypto
import com.yuanav.protocol.ReliableEncryptedChannel
import com.yuanav.protocol.SendResult
import com.yuanav.protocol.SessionAuthOutcome
import com.yuanav.protocol.SessionAuthTrailingExtension
import com.yuanav.protocol.SessionKeys
import com.yuanav.protocol.SessionRole
import com.yuanav.protocol.ShareLinkPayload
import com.yuanav.protocol.StatusPingCapabilityCodec
import com.yuanav.protocol.StatusPingCapabilityMessage
import com.yuanav.protocol.WireEnvelope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.ConcurrentHashMap

data class DiscoveredBleHeadunit(
    val address: String,
    val name: String,
    val rssi: Int,
    val identityHintHex: String?,
    val device: BluetoothDevice
)

sealed class BleSendOutcome {
    data class Delivered(val ack: AckPayload, val attempts: Int, val elapsedMs: Long) : BleSendOutcome()
    data class BluetoothOff(val reason: String) : BleSendOutcome()
    data class RePairRequired(val reason: String) : BleSendOutcome()
    data class HeadunitUnreachable(val reason: String) : BleSendOutcome()
    data class Failed(val reason: String) : BleSendOutcome()
}

data class FirstPairPrompt(
    val headunitIdentityId: String,
    val headunitDisplayName: String,
    val sasCode: String,
    val confirmAndCommit: suspend () -> Boolean
)

/**
 * Mobile BLE GATT Central client (Wire Protocol v2 + alpha.3 radio off/on resilience).
 *
 * Key alpha.3 fixes for S25 Ultra / Tab S9 Bluetooth OFF -> ON failure:
 * - Monotonic [gattGeneration] guards every BluetoothGattCallback and ScanCallback so stale
 *   post-toggle callbacks (status 133/19/22) can NEVER poison or close a newly recovered connection.
 * - Cleanly resets [controlReassembler], pending deferreds, and ephemeral GATT handles upon
 *   BluetoothAdapter TURNING_OFF / OFF WITHOUT touching persisted long-term trust in [peerStore].
 * - Prioritizes fresh RPA-immune 6-byte ScanResponse hint discovery with bounded backoff (3 rounds)
 *   instead of stalling 8s on pre-toggle rotated MACs.
 * - Detects Bluetooth OFF immediately and exposes structured [BleRadioState] lifecycle events.
 */
class BleMobileGattClient(
    private val context: Context,
    private val mobileIdentityId: String,
    private val mobileDisplayName: String,
    private val peerStore: AndroidKeystorePeerStore,
    localDisplayProfileProvider: (() -> LocalDisplayProfile)? = null
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val profileProvider = localDisplayProfileProvider ?: {
        LocalDisplayProfile(mobileDisplayName, 0L, 0L)
    }
    private val authClient = MobilePairingAndAuthClient(
        mobileIdentityId,
        mobileDisplayName,
        localDisplayNameProvider = { profileProvider().displayName },
        localMetadataProvider = {
            profileProvider().let {
                SessionAuthTrailingExtension(PeerCapabilities.LOCAL_MASK, it.nameRevision, it.updatedAtEpochMs, it.displayName)
            }
        }
    )
    private val writeMutex = Mutex()
    private val opMutex = Mutex()

    private val gattGeneration = AtomicLong(0L)
    @Volatile
    private var activeGatt: BluetoothGatt? = null
    @Volatile
    private var activePeerIdentityId: String? = null
    @Volatile
    private var rxChar: BluetoothGattCharacteristic? = null
    @Volatile
    private var infoChar: BluetoothGattCharacteristic? = null
    @Volatile
    private var usableMtu: Int = ProtocolConstants.MIN_BLE_ATT_PAYLOAD_BYTES
    @Volatile
    private var connectedReadyDeferred: CompletableDeferred<Boolean>? = null
    @Volatile
    private var infoReadPendingGeneration: Long? = null
    @Volatile
    private var mtuSettledDeferred: CompletableDeferred<Int>? = null
    @Volatile
    private var writeDoneDeferred: CompletableDeferred<Int>? = null
    @Volatile
    private var controlRespDeferred: CompletableDeferred<WireEnvelope>? = null
    @Volatile
    private var activeChannel: ReliableEncryptedChannel? = null
    private class MetadataSession(
        val peerId: String,
        val generation: Long,
        val gatt: BluetoothGatt,
        val channel: ReliableEncryptedChannel
    ) {
        val probeWaiters = ConcurrentHashMap<Int, CompletableDeferred<Int>>()
        @Volatile var capable = false
        @Volatile var negotiationJob: Job? = null
    }

    @Volatile
    private var metadataSession: MetadataSession? = null
    @Volatile
    var pendingCharInfoHint: CharInfoReadHint? = null
        private set
    @Volatile
    private var controlReassembler: ChunkReassembler = ChunkReassembler()
    private val transferSeq = AtomicInteger(1)
    private val msgIdSeq = AtomicLong(System.currentTimeMillis() and 0x7FFFFFFFL)
    @Volatile
    private var activeScanCallback: ScanCallback? = null

    fun isBluetoothEnabled(): Boolean {
        val btManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        return btManager?.adapter?.isEnabled == true
    }

    /**
     * Called immediately when BluetoothAdapter transitions to TURNING_OFF / OFF.
     * Drops only ephemeral runtime handles while preserving all long-term Keystore pairing trust.
     */
    fun onBluetoothRadioOff() {
        gattGeneration.incrementAndGet()
        stopScan()
        disconnect()
    }

    @SuppressLint("MissingPermission")
    fun startScan(onFound: (DiscoveredBleHeadunit) -> Unit, onError: (String) -> Unit) {
        val btManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = btManager?.adapter
        if (adapter == null || !adapter.isEnabled) {
            onError("藍牙已關閉或裝置不支援 BLE 掃描")
            return
        }
        val scanner = adapter.bluetoothLeScanner
        if (scanner == null) {
            onError("BLE 掃描器尚未就緒，請稍候再試")
            return
        }
        stopScan()
        val scanGen = gattGeneration.get()
        val filter = ScanFilter.Builder()
            .setServiceUuid(ParcelUuid(BleProtocolUuids.SERVICE_UUID))
            .build()
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                if (gattGeneration.get() != scanGen) return
                val dev = result.device ?: return
                val mfg = result.scanRecord?.getManufacturerSpecificData(BleHeadunitGattServer.MANUFACTURER_ID_YUANAV)
                val hintHex = mfg?.takeIf { it.size == 6 }?.let { ProtocolCrypto.bytesToHex(it) }
                val candidateName = dev.name ?: "YuaNav (${hintHex?.take(6) ?: dev.address.takeLast(5)})"
                val safeName = runCatching {
                    com.yuanav.protocol.DisplayNameRules.normalizeAndValidate(candidateName)
                }.getOrDefault("YuaNav Device")
                onFound(
                    DiscoveredBleHeadunit(
                        address = dev.address,
                        name = safeName,
                        rssi = result.rssi,
                        identityHintHex = hintHex,
                        device = dev
                    )
                )
            }

            override fun onScanFailed(errorCode: Int) {
                if (gattGeneration.get() != scanGen) return
                onError("BLE 掃描失敗 (code=$errorCode)")
            }
        }
        activeScanCallback = cb
        try {
            scanner.startScan(listOf(filter), settings, cb)
        } catch (e: Exception) {
            activeScanCallback = null
            onError("無法啟動 BLE 掃描：${e.message}")
        }
    }

    @SuppressLint("MissingPermission")
    fun stopScan() {
        val cb = activeScanCallback ?: return
        activeScanCallback = null
        val btManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        try {
            btManager?.adapter?.bluetoothLeScanner?.stopScan(cb)
        } catch (_: Exception) {
        }
    }

    /**
     * Bounded BLE scan locating a permanently paired headunit across BLE RPA MAC rotations
     * (including immediately after Bluetooth radio OFF -> ON) via its 6-byte SHA-256 identityHint.
     */
    @SuppressLint("MissingPermission")
    suspend fun scanForTrustedHeadunit(
        peer: TrustedPeerRecord,
        timeoutMs: Long = 4_500L
    ): String? {
        val btManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = btManager?.adapter
        if (adapter == null || !adapter.isEnabled) return null
        val scanner = adapter.bluetoothLeScanner ?: return null

        val foundDeferred = CompletableDeferred<String>()
        var fallbackCandidate: String? = null
        val filter = ScanFilter.Builder()
            .setServiceUuid(ParcelUuid(BleProtocolUuids.SERVICE_UUID))
            .build()
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()

        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val dev = result.device ?: return
                val mfg = result.scanRecord?.getManufacturerSpecificData(BleHeadunitGattServer.MANUFACTURER_ID_YUANAV)
                val hintHex = mfg?.takeIf { it.size == 6 }?.let { ProtocolCrypto.bytesToHex(it) }
                if (hintHex != null && hintHex.equals(peer.identityHintHex, ignoreCase = true)) {
                    foundDeferred.complete(dev.address)
                } else if (hintHex == null && fallbackCandidate == null) {
                    // Fallback when a headunit MCU drops scanResponse manufacturer data;
                    // identity is ALWAYS cryptographically verified during SESSION_AUTH!
                    fallbackCandidate = dev.address
                }
            }
        }

        try {
            scanner.startScan(listOf(filter), settings, cb)
            val matched = withTimeoutOrNull(timeoutMs) { foundDeferred.await() }
            return matched ?: fallbackCandidate
        } catch (_: Exception) {
            return null
        } finally {
            try {
                scanner.stopScan(cb)
            } catch (_: Exception) {
            }
        }
    }

    @SuppressLint("MissingPermission")
    suspend fun connectGattRaw(address: String, timeoutMs: Long = 8_000L): Boolean {
        disconnect()
        val btManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            ?: return false
        val adapter = btManager.adapter
        if (adapter == null || !adapter.isEnabled) return false
        val device = try {
            adapter.getRemoteDevice(address)
        } catch (_: IllegalArgumentException) {
            return false
        } ?: return false

        val gen = gattGeneration.incrementAndGet()
        controlReassembler = ChunkReassembler()
        val ready = CompletableDeferred<Boolean>()
        val mtuDef = CompletableDeferred<Int>()
        connectedReadyDeferred = ready
        mtuSettledDeferred = mtuDef
        usableMtu = ProtocolConstants.MIN_BLE_ATT_PAYLOAD_BYTES

        val gatt = try {
            device.connectGatt(context, false, createGattCallback(gen), BluetoothDevice.TRANSPORT_LE)
        } catch (_: Exception) {
            return false
        } ?: return false
        activeGatt = gatt

        val ok = withTimeoutOrNull(timeoutMs) { ready.await() } == true
        if (!ok && gattGeneration.get() == gen) {
            disconnect()
        }
        return ok
    }

    suspend fun initiateFirstTimePairing(
        address: String,
        fallbackName: String,
        timeoutMs: Long = 10_000L
    ): FirstPairPrompt? = opMutex.withLock {
        if (!isBluetoothEnabled()) return@withLock null
        if (!connectGattRaw(address)) return@withLock null
        val pending = authClient.startFirstTimePairing(msgIdSeq.incrementAndGet())
        val respEnv = sendControlAndAwaitResponse(pending.initEnvelope, timeoutMs) ?: return@withLock null
        val computed = try {
            authClient.processFirstPairResponse(pending, respEnv)
        } catch (_: Exception) {
            return@withLock null
        }

        val displayName = computed.headunitDisplayName.ifBlank { fallbackName }
        FirstPairPrompt(
            headunitIdentityId = computed.headunitIdentityId,
            headunitDisplayName = displayName,
            sasCode = computed.material.initialSessionKeys.sasCode,
            confirmAndCommit = {
                val ackEnv = sendControlAndAwaitResponse(computed.commitEnvelope, 48_000L)
                val committed = ackEnv != null && authClient.verifyPairCommitAck(computed, ackEnv)
                if (committed) {
                    val hintHex = ProtocolCrypto.bytesToHex(
                        ProtocolCrypto.computeIdentityHint6(computed.headunitIdentityId)
                    )
                    peerStore.saveTrustedPeer(
                        TrustedPeerRecord(
                            peerIdentityId = computed.headunitIdentityId,
                            displayName = displayName,
                            transportType = "BLE",
                            lastKnownAddress = address,
                            identityHintHex = hintHex,
                            pairedAtEpochMs = System.currentTimeMillis(),
                            lastConnectedAtEpochMs = System.currentTimeMillis(),
                            isDefault = peerStore.getDefaultPeer() == null,
                            masterPairKey = computed.material.masterPairKey
                        )
                    )
                    activePeerIdentityId = computed.headunitIdentityId
                    activeChannel = createChannel(computed.material.initialSessionKeys)
                    startCapabilityNegotiation(computed.headunitIdentityId, activeChannel!!)
                } else {
                    disconnect()
                }
                committed
            }
        )
    }

    /**
     * Automatically locates a permanently trusted headunit (resilient to BLE RPA rotation AND
     * Bluetooth radio OFF -> ON), performs silent mutual authentication (ZERO SAS prompt), and
     * delivers [payload] reliably with ACK confirmation.
     */
    suspend fun sendShareLinkToTrustedPeer(
        peer: TrustedPeerRecord,
        payload: ShareLinkPayload,
        onProgress: (String) -> Unit = {}
    ): BleSendOutcome = opMutex.withLock {
        val startMs = System.currentTimeMillis()
        if (!isBluetoothEnabled()) {
            disconnect()
            return@withLock BleSendOutcome.BluetoothOff("藍牙已關閉，已加入待傳佇列並將於藍牙開啟後自動恢復")
        }

        // Fast path: reuse live authenticated session only if radio is still ON and session valid
        val liveChannel = activeChannel
        if (activeGatt != null && activePeerIdentityId == peer.peerIdentityId && liveChannel != null) {
            onProgress("使用既有加密連線傳送中...")
            val fastRes = try {
                liveChannel.sendShareLink(payload)
            } catch (_: Exception) {
                SendResult.Failed("既有會話已失效，改以靜默重連")
            }
            if (fastRes is SendResult.Acked) {
                return@withLock BleSendOutcome.Delivered(fastRes.ack, fastRes.attempts, System.currentTimeMillis() - startMs)
            }
            disconnect()
        }

        // Bounded discovery & silent reconnect with exponential backoff (handles staggered dual-side BT ON)
        val scanTimeouts = listOf(3_800L, 5_000L, 5_500L)
        var lastError = "無法掃描到已配對車機"
        for ((attemptIdx, scanMs) in scanTimeouts.withIndex()) {
            if (!isBluetoothEnabled()) {
                disconnect()
                return@withLock BleSendOutcome.BluetoothOff("傳送中藍牙已關閉")
            }
            onProgress(
                if (attemptIdx == 0) "正在搜尋已配對車機 ${peer.displayName}..."
                else "重新搜尋車機 (${attemptIdx + 1}/${scanTimeouts.size})..."
            )

            // Always prefer fresh ScanResponse hint discovery (avoids 8s hang on stale rotated RPA MAC)
            val scannedAddr = scanForTrustedHeadunit(peer, scanMs)
            val resolvedAddress = scannedAddr
                ?: peer.lastKnownAddress.takeIf { it.isNotBlank() && attemptIdx == scanTimeouts.lastIndex }

            if (resolvedAddress == null) {
                lastError = "未偵測到「${peer.displayName}」廣播，請確認車機藍牙與 YuaNav 已開啟"
                delay(550L * (attemptIdx + 1))
                continue
            }

            val connectTimeout = if (scannedAddr != null) 8_000L else 3_500L
            onProgress("連線中並進行靜默雙向驗證（免六位數配對）...")
            if (!connectGattRaw(resolvedAddress, connectTimeout)) {
                lastError = "BLE GATT 連線逾時（位址或廣播可能剛恢復），準備重試"
                delay(500L * (attemptIdx + 1))
                continue
            }

            val pendingAuth = authClient.startSilentReconnectAuth(peer.toCredential(), msgIdSeq.incrementAndGet())
            val respEnv = sendControlAndAwaitResponse(pendingAuth.initEnvelope, 6_000L)
            if (respEnv == null) {
                disconnect()
                lastError = "車機驗證回應逾時"
                delay(500L * (attemptIdx + 1))
                continue
            }

            val (outcome, confirmEnv) = authClient.finishSilentReconnectAuth(pendingAuth, respEnv)
            when (outcome) {
                is SessionAuthOutcome.Rejected -> {
                    disconnect()
                    return@withLock if (outcome.requiresRePairing) {
                        BleSendOutcome.RePairRequired("車機拒絕信任憑證（${outcome.detail}），請解除後重新配對一次")
                    } else {
                        BleSendOutcome.Failed("驗證失敗：${outcome.detail}")
                    }
                }
                is SessionAuthOutcome.Authenticated -> {
                    if (confirmEnv != null) {
                        sendControlOnly(confirmEnv)
                        delay(45L)
                    }
                    peerStore.updateLastKnownAddress(peer.peerIdentityId, resolvedAddress)
                    activePeerIdentityId = peer.peerIdentityId
                    val freshChannel = createChannel(outcome.freshSessionKeys)
                    activeChannel = freshChannel
                    startCapabilityNegotiation(peer.peerIdentityId, freshChannel)

                    onProgress("已驗證！正在加密傳送原始連結...")
                    val sendRes = try {
                        freshChannel.sendShareLink(payload)
                    } catch (e: Exception) {
                        SendResult.Failed(e.message ?: "傳輸中斷")
                    }
                    return@withLock when (sendRes) {
                        is SendResult.Acked -> BleSendOutcome.Delivered(
                            sendRes.ack,
                            sendRes.attempts,
                            System.currentTimeMillis() - startMs
                        )
                        is SendResult.TimedOut -> {
                            disconnect()
                            BleSendOutcome.HeadunitUnreachable("已送出但未收到車機加密 ACK（重試 ${sendRes.attempts} 次逾時）")
                        }
                        is SendResult.Failed -> {
                            disconnect()
                            BleSendOutcome.Failed(sendRes.reason)
                        }
                    }
                }
            }
        }
        BleSendOutcome.HeadunitUnreachable(lastError)
    }

    @SuppressLint("MissingPermission")
    fun disconnect() {
        gattGeneration.incrementAndGet()
        val gattToClose = activeGatt
        activeGatt = null
        activePeerIdentityId = null
        rxChar = null
        infoChar = null
        activeChannel = null
        metadataSession?.let { session ->
            session.negotiationJob?.cancel()
            session.probeWaiters.values.forEach { it.cancel() }
        }
        metadataSession = null
        pendingCharInfoHint = null
        controlReassembler = ChunkReassembler()

        connectedReadyDeferred?.complete(false)
        connectedReadyDeferred = null
        mtuSettledDeferred?.complete(ProtocolConstants.MIN_BLE_ATT_PAYLOAD_BYTES)
        mtuSettledDeferred = null
        writeDoneDeferred?.complete(BluetoothGatt.GATT_FAILURE)
        writeDoneDeferred = null
        controlRespDeferred?.cancel()
        controlRespDeferred = null

        try {
            gattToClose?.disconnect()
            gattToClose?.close()
        } catch (_: Exception) {
        }
    }

    private fun createChannel(keys: SessionKeys): ReliableEncryptedChannel {
        val peerId = activePeerIdentityId
        val expectedGatt = activeGatt ?: throw IllegalStateException("BLE GATT not connected")
        val expectedGeneration = gattGeneration.get()
        return ReliableEncryptedChannel(
            role = SessionRole.MOBILE,
            sessionKeys = keys,
            maxTransportFrameBytes = { usableMtu },
            sendRawChunk = { chunk -> writeRxChunkSerialized(chunk, expectedGatt, expectedGeneration) },
            onControlOrMetadataReceived = { _, plaintext ->
                val metadata = PeerMetadataPayload.decode(plaintext)
                val boundPeer = peerId ?: return@ReliableEncryptedChannel AckPayload.STATUS_METADATA_UNAUTHORIZED
                peerStore.updatePeerMetadata(
                    boundPeer, metadata.displayName, metadata.nameRevision,
                    metadata.updatedAtEpochMs, metadata.capabilityMask
                )
            }
        )
    }

    suspend fun pushLocalDisplayNameIfConnected(): Boolean {
        val channel = activeChannel ?: return false
        val session = metadataSession ?: return false
        if (session.channel !== channel || !session.capable ||
            session.peerId != activePeerIdentityId || session.generation != gattGeneration.get()
        ) return false
        val profile = profileProvider()
        val result = channel.sendPeerMetadataUpdate(
            PeerMetadataPayload(profile.displayName, profile.nameRevision, profile.updatedAtEpochMs, PeerCapabilities.LOCAL_MASK)
        )
        return result is SendResult.Acked &&
            result.ack.statusCode == AckPayload.STATUS_OK
    }

    fun notifyLocalDisplayNameChanged() {
        scope.launch { pushLocalDisplayNameIfConnected() }
    }

    private suspend fun sendControlOnly(envelope: WireEnvelope) {
        val expectedGatt = activeGatt ?: throw IllegalStateException("BLE GATT not connected")
        val expectedGeneration = gattGeneration.get()
        val chunks = FrameFragmenter.fragment(envelope.encode(), transferSeq.getAndIncrement(), usableMtu)
        for (chunk in chunks) {
            writeRxChunkSerialized(chunk.encode(), expectedGatt, expectedGeneration)
        }
    }

    private suspend fun sendControlAndAwaitResponse(envelope: WireEnvelope, timeoutMs: Long): WireEnvelope? {
        val deferred = CompletableDeferred<WireEnvelope>()
        controlRespDeferred = deferred
        try {
            sendControlOnly(envelope)
        } catch (_: Exception) {
            controlRespDeferred = null
            return null
        }
        return withTimeoutOrNull(timeoutMs) { deferred.await() }
    }

    @SuppressLint("MissingPermission")
    private suspend fun writeRxChunkSerialized(
        bytes: ByteArray,
        expectedGatt: BluetoothGatt? = activeGatt,
        expectedGeneration: Long = gattGeneration.get()
    ) {
        writeMutex.withLock {
            val gatt = expectedGatt ?: throw IllegalStateException("BLE GATT not connected")
            if (gattGeneration.get() != expectedGeneration || activeGatt !== gatt) {
                throw IllegalStateException("BLE GATT session changed")
            }
            val rx = rxChar ?: throw IllegalStateException("RX characteristic unavailable")
            val done = CompletableDeferred<Int>()
            writeDoneDeferred = done
            val started = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                gatt.writeCharacteristic(rx, bytes, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) ==
                    android.bluetooth.BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                rx.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                @Suppress("DEPRECATION")
                rx.value = bytes
                @Suppress("DEPRECATION")
                gatt.writeCharacteristic(rx)
            }
            if (!started) {
                delay(25L)
                if (gattGeneration.get() != expectedGeneration || activeGatt !== gatt) {
                    throw IllegalStateException("BLE GATT session changed")
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    if (gatt.writeCharacteristic(rx, bytes, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) !=
                        android.bluetooth.BluetoothStatusCodes.SUCCESS
                    ) throw IllegalStateException("BLE characteristic write was rejected")
                } else {
                    @Suppress("DEPRECATION")
                    if (!gatt.writeCharacteristic(rx)) {
                        throw IllegalStateException("BLE characteristic write was rejected")
                    }
                }
            }
            withTimeoutOrNull(2_000L) { done.await() }
        }
    }

    private fun createGattCallback(generation: Long) = object : BluetoothGattCallback() {
        private fun isStale(gatt: BluetoothGatt): Boolean =
            gattGeneration.get() != generation || activeGatt !== gatt

        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (isStale(gatt)) {
                try {
                    gatt.close()
                } catch (_: Exception) {
                }
                return
            }
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                val mtuRequested = try {
                    gatt.requestMtu(247)
                } catch (_: Exception) {
                    false
                }
                if (!mtuRequested) {
                    gatt.discoverServices()
                } else {
                    scope.launch {
                        val settled = withTimeoutOrNull(1_200L) { mtuSettledDeferred?.await() }
                        if (settled == null && !isStale(gatt)) {
                            try {
                                gatt.discoverServices()
                            } catch (_: Exception) {
                            }
                        }
                    }
                }
            } else {
                activeChannel = null
                activePeerIdentityId = null
                metadataSession?.let { session ->
                    session.negotiationJob?.cancel()
                    session.probeWaiters.values.forEach { it.cancel() }
                }
                metadataSession = null
                connectedReadyDeferred?.complete(false)
                writeDoneDeferred?.complete(BluetoothGatt.GATT_FAILURE)
            }
        }

        @SuppressLint("MissingPermission")
        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            if (isStale(gatt)) return
            if (status == BluetoothGatt.GATT_SUCCESS) {
                usableMtu = maxOf(ProtocolConstants.MIN_BLE_ATT_PAYLOAD_BYTES, mtu - 3)
            }
            if (mtuSettledDeferred?.isCompleted == false) {
                mtuSettledDeferred?.complete(usableMtu)
                gatt.discoverServices()
            }
        }

        @SuppressLint("MissingPermission")
        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (isStale(gatt)) return
            if (status != BluetoothGatt.GATT_SUCCESS) {
                connectedReadyDeferred?.complete(false)
                return
            }
            val svc = gatt.getService(BleProtocolUuids.SERVICE_UUID)
            rxChar = svc?.getCharacteristic(BleProtocolUuids.CHAR_RX_WRITE_UUID)
            infoChar = svc?.getCharacteristic(BleProtocolUuids.CHAR_INFO_READ_UUID)
            val tx = svc?.getCharacteristic(BleProtocolUuids.CHAR_TX_NOTIFY_UUID)
            if (rxChar == null || tx == null) {
                connectedReadyDeferred?.complete(false)
                return
            }
            gatt.setCharacteristicNotification(tx, true)
            val cccd = tx.getDescriptor(BleProtocolUuids.CCCD_UUID)
            if (cccd != null) {
                val started = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    gatt.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) ==
                        android.bluetooth.BluetoothStatusCodes.SUCCESS
                } else {
                    @Suppress("DEPRECATION")
                    cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                    @Suppress("DEPRECATION")
                    gatt.writeDescriptor(cccd)
                }
                if (!started) {
                    connectedReadyDeferred?.complete(false)
                }
            } else {
                finishSubscriptionSetup(gatt, generation)
            }
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            if (isStale(gatt)) return
            if (status == BluetoothGatt.GATT_SUCCESS) {
                finishSubscriptionSetup(gatt, generation)
            } else {
                connectedReadyDeferred?.complete(false)
            }
        }

        override fun onCharacteristicWrite(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int
        ) {
            if (isStale(gatt)) return
            writeDoneDeferred?.complete(status)
        }

        @Deprecated("Deprecated in API 33")
        @Suppress("DEPRECATION")
        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int
        ) {
            if (isStale(gatt) || characteristic.uuid != BleProtocolUuids.CHAR_INFO_READ_UUID) return
            if (status == BluetoothGatt.GATT_SUCCESS) {
                characteristic.value?.copyOf()?.let(::recordCharInfoHint)
            }
            completeInfoReadSetup(gatt, generation)
        }

        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
            status: Int
        ) {
            if (isStale(gatt) || characteristic.uuid != BleProtocolUuids.CHAR_INFO_READ_UUID) return
            if (status == BluetoothGatt.GATT_SUCCESS) recordCharInfoHint(value.copyOf())
            completeInfoReadSetup(gatt, generation)
        }

        @SuppressLint("MissingPermission")
        private fun finishSubscriptionSetup(gatt: BluetoothGatt, generation: Long) {
            if (gattGeneration.get() != generation || activeGatt !== gatt) return
            val info = infoChar
            if (info == null) {
                connectedReadyDeferred?.complete(true)
                return
            }
            infoReadPendingGeneration = generation
            val started = try {
                gatt.readCharacteristic(info)
            } catch (_: Exception) {
                false
            }
            if (!started) {
                completeInfoReadSetup(gatt, generation)
                return
            }
            scope.launch {
                delay(500L)
                if (gattGeneration.get() == generation && activeGatt === gatt &&
                    infoReadPendingGeneration == generation
                ) {
                    infoReadPendingGeneration = null
                    connectedReadyDeferred?.complete(true)
                }
            }
        }

        private fun completeInfoReadSetup(gatt: BluetoothGatt, generation: Long) {
            if (gattGeneration.get() != generation || activeGatt !== gatt ||
                infoReadPendingGeneration != generation
            ) return
            infoReadPendingGeneration = null
            connectedReadyDeferred?.complete(true)
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray
        ) {
            if (isStale(gatt)) return
            onNotifyBytes(generation, value.copyOf())
        }

        @Deprecated("Deprecated in API 33")
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            if (isStale(gatt)) return
            val v = characteristic.value ?: return
            onNotifyBytes(generation, v.copyOf())
        }
    }

    private fun onNotifyBytes(generation: Long, bytes: ByteArray) {
        scope.launch {
            if (gattGeneration.get() != generation) return@launch
            try {
                val pendingCtrl = controlRespDeferred
                if (pendingCtrl != null && !pendingCtrl.isCompleted) {
                    val assembled = try {
                        controlReassembler.onChunk(bytes)
                    } catch (_: Exception) {
                        null
                    }
                    if (assembled != null) {
                        val env = try {
                            WireEnvelope.decode(assembled)
                        } catch (_: Exception) {
                            null
                        }
                        if (env != null && (
                            env.type == MessageType.HANDSHAKE_RESP ||
                                env.type == MessageType.PAIR_COMMIT_ACK ||
                                env.type == MessageType.SESSION_AUTH_RESP ||
                                env.type == MessageType.AUTH_REJECTED
                            )
                        ) {
                            pendingCtrl.complete(env)
                            return@launch
                        }
                    }
                }
                val channel = activeChannel ?: return@launch
                val msg = channel.onRawChunkReceived(bytes) ?: return@launch
                if (msg.type == MessageType.STATUS_PING && !msg.isDuplicate) {
                    when (val probe = StatusPingCapabilityCodec.decode(msg.plaintext)) {
                        is StatusPingCapabilityMessage.Request -> scope.launch {
                            if (activeChannel === channel && gattGeneration.get() == generation) {
                                channel.sendEncryptedReliable(
                                    MessageType.STATUS_PING,
                                    StatusPingCapabilityCodec.encodeResponse(probe.nonce)
                                )
                            }
                        }
                        is StatusPingCapabilityMessage.Response -> metadataSession
                            ?.takeIf { it.channel === channel && it.generation == generation }
                            ?.probeWaiters?.get(probe.nonce)?.complete(probe.capabilitiesMask)
                        null -> Unit
                    }
                }
            } catch (_: Exception) {
                // Unknown message types and malformed notifications must not escape the callback.
            }
        }
    }

    private fun recordCharInfoHint(bytes: ByteArray) {
        if (bytes.size <= CharInfoReadCodec.MAX_BYTES) {
            pendingCharInfoHint = CharInfoReadCodec.decode(bytes)
        }
    }

    private fun startCapabilityNegotiation(peerId: String, channel: ReliableEncryptedChannel) {
        val gatt = activeGatt ?: return
        val session = MetadataSession(peerId, gattGeneration.get(), gatt, channel)
        metadataSession?.negotiationJob?.cancel()
        metadataSession = session
        session.negotiationJob = scope.launch {
            delay(120L)
            repeat(2) {
                if (metadataSession !== session || activePeerIdentityId != peerId ||
                    gattGeneration.get() != session.generation || activeGatt !== gatt ||
                    session.capable
                ) return@launch
                val nonce = StatusPingCapabilityCodec.newNonce()
                val waiter = CompletableDeferred<Int>()
                session.probeWaiters[nonce] = waiter
                val sendJob = launch {
                    if (metadataSession === session && activeGatt === gatt &&
                        gattGeneration.get() == session.generation
                    ) {
                        channel.sendEncryptedReliable(MessageType.STATUS_PING, StatusPingCapabilityCodec.encodeRequest(nonce))
                    }
                }
                val caps = withTimeoutOrNull(2_000L) { waiter.await() }
                session.probeWaiters.remove(nonce)
                if (metadataSession !== session || activeGatt !== gatt ||
                    gattGeneration.get() != session.generation
                ) return@launch
                if (caps != null && (caps and PeerCapabilities.CAP_PEER_METADATA_V1) != 0) {
                    session.capable = true
                    val profile = profileProvider()
                    channel.sendPeerMetadataSync(
                        PeerMetadataPayload(profile.displayName, profile.nameRevision, profile.updatedAtEpochMs, PeerCapabilities.LOCAL_MASK)
                    )
                    return@launch
                }
                sendJob.cancel()
            }
        }
    }
}
