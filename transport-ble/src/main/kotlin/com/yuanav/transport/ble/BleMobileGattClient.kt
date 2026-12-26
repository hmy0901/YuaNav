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
import com.yuanav.protocol.ChunkReassembler
import com.yuanav.protocol.EnvelopeFlags
import com.yuanav.protocol.FrameFragmenter
import com.yuanav.protocol.HandshakePayload
import com.yuanav.protocol.MessageType
import com.yuanav.protocol.ProtocolConstants
import com.yuanav.protocol.ProtocolCrypto
import com.yuanav.protocol.ReliableEncryptedChannel
import com.yuanav.protocol.SendResult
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
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicInteger

data class DiscoveredBleHeadunit(
    val address: String,
    val name: String,
    val rssi: Int,
    val device: BluetoothDevice
)

/**
 * Mobile BLE GATT Central client for scanning, ECDH+SAS pairing, and sending raw share links.
 * Strictly NEVER touches HFP, A2DP, or AVRCP.
 */
class BleMobileGattClient(
    private val context: Context,
    private val mobileDeviceId: String,
    private val mobileDisplayName: String,
    private val peerStore: AndroidKeystorePeerStore
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var activeGatt: BluetoothGatt? = null
    private var rxChar: BluetoothGattCharacteristic? = null
    private var usableMtu: Int = ProtocolConstants.MIN_BLE_ATT_PAYLOAD_BYTES
    private var connectedDeferred: CompletableDeferred<Boolean>? = null
    private var handshakeRespDeferred: CompletableDeferred<HandshakePayload>? = null
    private var activeChannel: ReliableEncryptedChannel? = null
    private val handshakeReassembler = ChunkReassembler()
    private val transferSeq = AtomicInteger(1)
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
                onFound(
                    DiscoveredBleHeadunit(
                        address = dev.address,
                        name = dev.name ?: "YuaNav 車機 (${dev.address.takeLast(5)})",
                        rssi = result.rssi,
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

    @SuppressLint("MissingPermission")
    suspend fun connect(address: String, timeoutMs: Long = 10_000L): Boolean {
        disconnect()
        val btManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            ?: return false
        val device = btManager.adapter?.getRemoteDevice(address) ?: return false
        val deferred = CompletableDeferred<Boolean>()
        connectedDeferred = deferred
        activeGatt = device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
        val ok = withTimeoutOrNull(timeoutMs) { deferred.await() } == true
        if (ok) {
            peerStore.findPeer(address)?.let { peer ->
                activeChannel = createChannel(peer.sessionKeys)
            }
        }
        return ok
    }

    /**
     * Initiates ECDH P-256 pairing and returns the 6-digit SAS verification code and an approval callback.
     */
    suspend fun initiatePairing(
        address: String,
        fallbackName: String,
        timeoutMs: Long = 8_000L
    ): Pair<String, () -> Unit>? {
        val keyPair = ProtocolCrypto.generateEcdhKeyPair()
        val mobileNonce = ProtocolCrypto.generateNonce(16)
        val initPayload = HandshakePayload(
            deviceId = mobileDeviceId,
            displayName = mobileDisplayName,
            publicKeyDer = keyPair.public.encoded,
            nonce = mobileNonce
        )
        val env = WireEnvelope(
            flags = EnvelopeFlags.CONTROL,
            type = MessageType.HANDSHAKE_INIT,
            messageId = System.currentTimeMillis(),
            counter = 0L,
            payload = initPayload.encode()
        )
        val respDeferred = CompletableDeferred<HandshakePayload>()
        handshakeRespDeferred = respDeferred
        val chunks = FrameFragmenter.fragment(env.encode(), transferSeq.getAndIncrement(), usableMtu)
        for (chunk in chunks) {
            writeRxChunk(chunk.encode())
            delay(18L)
        }

        val resp = withTimeoutOrNull(timeoutMs) { respDeferred.await() } ?: return null
        val sharedSecret = ProtocolCrypto.computeEcdhSharedSecret(keyPair.private, resp.publicKeyDer)
        val sessionKeys = ProtocolCrypto.deriveSessionKeys(
            sharedSecret = sharedSecret,
            mobilePubDer = keyPair.public.encoded,
            headunitPubDer = resp.publicKeyDer,
            mobileNonce = mobileNonce,
            headunitNonce = resp.nonce
        )
        val approve = {
            peerStore.saveAuthorizedPeer(
                AuthorizedPeerRecord(
                    peerId = address,
                    displayName = resp.displayName.ifBlank { fallbackName },
                    transportHint = "BLE:$address",
                    sasCode = sessionKeys.sasCode,
                    pairedAtEpochMs = System.currentTimeMillis(),
                    sessionKeys = sessionKeys
                )
            )
            activeChannel = createChannel(sessionKeys)
        }
        return sessionKeys.sasCode to approve
    }

    suspend fun sendShareLink(address: String, payload: ShareLinkPayload): SendResult {
        val peer = peerStore.findPeer(address)
            ?: return SendResult.Failed("此車機尚未完成配對授權")
        if (activeGatt == null) {
            val connected = connect(address)
            if (!connected) return SendResult.Failed("BLE 連線車機失敗")
        }
        val channel = activeChannel ?: createChannel(peer.sessionKeys).also { activeChannel = it }
        return channel.sendShareLink(payload)
    }

    @SuppressLint("MissingPermission")
    fun disconnect() {
        try {
            activeGatt?.disconnect()
            activeGatt?.close()
        } catch (_: Exception) {
        }
        activeGatt = null
        rxChar = null
        activeChannel = null
    }

    private fun createChannel(keys: SessionKeys): ReliableEncryptedChannel =
        ReliableEncryptedChannel(
            role = SessionRole.MOBILE,
            sessionKeys = keys,
            maxTransportFrameBytes = { usableMtu },
            sendRawChunk = { chunk ->
                writeRxChunk(chunk)
                delay(15L)
            }
        )

    @SuppressLint("MissingPermission")
    private fun writeRxChunk(bytes: ByteArray) {
        val gatt = activeGatt ?: throw IllegalStateException("BLE GATT not connected")
        val rx = rxChar ?: throw IllegalStateException("RX characteristic unavailable")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            gatt.writeCharacteristic(rx, bytes, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT)
        } else {
            @Suppress("DEPRECATION")
            rx.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            @Suppress("DEPRECATION")
            rx.value = bytes
            @Suppress("DEPRECATION")
            gatt.writeCharacteristic(rx)
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                gatt.requestMtu(247)
                gatt.discoverServices()
            } else {
                connectedDeferred?.complete(false)
            }
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) {
                usableMtu = maxOf(ProtocolConstants.MIN_BLE_ATT_PAYLOAD_BYTES, mtu - 3)
            }
        }

        @SuppressLint("MissingPermission")
        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            val svc = gatt.getService(BleProtocolUuids.SERVICE_UUID)
            rxChar = svc?.getCharacteristic(BleProtocolUuids.CHAR_RX_WRITE_UUID)
            val tx = svc?.getCharacteristic(BleProtocolUuids.CHAR_TX_NOTIFY_UUID)
            if (rxChar == null || tx == null) {
                connectedDeferred?.complete(false)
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
                connectedDeferred?.complete(true)
            }
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            connectedDeferred?.complete(status == BluetoothGatt.GATT_SUCCESS)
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
            val pendingHs = handshakeRespDeferred
            if (pendingHs != null && !pendingHs.isCompleted) {
                val assembled = try {
                    handshakeReassembler.onChunk(bytes)
                } catch (_: Exception) {
                    null
                }
                if (assembled != null) {
                    val env = WireEnvelope.decode(assembled)
                    if (env.type == MessageType.HANDSHAKE_RESP) {
                        pendingHs.complete(HandshakePayload.decode(env.payload))
                        return@launch
                    }
                }
            }
            activeChannel?.onRawChunkReceived(bytes)
        }
    }
}
