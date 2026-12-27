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
import android.os.Build
import android.os.ParcelUuid
import com.yuanav.protocol.ChunkReassembler
import com.yuanav.protocol.FrameFragmenter
import com.yuanav.protocol.HeadunitPairingAndAuthServer
import com.yuanav.protocol.MessageType
import com.yuanav.protocol.ProtocolConstants
import com.yuanav.protocol.ProtocolCrypto
import com.yuanav.protocol.ReliableEncryptedChannel
import com.yuanav.protocol.SessionAuthOutcome
import com.yuanav.protocol.SessionKeys
import com.yuanav.protocol.SessionRole
import com.yuanav.protocol.ShareLinkPayload
import com.yuanav.protocol.WireEnvelope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Headunit BLE GATT Peripheral server (Wire Protocol v2).
 *
 * Key upgrades over alpha.1:
 * - Advertises privacy-safe 6-byte SHA-256 identityHint in ScanResponse manufacturer data (0x594E)
 *   so phones reliably locate this headunit across BLE RPA MAC rotations.
 * - Separates first-time SAS pairing (atomic PAIR_COMMIT / PAIR_COMMIT_ACK) from silent mutual
 *   reconnection (SESSION_AUTH_INIT / RESP / CONFIRM) producing fresh forward-secret SessionKeys.
 * - Strict fail-closed authentication; never touches HFP, A2DP, AVRCP, or OS Bluetooth bonding.
 */
