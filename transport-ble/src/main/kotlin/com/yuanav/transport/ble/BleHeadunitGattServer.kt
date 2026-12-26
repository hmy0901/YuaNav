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
import com.yuanav.protocol.EnvelopeFlags
import com.yuanav.protocol.FrameFragmenter
import com.yuanav.protocol.HandshakePayload
import com.yuanav.protocol.MessageType
import com.yuanav.protocol.ProtocolConstants
import com.yuanav.protocol.ProtocolCrypto
import com.yuanav.protocol.ReliableEncryptedChannel
import com.yuanav.protocol.SessionKeys
import com.yuanav.protocol.SessionRole
import com.yuanav.protocol.ShareLinkPayload
import com.yuanav.protocol.WireEnvelope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Headunit BLE GATT Peripheral server.
 * Handles ECDH P-256 pairing handshake with SAS confirmation and encrypted reliable SHARE_LINK reception.
 * Does NOT interact with HFP, A2DP, or AVRCP audio profiles.
 */
class BleHeadunitGattServer(
    private val context: Context,
    private val headunitDeviceId: String,
    private val headunitDisplayName: String,
    private val peerStore: AndroidKeystorePeerStore,
    private val onStateChanged: (String) -> Unit,
    private val onPairingPending: (peerId: String, peerName: String, sasCode: String, approve: () -> Unit) -> Unit,
    private val onShareLinkReceived: (peerId: String, payload: ShareLinkPayload, isDuplicate: Boolean) -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var gattServer: BluetoothGattServer? = null
    private var txCharacteristic: BluetoothGattCharacteristic? = null
    private val deviceMtus = ConcurrentHashMap<String, Int>()
    private val handshakeReassemblers = ConcurrentHashMap<String, ChunkReassembler>()
    private val activeChannels = ConcurrentHashMap<String, ReliableEncryptedChannel>()
    private val transferSeq = AtomicInteger(1)
    private var isAdvertising = false

    private val advertiseCallback = object : AdvertiseCallback() {
        override fun onStartSuccess(settingsInEffect: AdvertiseSettings?) {
            isAdvertising = true
            onStateChanged("BLE 廣播中（GATT 待命中，不干擾通話/媒體音訊）")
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
                .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_BALANCED)
                .setConnectable(true)
                .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM)
                .build()
            val data = AdvertiseData.Builder()
                .setIncludeDeviceName(false)
                .addServiceUuid(ParcelUuid(BleProtocolUuids.SERVICE_UUID))
                .build()
            advertiser.startAdvertising(settings, data, advertiseCallback)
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
        handshakeReassemblers.clear()
        scope.cancel()
    }

    private val gattCallback = object : BluetoothGattServerCallback() {
        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
            val addr = device.address
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                deviceMtus.putIfAbsent(addr, ProtocolConstants.MIN_BLE_ATT_PAYLOAD_BYTES)
                restoreAuthorizedChannelIfPresent(device)
                onStateChanged("手機已連線 BLE GATT：$addr")
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                activeChannels.remove(addr)
                handshakeReassemblers.remove(addr)
                onStateChanged("BLE 連線已中斷（車機導航不受影響）")
            }
        }

        override fun onMtuChanged(device: BluetoothDevice, mtu: Int) {
            val usable = maxOf(ProtocolConstants.MIN_BLE_ATT_PAYLOAD_BYTES, mtu - 3)
            deviceMtus[device.address] = usable
        }

        @SuppressLint("MissingPermission")
        override fun onCharacteristicReadRequest(
            device: BluetoothDevice,
            requestId: Int,
            offset: Int,
            characteristic: BluetoothGattCharacteristic
        ) {
            if (characteristic.uuid == BleProtocolUuids.CHAR_INFO_READ_UUID) {
                val info = "YuaNav|v1|$headunitDeviceId|$headunitDisplayName".toByteArray(StandardCharsets.UTF_8)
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

    private fun restoreAuthorizedChannelIfPresent(device: BluetoothDevice) {
        val peer = peerStore.findPeer(device.address) ?: return
        activeChannels[device.address] = createChannel(device, peer.sessionKeys)
    }

    private fun createChannel(device: BluetoothDevice, keys: SessionKeys): ReliableEncryptedChannel =
        ReliableEncryptedChannel(
            role = SessionRole.HEADUNIT,
            sessionKeys = keys,
            maxTransportFrameBytes = { deviceMtus[device.address] ?: ProtocolConstants.MIN_BLE_ATT_PAYLOAD_BYTES },
            sendRawChunk = { chunk -> notifyDevice(device, chunk) }
        )

    private suspend fun handleIncomingChunk(device: BluetoothDevice, rawChunk: ByteArray) {
        val existingChannel = activeChannels[device.address]
        if (existingChannel != null) {
            try {
                val msg = existingChannel.onRawChunkReceived(rawChunk) ?: return
                if (msg.type == MessageType.SHARE_LINK) {
                    val share = ShareLinkPayload.decode(msg.plaintext)
                    onShareLinkReceived(device.address, share, msg.isDuplicate)
                }
                return
            } catch (_: SecurityException) {
                // Might be a fresh pairing handshake request; fall through only if unencrypted HANDSHAKE_INIT.
            } catch (_: Exception) {
                return
            }
        }

        val reassembler = handshakeReassemblers.computeIfAbsent(device.address) { ChunkReassembler() }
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

        if (envelope.type == MessageType.HANDSHAKE_INIT) {
            val init = HandshakePayload.decode(envelope.payload)
            val keyPair = ProtocolCrypto.generateEcdhKeyPair()
            val headunitNonce = ProtocolCrypto.generateNonce(16)
            val sharedSecret = ProtocolCrypto.computeEcdhSharedSecret(keyPair.private, init.publicKeyDer)
            val keys = ProtocolCrypto.deriveSessionKeys(
                sharedSecret = sharedSecret,
                mobilePubDer = init.publicKeyDer,
                headunitPubDer = keyPair.public.encoded,
                mobileNonce = init.nonce,
                headunitNonce = headunitNonce
            )

            val respPayload = HandshakePayload(
                deviceId = headunitDeviceId,
                displayName = headunitDisplayName,
                publicKeyDer = keyPair.public.encoded,
                nonce = headunitNonce
            )
            val respEnv = WireEnvelope(
                flags = EnvelopeFlags.CONTROL,
                type = MessageType.HANDSHAKE_RESP,
                messageId = envelope.messageId,
                counter = 0L,
                payload = respPayload.encode()
            )
            val mtu = deviceMtus[device.address] ?: ProtocolConstants.MIN_BLE_ATT_PAYLOAD_BYTES
            for (chunk in FrameFragmenter.fragment(respEnv.encode(), transferSeq.getAndIncrement(), mtu)) {
                notifyDevice(device, chunk.encode())
            }

            onPairingPending(device.address, init.displayName, keys.sasCode) {
                peerStore.saveAuthorizedPeer(
                    AuthorizedPeerRecord(
                        peerId = device.address,
                        displayName = init.displayName,
                        transportHint = "BLE:${device.address}",
                        sasCode = keys.sasCode,
                        pairedAtEpochMs = System.currentTimeMillis(),
                        sessionKeys = keys
                    )
                )
                activeChannels[device.address] = createChannel(device, keys)
                onStateChanged("已授權配對手機：${init.displayName} (SAS ${keys.sasCode})")
            }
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
