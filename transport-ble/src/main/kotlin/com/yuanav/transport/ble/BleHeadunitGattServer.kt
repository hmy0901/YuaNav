/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.transport.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.ParcelUuid
import androidx.core.content.ContextCompat
import com.yuanav.protocol.ChunkReassembler
import com.yuanav.protocol.FrameFragmenter
import com.yuanav.protocol.HeadunitPairingAndAuthServer
import com.yuanav.protocol.MessageType
import com.yuanav.protocol.AckPayload
import com.yuanav.protocol.PeerCapabilities
import com.yuanav.protocol.PeerMetadataPayload
import com.yuanav.protocol.ProtocolConstants
import com.yuanav.protocol.ProtocolCrypto
import com.yuanav.protocol.ReliableEncryptedChannel
import com.yuanav.protocol.SessionAuthOutcome
import com.yuanav.protocol.StatusPingCapabilityCodec
import com.yuanav.protocol.StatusPingCapabilityMessage
import com.yuanav.protocol.SessionKeys
import com.yuanav.protocol.SessionRole
import com.yuanav.protocol.ShareLinkPayload
import com.yuanav.protocol.WireEnvelope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Headunit BLE GATT Peripheral server (Wire Protocol v2 + alpha.3 radio off/on recovery).
 *
 * Key guarantees:
 * - Strictly separates ephemeral GATT/radio sessions from long-term trust persisted in [peerStore].
 * - Generation-guarded callbacks ignore stale GATT/advertise events from pre-toggle radio cycles.
 * - Awaits onServiceAdded() before starting BLE advertising (eliminates Android 10-17 / Samsung
 *   post-STATE_ON service-discovery races).
 * - Bounded exponential backoff restart upon BluetoothAdapter STATE_ON or transient HAL failure.
 * - NEVER touches HFP, A2DP, AVRCP, or OS Bluetooth bonding.
 */