class BleHeadunitGattServer(
    private val context: Context,
    private val headunitIdentityId: String,
    private val headunitDisplayName: String,
    private val peerStore: AndroidKeystorePeerStore,
    private val onStateChanged: (String) -> Unit,
    private val onPairingPending: (peerIdentityId: String, peerName: String, sasCode: String, decide: (Boolean) -> Unit) -> Unit,
    private val onShareLinkReceived: (peerIdentityId: String, payload: ShareLinkPayload, isDuplicate: Boolean) -> Unit
) {
    companion object {
        const val MANUFACTURER_ID_YUANAV = 0x594E // "YN"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val authServer = HeadunitPairingAndAuthServer(
        localIdentityId = headunitIdentityId,
        localDisplayName = headunitDisplayName,
        lookupTrustedPeer = { mobileId -> peerStore.findByIdentityId(mobileId)?.toCredential() }
    )

    private var gattServer: BluetoothGattServer? = null
    private var txCharacteristic: BluetoothGattCharacteristic? = null
    private val deviceMtus = ConcurrentHashMap<String, Int>()
    private val controlReassemblers = ConcurrentHashMap<String, ChunkReassembler>()
    private val activeChannels = ConcurrentHashMap<String, Pair<String, ReliableEncryptedChannel>>() // addr -> (peerIdentityId, channel)
    private val pendingPairs = ConcurrentHashMap<String, Pair<HeadunitPairingAndAuthServer.PendingHeadunitPair, CompletableDeferred<Boolean>>>()
    private val pendingSilentAuths = ConcurrentHashMap<String, HeadunitPairingAndAuthServer.PendingHeadunitSilentAuth>()
    private val transferSeq = AtomicInteger(1)
    private var isAdvertising = false

    private val advertiseCallback = object : AdvertiseCallback() {
        override fun onStartSuccess(settingsInEffect: AdvertiseSettings?) {
            isAdvertising = true
            onStateChanged("BLE v2 廣播中（自動重連就緒，不干擾通話/音樂）")
        }

        override fun onStartFailure(errorCode: Int) {
            isAdvertising = false
            onStateChanged("BLE Peripheral 廣播失敗 (code=$errorCode)，建議切換 LAN 備援")
        }
    }

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        val capability = BleCapabilityInspector.inspect(context)
        if (!capability.bluetoothEnabled) {
            onStateChanged(capability.diagnosticSummary)
            return false
        }
        val btManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            ?: return false

        val server = btManager.openGattServer(context, gattCallback) ?: run {
            onStateChanged("無法建立 BluetoothGattServer")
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
        server.addService(service)

        val advertiser = btManager.adapter?.bluetoothLeAdvertiser
        if (advertiser != null && capability.supportsPeripheralAdvertising) {
            val settings = AdvertiseSettings.Builder()
                .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
                .setConnectable(true)
                .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH)
                .build()
            // Primary packet stays <= 21 bytes (strict 31-byte legacy BLE compatibility)
            val advData = AdvertiseData.Builder()
                .setIncludeDeviceName(false)
                .addServiceUuid(ParcelUuid(BleProtocolUuids.SERVICE_UUID))
                .build()
            // ScanResponse carries privacy-safe 6-byte SHA-256 identityHint for RPA-proof matching
            val hint6 = ProtocolCrypto.computeIdentityHint6(headunitIdentityId)
            val scanResponse = AdvertiseData.Builder()
                .setIncludeDeviceName(false)
                .addManufacturerData(MANUFACTURER_ID_YUANAV, hint6)
                .build()
            advertiser.startAdvertising(settings, advData, scanResponse, advertiseCallback)
        } else {
            onStateChanged("GATT 伺服器已啟動，但車機不支援 BLE Peripheral 廣播；建議啟用 LAN 備援")
        }
        return true
    }

    @SuppressLint("MissingPermission")
    fun stop() {
        val btManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        if (isAdvertising) {
            try {
                btManager?.adapter?.bluetoothLeAdvertiser?.stopAdvertising(advertiseCallback)
            } catch (_: Exception) {
            }
            isAdvertising = false
        }
        try {
            gattServer?.close()
        } catch (_: Exception) {
        }
        gattServer = null
        activeChannels.clear()
        controlReassemblers.clear()
        pendingPairs.clear()
        pendingSilentAuths.clear()
        scope.cancel()
    }

    private val gattCallback = object : BluetoothGattServerCallback() {
        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
            val addr = device.address
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                deviceMtus.putIfAbsent(addr, ProtocolConstants.MIN_BLE_ATT_PAYLOAD_BYTES)
                onStateChanged("BLE 連線建立，等待身分驗證...")
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                activeChannels.remove(addr)
                controlReassemblers.remove(addr)
                pendingPairs.remove(addr)?.second?.complete(false)
                pendingSilentAuths.remove(addr)
                onStateChanged("BLE 連線已中斷（已配對信任保留，導航不受影響）")
            }
        }

        override fun onMtuChanged(device: BluetoothDevice, mtu: Int) {
            deviceMtus[device.address] = maxOf(ProtocolConstants.MIN_BLE_ATT_PAYLOAD_BYTES, mtu - 3)
        }

        @SuppressLint("MissingPermission")
        override fun onCharacteristicReadRequest(
            device: BluetoothDevice,
            requestId: Int,
            offset: Int,
            characteristic: BluetoothGattCharacteristic
        ) {
            if (characteristic.uuid == BleProtocolUuids.CHAR_INFO_READ_UUID) {
                val info = "YuaNav|v2|$headunitIdentityId|$headunitDisplayName".toByteArray(StandardCharsets.UTF_8)
                val slice = if (offset < info.size) info.copyOfRange(offset, info.size) else ByteArray(0)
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
            scope.launch {
                handleIncomingChunk(device, payloadCopy)
            }
        }
    }

    private fun createChannel(device: BluetoothDevice, keys: SessionKeys): ReliableEncryptedChannel =
        ReliableEncryptedChannel(
            role = SessionRole.HEADUNIT,
            sessionKeys = keys,
            maxTransportFrameBytes = { deviceMtus[device.address] ?: ProtocolConstants.MIN_BLE_ATT_PAYLOAD_BYTES },
            sendRawChunk = { chunk ->
                notifyDevice(device, chunk)
                delay(10L)
            }
        )

    private suspend fun handleIncomingChunk(device: BluetoothDevice, rawChunk: ByteArray) {
        val addr = device.address
        val activeEntry = activeChannels[addr]
        if (activeEntry != null) {
            try {
                val msg = activeEntry.second.onRawChunkReceived(rawChunk) ?: return
                if (msg.type == MessageType.SHARE_LINK) {
                    val share = ShareLinkPayload.decode(msg.plaintext)
                    onShareLinkReceived(activeEntry.first, share, msg.isDuplicate)
                }
                return
            } catch (_: SecurityException) {
                // Fall through ONLY if client initiated a fresh control handshake/auth message.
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
            MessageType.HANDSHAKE_INIT -> handleFirstTimePairingInit(device, envelope)
            MessageType.PAIR_COMMIT -> handleFirstTimePairCommit(device, envelope)
            MessageType.SESSION_AUTH_INIT -> handleSilentAuthInit(device, envelope)
            MessageType.SESSION_AUTH_CONFIRM -> handleSilentAuthConfirm(device, envelope)
            else -> {
                // Reject unexpected unauthenticated data frames (fail-closed)
            }
        }
    }

    private suspend fun handleFirstTimePairingInit(device: BluetoothDevice, envelope: WireEnvelope) {
        val addr = device.address
        val pending = authServer.handleFirstPairInit(envelope)
        val decisionDeferred = CompletableDeferred<Boolean>()
        pendingPairs[addr] = pending to decisionDeferred

        sendControlEnvelope(device, pending.respEnvelope)
        onStateChanged("首次配對請求：${pending.mobileDisplayName}（等待 SAS 驗證）")

        onPairingPending(
            pending.mobileIdentityId,
            pending.mobileDisplayName,
            pending.material.initialSessionKeys.sasCode
        ) { approved ->
            decisionDeferred.complete(approved)
        }
    }

    private suspend fun handleFirstTimePairCommit(device: BluetoothDevice, envelope: WireEnvelope) {
        val addr = device.address
        val pairState = pendingPairs[addr] ?: return
        val (pending, decisionDeferred) = pairState
        // Wait up to 45s for the headunit user to tap "Confirm" on the SAS dialog
        val approved = withTimeoutOrNull(45_000L) { decisionDeferred.await() } == true
        pendingPairs.remove(addr)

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
            activeChannels[addr] = pending.mobileIdentityId to createChannel(device, pending.material.initialSessionKeys)
            onStateChanged("永久配對完成：${pending.mobileDisplayName}（之後將自動靜默重連）")
        } else {
            onStateChanged("配對已取消或驗證失敗（未保存信任）")
        }
        sendControlEnvelope(device, ackOrReject)
    }

    private suspend fun handleSilentAuthInit(device: BluetoothDevice, envelope: WireEnvelope) {
        val addr = device.address
        val (pending, respOrReject) = authServer.handleSilentAuthInit(envelope)
        if (pending != null) {
            pendingSilentAuths[addr] = pending
        } else {
            activeChannels.remove(addr)
            onStateChanged("已拒絕未授權或金鑰不符之裝置連線")
        }
        sendControlEnvelope(device, respOrReject)
    }

    private fun handleSilentAuthConfirm(device: BluetoothDevice, envelope: WireEnvelope) {
        val addr = device.address
        val pending = pendingSilentAuths.remove(addr) ?: return
        when (val outcome = authServer.verifySilentAuthConfirm(pending, envelope)) {
            is SessionAuthOutcome.Authenticated -> {
                peerStore.updateLastKnownAddress(outcome.peerIdentityId, addr)
                activeChannels[addr] = outcome.peerIdentityId to createChannel(device, outcome.freshSessionKeys)
                onStateChanged("已自動靜默驗證：${outcome.peerDisplayName}（免 SAS，全新加密會話）")
            }
            is SessionAuthOutcome.Rejected -> {
                activeChannels.remove(addr)
                onStateChanged("雙向驗證失敗：${outcome.detail}")
            }
        }
    }

    private suspend fun sendControlEnvelope(device: BluetoothDevice, envelope: WireEnvelope) {
        val mtu = deviceMtus[device.address] ?: ProtocolConstants.MIN_BLE_ATT_PAYLOAD_BYTES
        for (chunk in FrameFragmenter.fragment(envelope.encode(), transferSeq.getAndIncrement(), mtu)) {
            notifyDevice(device, chunk.encode())
            delay(12L)
        }
    }

    @SuppressLint("MissingPermission")
    private fun notifyDevice(device: BluetoothDevice, chunk: ByteArray) {
        val server = gattServer ?: return
        val tx = txCharacteristic ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            server.notifyCharacteristicChanged(device, tx, false, chunk)
        } else {
            @Suppress("DEPRECATION")
            tx.value = chunk
            @Suppress("DEPRECATION")
            server.notifyCharacteristicChanged(device, tx, false)
        }
    }
}
