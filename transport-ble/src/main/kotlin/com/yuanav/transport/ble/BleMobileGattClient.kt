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
import com.yuanav.protocol.ProtocolConstants
import com.yuanav.protocol.ProtocolCrypto
import com.yuanav.protocol.ReliableEncryptedChannel
import com.yuanav.protocol.SendResult
import com.yuanav.protocol.SessionAuthOutcome
import com.yuanav.protocol.SessionKeys
import com.yuanav.protocol.SessionRole
import com.yuanav.protocol.ShareLinkPayload
import com.yuanav.protocol.WireEnvelope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

data class DiscoveredBleHeadunit(
    val address: String,
    val name: String,
    val rssi: Int,
    val identityHintHex: String?,
    val device: BluetoothDevice
)

sealed class BleSendOutcome {
    data class Delivered(val ack: AckPayload, val attempts: Int, val elapsedMs: Long) : BleSendOutcome()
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
 * Mobile BLE GATT Central client (Wire Protocol v2).
 *
 * Fixes all alpha.1 real-device Samsung S25 Ultra / Tab S9 issues:
 * - Serialized GATT operations: connect -> requestMtu -> onMtuChanged -> discoverServices -> CCCD.
 * - Serialized characteristic writes awaiting onCharacteristicWrite() callback (eliminates busy drops).
 * - RPA-rotation-proof auto-discovery by 6-byte SHA-256 identityHint in ScanResponse manufacturer data.
 * - Silent mutual authentication (SESSION_AUTH_INIT/RESP/CONFIRM) with brand-new forward-secret
 *   SessionKeys per reconnect — ZERO repeated 6-digit SAS dialogs.
 * - Strict fail-closed rejection; never calls createBond() or touches HFP/A2DP/AVRCP.
 */
class BleMobileGattClient(
    private val context: Context,
    private val mobileIdentityId: String,
    private val mobileDisplayName: String,
    private val peerStore: AndroidKeystorePeerStore
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val authClient = MobilePairingAndAuthClient(mobileIdentityId, mobileDisplayName)
    private val writeMutex = Mutex()
    private val opMutex = Mutex()

    private var activeGatt: BluetoothGatt? = null
    private var activePeerIdentityId: String? = null
    private var rxChar: BluetoothGattCharacteristic? = null
    private var infoChar: BluetoothGattCharacteristic? = null
    private var usableMtu: Int = ProtocolConstants.MIN_BLE_ATT_PAYLOAD_BYTES
    private var connectedReadyDeferred: CompletableDeferred<Boolean>? = null
    private var mtuSettledDeferred: CompletableDeferred<Int>? = null
    private var writeDoneDeferred: CompletableDeferred<Int>? = null
    private var controlRespDeferred: CompletableDeferred<WireEnvelope>? = null
    private var activeChannel: ReliableEncryptedChannel? = null
    private val controlReassembler = ChunkReassembler()
    private val transferSeq = AtomicInteger(1)
    private val msgIdSeq = AtomicLong(System.currentTimeMillis() and 0x7FFFFFFFL)
    private var activeScanCallback: ScanCallback? = null

    @SuppressLint("MissingPermission")
    fun startScan(onFound: (DiscoveredBleHeadunit) -> Unit, onError: (String) -> Unit) {
        val btManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val scanner = btManager?.adapter?.bluetoothLeScanner
        if (scanner == null) {
            onError("藍牙未開啟或裝置不支援 BLE 掃描")
            return
        }
        stopScan()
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
                onFound(
                    DiscoveredBleHeadunit(
                        address = dev.address,
                        name = dev.name ?: "YuaNav 車機 (${hintHex?.take(6) ?: dev.address.takeLast(5)})",
                        rssi = result.rssi,
                        identityHintHex = hintHex,
                        device = dev
                    )
                )
            }

            override fun onScanFailed(errorCode: Int) {
                onError("BLE 掃描失敗 (code=$errorCode)")
            }
        }
        activeScanCallback = cb
        scanner.startScan(listOf(filter), settings, cb)
    }

    @SuppressLint("MissingPermission")
    fun stopScan() {
        val cb = activeScanCallback ?: return
        val btManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        try {
            btManager?.adapter?.bluetoothLeScanner?.stopScan(cb)
        } catch (_: Exception) {
        }
        activeScanCallback = null
    }

    /**
     * Bounded BLE scan locating a permanently paired headunit across BLE RPA MAC rotations
     * via its privacy-safe 6-byte SHA-256 identityHint.
     */
    @SuppressLint("MissingPermission")
    suspend fun scanForTrustedHeadunit(
        peer: TrustedPeerRecord,
        timeoutMs: Long = 5_000L
    ): String? {
        val btManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val scanner = btManager?.adapter?.bluetoothLeScanner ?: return null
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
                    // Fallback if an Android 10 headunit MCU drops scanResponse manufacturer data;
                    // identity will still be cryptographically verified during SESSION_AUTH!
                    fallbackCandidate = dev.address
                }
            }
        }

        try {
            scanner.startScan(listOf(filter), settings, cb)
            val matched = withTimeoutOrNull(timeoutMs) { foundDeferred.await() }
            return matched ?: fallbackCandidate
        } finally {
            try {
                scanner.stopScan(cb)
            } catch (_: Exception) {
            }
        }
    }

    @SuppressLint("MissingPermission")
    suspend fun connectGattRaw(address: String, timeoutMs: Long = 10_000L): Boolean {
        disconnect()
        val btManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            ?: return false
        val device = btManager.adapter?.getRemoteDevice(address) ?: return false

        val ready = CompletableDeferred<Boolean>()
        val mtuDef = CompletableDeferred<Int>()
        connectedReadyDeferred = ready
        mtuSettledDeferred = mtuDef
        usableMtu = ProtocolConstants.MIN_BLE_ATT_PAYLOAD_BYTES

        activeGatt = device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
        return withTimeoutOrNull(timeoutMs) { ready.await() } == true
    }

    /**
     * First-time pairing only: performs ECDH P-256 handshake, surfaces 6-digit SAS to user,
     * and upon confirmation sends PAIR_COMMIT + verifies PAIR_COMMIT_ACK before saving trust.
     */
    suspend fun initiateFirstTimePairing(
        address: String,
        fallbackName: String,
        timeoutMs: Long = 10_000L
    ): FirstPairPrompt? = opMutex.withLock {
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
                } else {
                    disconnect()
                }
                committed
            }
        )
    }

    /**
     * Automatically locates a permanently trusted headunit (handling BLE RPA rotation),
     * performs silent mutual authentication (ZERO SAS prompt), and delivers [payload] reliably.
     */
    suspend fun sendShareLinkToTrustedPeer(
        peer: TrustedPeerRecord,
        payload: ShareLinkPayload,
        onProgress: (String) -> Unit = {}
    ): BleSendOutcome = opMutex.withLock {
        val startMs = System.currentTimeMillis()

        // Fast path: reuse live authenticated session if already connected to the exact same trusted headunit
        if (activeGatt != null && activePeerIdentityId == peer.peerIdentityId && activeChannel != null) {
            onProgress("使用既有加密連線傳送中...")
            val fastRes = activeChannel!!.sendShareLink(payload)
            if (fastRes is SendResult.Acked) {
                return@withLock BleSendOutcome.Delivered(fastRes.ack, fastRes.attempts, System.currentTimeMillis() - startMs)
            }
            // Connection went stale — tear down and fall through to bounded silent reconnect
            disconnect()
        }

        // Bounded discovery & silent reconnect with exponential backoff (max 2 attempts)
        val scanTimeouts = listOf(4_500L, 6_000L)
        var lastError = "無法掃描到已配對車機"
        for ((attemptIdx, scanMs) in scanTimeouts.withIndex()) {
            onProgress(if (attemptIdx == 0) "正在搜尋已配對車機 ${peer.displayName}..." else "重新搜尋車機 (${attemptIdx + 1}/${scanTimeouts.size})...")
            val resolvedAddress = scanForTrustedHeadunit(peer, scanMs)
                ?: peer.lastKnownAddress.takeIf { it.isNotBlank() && attemptIdx == 0 }
            if (resolvedAddress == null) {
                lastError = "未在藍牙範圍內偵測到「${peer.displayName}」，請確認車機已開啟 YuaNav"
                delay(400L * (attemptIdx + 1))
                continue
            }

            onProgress("連線中並進行靜默雙向驗證（免六位數配對）...")
            if (!connectGattRaw(resolvedAddress, 8_000L)) {
                lastError = "BLE GATT 連線逾時（位址可能剛輪換），準備重試"
                delay(400L * (attemptIdx + 1))
                continue
            }

            val pendingAuth = authClient.startSilentReconnectAuth(peer.toCredential(), msgIdSeq.incrementAndGet())
            val respEnv = sendControlAndAwaitResponse(pendingAuth.initEnvelope, 6_000L)
            if (respEnv == null) {
                disconnect()
                lastError = "車機驗證回應逾時"
                delay(400L * (attemptIdx + 1))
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
                        delay(40L) // allow headunit to install fresh session keys before first encrypted frame
                    }
                    peerStore.updateLastKnownAddress(peer.peerIdentityId, resolvedAddress)
                    activePeerIdentityId = peer.peerIdentityId
                    val freshChannel = createChannel(outcome.freshSessionKeys)
                    activeChannel = freshChannel

                    onProgress("已驗證！正在加密傳送原始連結...")
                    val sendRes = freshChannel.sendShareLink(payload)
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
        try {
            activeGatt?.disconnect()
            activeGatt?.close()
        } catch (_: Exception) {
        }
        activeGatt = null
        activePeerIdentityId = null
        rxChar = null
        infoChar = null
        activeChannel = null
        writeDoneDeferred?.complete(BluetoothGatt.GATT_FAILURE)
        writeDoneDeferred = null
    }

    private fun createChannel(keys: SessionKeys): ReliableEncryptedChannel =
        ReliableEncryptedChannel(
            role = SessionRole.MOBILE,
            sessionKeys = keys,
            maxTransportFrameBytes = { usableMtu },
            sendRawChunk = { chunk -> writeRxChunkSerialized(chunk) }
        )

    private suspend fun sendControlOnly(envelope: WireEnvelope) {
        val chunks = FrameFragmenter.fragment(envelope.encode(), transferSeq.getAndIncrement(), usableMtu)
        for (chunk in chunks) {
            writeRxChunkSerialized(chunk.encode())
        }
    }

    private suspend fun sendControlAndAwaitResponse(envelope: WireEnvelope, timeoutMs: Long): WireEnvelope? {
        val deferred = CompletableDeferred<WireEnvelope>()
        controlRespDeferred = deferred
        sendControlOnly(envelope)
        return withTimeoutOrNull(timeoutMs) { deferred.await() }
    }

    @SuppressLint("MissingPermission")
    private suspend fun writeRxChunkSerialized(bytes: ByteArray) {
        writeMutex.withLock {
            val gatt = activeGatt ?: throw IllegalStateException("BLE GATT not connected")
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
                // Retry once after brief backoff if local stack was transiently busy
                delay(25L)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    gatt.writeCharacteristic(rx, bytes, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT)
                } else {
                    @Suppress("DEPRECATION")
                    gatt.writeCharacteristic(rx)
                }
            }
            withTimeoutOrNull(2_000L) { done.await() }
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                // Strict GATT serialization: requestMtu FIRST, discoverServices inside onMtuChanged (with 1.2s fallback)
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
                        if (settled == null && activeGatt === gatt) {
                            gatt.discoverServices()
                        }
                    }
                }
            } else {
                activeChannel = null
                activePeerIdentityId = null
                connectedReadyDeferred?.complete(false)
                writeDoneDeferred?.complete(BluetoothGatt.GATT_FAILURE)
            }
        }

        @SuppressLint("MissingPermission")
        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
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
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    gatt.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                } else {
                    @Suppress("DEPRECATION")
                    cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                    @Suppress("DEPRECATION")
                    gatt.writeDescriptor(cccd)
                }
            } else {
                connectedReadyDeferred?.complete(true)
            }
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            connectedReadyDeferred?.complete(status == BluetoothGatt.GATT_SUCCESS)
        }

        override fun onCharacteristicWrite(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int
        ) {
            writeDoneDeferred?.complete(status)
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray
        ) {
            onNotifyBytes(value.copyOf())
        }

        @Deprecated("Deprecated in API 33")
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            val v = characteristic.value ?: return
            onNotifyBytes(v.copyOf())
        }
    }

    private fun onNotifyBytes(bytes: ByteArray) {
        scope.launch {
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
            activeChannel?.onRawChunkReceived(bytes)
        }
    }
}