class BleHeadunitGattServer(
    private val context: Context,
    private val headunitIdentityId: String,
    private val headunitDisplayName: String,
    private val peerStore: AndroidKeystorePeerStore,
    private val onStateChanged: (String) -> Unit,
    private val onLifecycleStateChanged: (BleLinkUiState, String) -> Unit = { _, _ -> },
    private val onPairingPending: (peerIdentityId: String, peerName: String, sasCode: String, decide: (Boolean) -> Unit) -> Unit,
    private val onShareLinkReceived: (peerIdentityId: String, payload: ShareLinkPayload, isDuplicate: Boolean) -> Unit,
    localDisplayProfileProvider: (() -> LocalDisplayProfile)? = null
) {
    companion object {
        const val MANUFACTURER_ID_YUANAV = 0x594E // "YN"
    }

    private val lifecycleScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val profileProvider = localDisplayProfileProvider ?: {
        LocalDisplayProfile(headunitDisplayName, 0L, 0L)
    }
    private var sessionScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val authServer = HeadunitPairingAndAuthServer(
        localIdentityId = headunitIdentityId,
        localDisplayName = headunitDisplayName,
        lookupTrustedPeer = { mobileId -> peerStore.findByIdentityId(mobileId)?.toCredential() },
        localDisplayNameProvider = { profileProvider().displayName },
        localMetadataProvider = {
            profileProvider().let {
                com.yuanav.protocol.SessionAuthTrailingExtension(
                    PeerCapabilities.LOCAL_MASK, it.nameRevision, it.updatedAtEpochMs, it.displayName
                )
            }
        }
    )

    private val activeGeneration = AtomicLong(0L)
    @Volatile
    private var gattServer: BluetoothGattServer? = null
    @Volatile
    private var txCharacteristic: BluetoothGattCharacteristic? = null
    @Volatile
    private var activeAdvertiseCallback: AdvertiseCallback? = null
    @Volatile
    private var serviceAddedDeferred: CompletableDeferred<Boolean>? = null
    @Volatile
    private var isAdvertising = false

    private val deviceMtus = ConcurrentHashMap<String, Int>()
    private val controlReassemblers = ConcurrentHashMap<String, ChunkReassembler>()
    private data class ActiveSession(
        val address: String,
        val connectionId: Long,
        val peerIdentityId: String,
        val generation: Long
    ) {
        lateinit var channel: ReliableEncryptedChannel
        val probeWaiters = ConcurrentHashMap<Int, CompletableDeferred<Int>>()
        val jobs = ConcurrentHashMap.newKeySet<Job>()
        @Volatile var metadataCapable = false
        @Volatile var negotiationJob: Job? = null
    }

    private data class PendingPair(
        val pending: HeadunitPairingAndAuthServer.PendingHeadunitPair,
        val decision: CompletableDeferred<Boolean>,
        val connectionId: Long
    )

    private data class PendingSilentAuth(
        val pending: HeadunitPairingAndAuthServer.PendingHeadunitSilentAuth,
        val connectionId: Long
    )

    private val connectionIds = ConcurrentHashMap<String, Long>()
    private val nextConnectionId = AtomicLong(0L)
    private val activeChannels = ConcurrentHashMap<String, ActiveSession>()
    private val pendingPairs = ConcurrentHashMap<String, PendingPair>()
    private val pendingSilentAuths = ConcurrentHashMap<String, PendingSilentAuth>()
    private val transferSeq = AtomicInteger(1)

    private val recoveryController = BleRadioRecoveryController(
        scope = lifecycleScope,
        hasRequiredPermissions = { hasPeripheralPermissions() },
        teardownRuntimeSession = { teardownRuntimeOnly() },
        startRuntimeStack = { gen -> startStackForGeneration(gen) },
        onStateTransition = { uiState, code ->
            onLifecycleStateChanged(uiState, code)
            val msg = when (uiState) {
                BleLinkUiState.RADIO_OFF -> "藍牙已關閉（配對信任保留，重開後將自動恢復）"
                BleLinkUiState.RECOVERING -> "藍牙恢復中，正在重啟 BLE v2 廣播..."
                BleLinkUiState.PERMISSION_REQUIRED -> "缺少藍牙權限，請授權以啟用 BLE 自動連線"
                BleLinkUiState.READY_STANDBY -> "BLE v2 待命中（免重新配對，不干擾通話/音樂）"
                BleLinkUiState.ERROR -> "BLE Peripheral 啟動失敗，可暫用 LAN 備援"
                else -> code
            }
            onStateChanged(msg)
        }
    )

    private val radioMonitor = BluetoothRadioLifecycleMonitor(context) { radioState ->
        recoveryController.onRadioStateChanged(radioState)
    }

    fun start(): Boolean {
        radioMonitor.register()
        return radioMonitor.currentRadioState() == BleRadioState.ON
    }

    fun retryAfterPermissionGranted() {
        val radio = radioMonitor.currentRadioState()
        recoveryController.onRadioStateChanged(radio)
    }

    fun stop() {
        radioMonitor.unregister()
        recoveryController.shutdown()
        teardownRuntimeOnly()
        lifecycleScope.cancel()
    }

    private fun hasPeripheralPermissions(): Boolean =
        BleCapabilityInspector.requiredPermissionsForPeripheral().all { perm ->
            ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
        }

    @SuppressLint("MissingPermission")
    private fun teardownRuntimeOnly() {
        activeGeneration.incrementAndGet()
        val btManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val advCb = activeAdvertiseCallback
        if (isAdvertising && advCb != null) {
            try {
                btManager?.adapter?.bluetoothLeAdvertiser?.stopAdvertising(advCb)
            } catch (_: Exception) {
            }
        }
        isAdvertising = false
        activeAdvertiseCallback = null
        serviceAddedDeferred?.complete(false)
        serviceAddedDeferred = null

        try {
            gattServer?.close()
        } catch (_: Exception) {
        }
        gattServer = null
        txCharacteristic = null

        pendingPairs.values.forEach { (_, deferred) -> deferred.complete(false) }
        pendingPairs.clear()
        pendingSilentAuths.clear()
        activeChannels.values.forEach(::cancelSession)
        activeChannels.clear()
        connectionIds.clear()
        controlReassemblers.clear()
        deviceMtus.clear()

        // Reset session-scoped coroutines cleanly without killing lifecycleScope
        sessionScope.cancel()
        sessionScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }

    @SuppressLint("MissingPermission")
    private suspend fun startStackForGeneration(generation: Long): Boolean {
        if (!recoveryController.isCurrentGeneration(generation)) return false
        val capability = BleCapabilityInspector.inspect(context)
        if (!capability.bluetoothEnabled) return false

        val btManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            ?: return false

        activeGeneration.set(generation)
        val callback = createGattServerCallback(generation)
        val server = try {
            btManager.openGattServer(context, callback)
        } catch (_: SecurityException) {
            return false
        } catch (_: Exception) {
            return false
        } ?: return false

        if (activeGeneration.get() != generation) {
            try {
                server.close()
            } catch (_: Exception) {
            }
            return false
        }
        gattServer = server

        val service = BluetoothGattService(
            BleProtocolUuids.SERVICE_UUID,
            BluetoothGattService.SERVICE_TYPE_PRIMARY
        )
        val rxChar = BluetoothGattCharacteristic(
            BleProtocolUuids.CHAR_RX_WRITE_UUID,
            BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
            BluetoothGattCharacteristic.PERMISSION_WRITE
        )
        val txChar = BluetoothGattCharacteristic(
            BleProtocolUuids.CHAR_TX_NOTIFY_UUID,
            BluetoothGattCharacteristic.PROPERTY_NOTIFY,
            BluetoothGattCharacteristic.PERMISSION_READ
        ).apply {
            addDescriptor(
                BluetoothGattDescriptor(
                    BleProtocolUuids.CCCD_UUID,
                    BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE
                )
            )
        }
        val infoChar = BluetoothGattCharacteristic(
            BleProtocolUuids.CHAR_INFO_READ_UUID,
            BluetoothGattCharacteristic.PROPERTY_READ,
            BluetoothGattCharacteristic.PERMISSION_READ
        )
        txCharacteristic = txChar

        service.addCharacteristic(rxChar)
        service.addCharacteristic(txChar)
        service.addCharacteristic(infoChar)

        val addedDef = CompletableDeferred<Boolean>()
        serviceAddedDeferred = addedDef
        val addRequested = try {
            server.addService(service)
        } catch (_: Exception) {
            false
        }
        if (!addRequested) return false

        // Wait for async onServiceAdded before advertising so Samsung/Android 10 central sees full GATT table
        withTimeoutOrNull(1_500L) { addedDef.await() }
        if (activeGeneration.get() != generation) return false

        val advertiser = btManager.adapter?.bluetoothLeAdvertiser
        if (advertiser == null || !capability.supportsPeripheralAdvertising) {
            // GATT server itself is up, report MCU limitation honestly without looping forever
            onStateChanged("GATT 伺服器已啟動，但此裝置不支援 BLE Peripheral 廣播；建議使用 LAN 備援")
            return true
        }

        val advStartedDef = CompletableDeferred<Boolean>()
        val advCb = object : AdvertiseCallback() {
            override fun onStartSuccess(settingsInEffect: AdvertiseSettings?) {
                if (activeGeneration.get() != generation) return
                isAdvertising = true
                advStartedDef.complete(true)
                onLifecycleStateChanged(BleLinkUiState.READY_STANDBY, "advertising_ok")
                onStateChanged("BLE v2 廣播中（自動重連就緒，不干擾通話/音樂）")
            }

            override fun onStartFailure(errorCode: Int) {
                if (activeGeneration.get() != generation) return
                isAdvertising = false
                advStartedDef.complete(false)
                recoveryController.onTransientStackFailure(generation, "adv_err_$errorCode")
            }
        }
        activeAdvertiseCallback = advCb

        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
            .setConnectable(true)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH)
            .build()
        val advData = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .addServiceUuid(ParcelUuid(BleProtocolUuids.SERVICE_UUID))
            .build()
        val hint6 = ProtocolCrypto.computeIdentityHint6(headunitIdentityId)
        val scanResponse = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .addManufacturerData(MANUFACTURER_ID_YUANAV, hint6)
            .build()

        try {
            advertiser.startAdvertising(settings, advData, scanResponse, advCb)
        } catch (_: Exception) {
            return false
        }

        return withTimeoutOrNull(2_500L) { advStartedDef.await() } == true
    }

    private fun createGattServerCallback(generation: Long) = object : BluetoothGattServerCallback() {
        override fun onServiceAdded(status: Int, service: BluetoothGattService?) {
            if (activeGeneration.get() != generation) return
            serviceAddedDeferred?.complete(status == BluetoothGatt.GATT_SUCCESS)
        }

        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
            if (activeGeneration.get() != generation) return
            val addr = device.address
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                connectionIds[addr] = nextConnectionId.incrementAndGet()
                activeChannels.remove(addr)?.let(::cancelSession)
                pendingPairs.remove(addr)?.decision?.complete(false)
                pendingSilentAuths.remove(addr)
                deviceMtus.putIfAbsent(addr, ProtocolConstants.MIN_BLE_ATT_PAYLOAD_BYTES)
                controlReassemblers.remove(addr)
                onLifecycleStateChanged(BleLinkUiState.CONNECTING, "peer_connected")
                onStateChanged("BLE 連線建立，正在驗證信任憑證...")
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                connectionIds.remove(addr)
                activeChannels.remove(addr)?.let(::cancelSession)
                controlReassemblers.remove(addr)
                pendingPairs.remove(addr)?.decision?.complete(false)
                pendingSilentAuths.remove(addr)
                deviceMtus.remove(addr)
                val uiState = if (isAdvertising) BleLinkUiState.READY_STANDBY else BleLinkUiState.RECOVERING
                onLifecycleStateChanged(uiState, "peer_disconnected")
                onStateChanged("BLE 已回到待命（已配對信任保留，導航不受影響）")
            }
        }

        override fun onMtuChanged(device: BluetoothDevice, mtu: Int) {
            if (activeGeneration.get() != generation) return
            deviceMtus[device.address] = maxOf(ProtocolConstants.MIN_BLE_ATT_PAYLOAD_BYTES, mtu - 3)
        }

        @SuppressLint("MissingPermission")
        override fun onCharacteristicReadRequest(
            device: BluetoothDevice,
            requestId: Int,
            offset: Int,
            characteristic: BluetoothGattCharacteristic
        ) {
            if (activeGeneration.get() != generation) return
            if (characteristic.uuid == BleProtocolUuids.CHAR_INFO_READ_UUID) {
                val info = CharInfoReadCodec.encode(headunitIdentityId, profileProvider(), PeerCapabilities.LOCAL_MASK)
                val slice = if (offset in 0 until info.size) info.copyOfRange(offset, info.size) else ByteArray(0)
                gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, slice)
            } else {
                gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_READ_NOT_PERMITTED, offset, null)
            }
        }

        @SuppressLint("MissingPermission")
        override fun onDescriptorWriteRequest(
            device: BluetoothDevice,
            requestId: Int,
            descriptor: BluetoothGattDescriptor,
            preparedWrite: Boolean,
            responseNeeded: Boolean,
            offset: Int,
            value: ByteArray?
        ) {
            if (activeGeneration.get() != generation) return
            if (responseNeeded) {
                gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, value)
            }
        }

        @SuppressLint("MissingPermission")
        override fun onCharacteristicWriteRequest(
            device: BluetoothDevice,
            requestId: Int,
            characteristic: BluetoothGattCharacteristic,
            preparedWrite: Boolean,
            responseNeeded: Boolean,
            offset: Int,
            value: ByteArray?
        ) {
            if (activeGeneration.get() != generation) return
            if (characteristic.uuid != BleProtocolUuids.CHAR_RX_WRITE_UUID || value == null) {
                if (responseNeeded) {
                    gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_FAILURE, offset, null)
                }
                return
            }
            if (responseNeeded) {
                gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, null)
            }
            val payloadCopy = value.copyOf()
            val connectionId = connectionIds[device.address] ?: return
            sessionScope.launch {
                if (activeGeneration.get() == generation &&
                    connectionIds[device.address] == connectionId
                ) {
                    handleIncomingChunk(generation, connectionId, device, payloadCopy)
                }
            }
        }
    }

    private fun createActiveSession(
        generation: Long,
        connectionId: Long,
        device: BluetoothDevice,
        keys: SessionKeys,
        peerIdentityId: String
    ): ActiveSession {
        val session = ActiveSession(device.address, connectionId, peerIdentityId, generation)
        session.channel = ReliableEncryptedChannel(
            role = SessionRole.HEADUNIT,
            sessionKeys = keys,
            maxTransportFrameBytes = { deviceMtus[device.address] ?: ProtocolConstants.MIN_BLE_ATT_PAYLOAD_BYTES },
            sendRawChunk = { chunk ->
                check(isCurrentSession(session) &&
                    notifyDevice(device, chunk, connectionId, session)
                ) { "BLE connection session changed" }
                delay(10L)
            },
            onControlOrMetadataReceived = { _, plaintext ->
                val payload = PeerMetadataPayload.decode(plaintext)
                peerStore.updatePeerMetadata(
                    peerIdentityId, payload.displayName, payload.nameRevision,
                    payload.updatedAtEpochMs, payload.capabilityMask
                )
            }
        )
        return session
    }

    private fun isCurrentSession(session: ActiveSession): Boolean =
        activeGeneration.get() == session.generation &&
            connectionIds[session.address] == session.connectionId &&
            activeChannels[session.address] === session

    private fun cancelSession(session: ActiveSession) {
        session.jobs.forEach { it.cancel() }
        session.probeWaiters.values.forEach { it.cancel() }
    }

    private fun launchSessionJob(session: ActiveSession, block: suspend () -> Unit): Job {
        val job = sessionScope.launch(start = CoroutineStart.LAZY) {
            if (isCurrentSession(session)) block()
        }
        session.jobs += job
        job.invokeOnCompletion { session.jobs -= job }
        job.start()
        return job
    }

    private suspend fun handleIncomingChunk(
        generation: Long,
        connectionId: Long,
        device: BluetoothDevice,
        rawChunk: ByteArray
    ) {
        if (activeGeneration.get() != generation || connectionIds[device.address] != connectionId) return
        val addr = device.address
        val activeEntry = activeChannels[addr]
        if (activeEntry != null) {
            try {
                if (activeEntry.generation != generation || activeEntry.connectionId != connectionId ||
                    !isCurrentSession(activeEntry)
                ) return
                val msg = activeEntry.channel.onRawChunkReceived(rawChunk) ?: return
                if (msg.type == MessageType.SHARE_LINK) {
                    val share = ShareLinkPayload.decode(msg.plaintext)
                    onShareLinkReceived(activeEntry.peerIdentityId, share, msg.isDuplicate)
                } else if (msg.type == MessageType.STATUS_PING && !msg.isDuplicate) {
                    handleCapabilityMessage(activeEntry, msg.plaintext)
                }
                return
            } catch (_: SecurityException) {
                // Fall through ONLY if peer initiated a fresh control handshake/auth message.
            } catch (_: Exception) {
                return
            }
        }

        val reassembler = controlReassemblers.computeIfAbsent(addr) { ChunkReassembler() }
        val assembled = try {
            reassembler.onChunk(rawChunk)
        } catch (_: Exception) {
            null
        } ?: return

        val envelope = try {
            WireEnvelope.decode(assembled)
        } catch (_: Exception) {
            return
        }

        when (envelope.type) {
            MessageType.HANDSHAKE_INIT -> handleFirstTimePairingInit(generation, connectionId, device, envelope)
            MessageType.PAIR_COMMIT -> handleFirstTimePairCommit(generation, connectionId, device, envelope)
            MessageType.SESSION_AUTH_INIT -> handleSilentAuthInit(generation, connectionId, device, envelope)
            MessageType.SESSION_AUTH_CONFIRM -> handleSilentAuthConfirm(generation, connectionId, device, envelope)
            else -> {
                // Fail-closed: drop unauthenticated non-control frames
            }
        }
    }

    private suspend fun handleFirstTimePairingInit(
        generation: Long,
        connectionId: Long,
        device: BluetoothDevice,
        envelope: WireEnvelope
    ) {
        if (activeGeneration.get() != generation) return
        val addr = device.address
        val pending = authServer.handleFirstPairInit(envelope)
        val decisionDeferred = CompletableDeferred<Boolean>()
        pendingPairs[addr] = PendingPair(pending, decisionDeferred, connectionId)

        sendControlEnvelope(generation, connectionId, device, pending.respEnvelope)
        onStateChanged("首次配對請求：${pending.mobileDisplayName}（待驗證提示，等待 SAS 驗證）")

        onPairingPending(
            pending.mobileIdentityId,
            pending.mobileDisplayName,
            pending.material.initialSessionKeys.sasCode
        ) { approved ->
            decisionDeferred.complete(approved)
        }
    }

    private suspend fun handleFirstTimePairCommit(
        generation: Long,
        connectionId: Long,
        device: BluetoothDevice,
        envelope: WireEnvelope
    ) {
        if (activeGeneration.get() != generation) return
        val addr = device.address
        val pairState = pendingPairs[addr] ?: return
        if (pairState.connectionId != connectionId) return
        val pending = pairState.pending
        val approved = withTimeoutOrNull(45_000L) { pairState.decision.await() } == true
        pendingPairs.remove(addr, pairState)
        if (activeGeneration.get() != generation || connectionIds[addr] != connectionId) return

        val (ok, ackOrReject) = authServer.verifyAndAckPairCommit(pending, envelope, approved)
        if (ok) {
            val hintHex = ProtocolCrypto.bytesToHex(ProtocolCrypto.computeIdentityHint6(pending.mobileIdentityId))
            peerStore.saveTrustedPeer(
                TrustedPeerRecord(
                    peerIdentityId = pending.mobileIdentityId,
                    displayName = pending.mobileDisplayName,
                    transportType = "BLE",
                    lastKnownAddress = addr,
                    identityHintHex = hintHex,
                    pairedAtEpochMs = System.currentTimeMillis(),
                    lastConnectedAtEpochMs = System.currentTimeMillis(),
                    isDefault = false,
                    masterPairKey = pending.material.masterPairKey
                )
            )
            val active = createActiveSession(
                generation, connectionId, device, pending.material.initialSessionKeys, pending.mobileIdentityId
            )
            activeChannels[addr]?.let(::cancelSession)
            activeChannels[addr] = active
            startCapabilityNegotiation(active)
            onLifecycleStateChanged(BleLinkUiState.CONNECTED, "paired_ok")
            onStateChanged("永久配對完成：${pending.mobileDisplayName}（之後將自動靜默重連）")
        } else {
            onStateChanged("配對已取消或驗證失敗（未保存信任）")
        }
        sendControlEnvelope(generation, connectionId, device, ackOrReject)
    }

    private suspend fun handleSilentAuthInit(
        generation: Long,
        connectionId: Long,
        device: BluetoothDevice,
        envelope: WireEnvelope
    ) {
        if (activeGeneration.get() != generation) return
        val addr = device.address
        val previousSession = activeChannels[addr]
        val (pending, respOrReject) = authServer.handleSilentAuthInit(envelope)
        if (pending != null) {
            pendingSilentAuths[addr] = PendingSilentAuth(pending, connectionId)
        } else {
            previousSession?.let { previous ->
                if (activeChannels.remove(addr, previous)) cancelSession(previous)
            }
            onStateChanged("已拒絕未授權或金鑰不符之裝置連線")
        }
        sendControlEnvelope(generation, connectionId, device, respOrReject)
    }

    private fun handleSilentAuthConfirm(
        generation: Long,
        connectionId: Long,
        device: BluetoothDevice,
        envelope: WireEnvelope
    ) {
        if (activeGeneration.get() != generation) return
        val addr = device.address
        val pendingState = pendingSilentAuths[addr] ?: return
        if (pendingState.connectionId != connectionId ||
            connectionIds[addr] != connectionId ||
            !pendingSilentAuths.remove(addr, pendingState)
        ) return
        val pending = pendingState.pending
        when (val outcome = authServer.verifySilentAuthConfirm(pending, envelope)) {
            is SessionAuthOutcome.Authenticated -> {
                peerStore.updateLastKnownAddress(outcome.peerIdentityId, addr)
                val active = createActiveSession(
                    generation, connectionId, device, outcome.freshSessionKeys, outcome.peerIdentityId
                )
                activeChannels[addr]?.let(::cancelSession)
                activeChannels[addr] = active
                startCapabilityNegotiation(active)
                onLifecycleStateChanged(BleLinkUiState.CONNECTED, "silent_auth_ok")
                onStateChanged("已自動靜默驗證已配對裝置（免 SAS，全新加密會話）")
            }
            is SessionAuthOutcome.Rejected -> {
                onStateChanged("雙向驗證失敗：${outcome.detail}")
            }
        }
    }

    private fun handleCapabilityMessage(session: ActiveSession, bytes: ByteArray) {
        when (val message = StatusPingCapabilityCodec.decode(bytes)) {
            is StatusPingCapabilityMessage.Request -> launchSessionJob(session) {
                session.channel.sendEncryptedReliable(
                    MessageType.STATUS_PING,
                    StatusPingCapabilityCodec.encodeResponse(message.nonce)
                )
            }
            is StatusPingCapabilityMessage.Response ->
                if (isCurrentSession(session)) {
                    session.probeWaiters[message.nonce]?.complete(message.capabilitiesMask)
                }
            null -> Unit
        }
    }

    private fun startCapabilityNegotiation(session: ActiveSession) {
        session.negotiationJob?.cancel()
        session.negotiationJob = launchSessionJob(session) {
            delay(120L)
            repeat(2) {
                if (!isCurrentSession(session) || session.metadataCapable) return@launchSessionJob
                val nonce = StatusPingCapabilityCodec.newNonce()
                val waiter = CompletableDeferred<Int>()
                session.probeWaiters[nonce] = waiter
                val sendJob = launchSessionJob(session) {
                    if (isCurrentSession(session)) {
                        session.channel.sendEncryptedReliable(MessageType.STATUS_PING, StatusPingCapabilityCodec.encodeRequest(nonce))
                    }
                }
                val caps = withTimeoutOrNull(2_000L) { waiter.await() }
                session.probeWaiters.remove(nonce)
                if (!isCurrentSession(session)) return@launchSessionJob
                if (caps != null && (caps and PeerCapabilities.CAP_PEER_METADATA_V1) != 0) {
                    session.metadataCapable = true
                    session.channel.sendPeerMetadataSync(localMetadataPayload())
                    return@launchSessionJob
                }
                sendJob.cancel()
            }
        }
    }

    fun pushLocalDisplayNameIfConnected() {
        val payload = localMetadataPayload()
        activeChannels.values.forEach { session ->
            if (session.metadataCapable) {
                launchSessionJob(session) {
                    session.channel.sendPeerMetadataUpdate(payload)
                }
            }
        }
    }

    private fun localMetadataPayload(): PeerMetadataPayload = profileProvider().let {
        PeerMetadataPayload(it.displayName, it.nameRevision, it.updatedAtEpochMs, PeerCapabilities.LOCAL_MASK)
    }

    private suspend fun sendControlEnvelope(
        generation: Long,
        connectionId: Long,
        device: BluetoothDevice,
        envelope: WireEnvelope
    ) {
        if (activeGeneration.get() != generation || connectionIds[device.address] != connectionId) return
        val mtu = deviceMtus[device.address] ?: ProtocolConstants.MIN_BLE_ATT_PAYLOAD_BYTES
        for (chunk in FrameFragmenter.fragment(envelope.encode(), transferSeq.getAndIncrement(), mtu)) {
            if (activeGeneration.get() != generation || connectionIds[device.address] != connectionId) return
            if (!notifyDevice(device, chunk.encode(), connectionId)) return
            delay(12L)
        }
    }

    @SuppressLint("MissingPermission")
    private fun notifyDevice(
        device: BluetoothDevice,
        chunk: ByteArray,
        expectedConnectionId: Long? = null,
        expectedSession: ActiveSession? = null
    ): Boolean {
        if (expectedConnectionId != null && connectionIds[device.address] != expectedConnectionId) return false
        if (expectedSession != null && activeChannels[device.address] !== expectedSession) return false
        val server = gattServer ?: return false
        val tx = txCharacteristic ?: return false
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                return server.notifyCharacteristicChanged(device, tx, false, chunk) ==
                    android.bluetooth.BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                tx.value = chunk
                @Suppress("DEPRECATION")
                return server.notifyCharacteristicChanged(device, tx, false)
            }
        } catch (_: Exception) {
            return false
        }
    }
}
