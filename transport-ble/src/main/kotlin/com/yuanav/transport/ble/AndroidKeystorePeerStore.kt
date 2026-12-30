/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.transport.ble

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.yuanav.protocol.ProtocolCrypto
import com.yuanav.protocol.TrustedPeerCredential
import com.yuanav.protocol.AckPayload
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class TrustedPeerRecord(
    val peerIdentityId: String,
    val displayName: String,
    val transportType: String, // "BLE" or "LAN"
    val lastKnownAddress: String,
    val identityHintHex: String,
    val pairedAtEpochMs: Long,
    val lastConnectedAtEpochMs: Long,
    val isDefault: Boolean,
    val masterPairKey: ByteArray,
    val nameRevision: Long = 0L,
    val nameUpdatedAtEpochMs: Long = 0L,
    val capabilitiesMask: Int = 0
) {
    fun toCredential(): TrustedPeerCredential =
        TrustedPeerCredential(peerIdentityId, displayName, masterPairKey)

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is TrustedPeerRecord) return false
        return peerIdentityId == other.peerIdentityId &&
            displayName == other.displayName &&
            transportType == other.transportType &&
            lastKnownAddress == other.lastKnownAddress &&
            identityHintHex == other.identityHintHex &&
            pairedAtEpochMs == other.pairedAtEpochMs &&
            lastConnectedAtEpochMs == other.lastConnectedAtEpochMs &&
            isDefault == other.isDefault &&
            nameRevision == other.nameRevision &&
            nameUpdatedAtEpochMs == other.nameUpdatedAtEpochMs &&
            capabilitiesMask == other.capabilitiesMask &&
            masterPairKey.contentEquals(other.masterPairKey)
    }

    override fun hashCode(): Int {
        var r = peerIdentityId.hashCode()
        r = 31 * r + displayName.hashCode()
        r = 31 * r + transportType.hashCode()
        r = 31 * r + lastKnownAddress.hashCode()
        r = 31 * r + identityHintHex.hashCode()
        r = 31 * r + pairedAtEpochMs.hashCode()
        r = 31 * r + lastConnectedAtEpochMs.hashCode()
        r = 31 * r + isDefault.hashCode()
        r = 31 * r + nameRevision.hashCode()
        r = 31 * r + nameUpdatedAtEpochMs.hashCode()
        r = 31 * r + capabilitiesMask
        r = 31 * r + masterPairKey.contentHashCode()
        return r
    }
}

/**
 * Persists permanently paired peers keyed strictly by stable application-layer [peerIdentityId]
 * (NEVER BLE MAC address). Wraps each 32-byte [masterPairKey] with an Android Keystore AES-256-GCM
 * master key and flushes synchronously via commit() so kills/reboots never drop pairing trust.
 */
class AndroidKeystorePeerStore(
    private val context: Context,
    private val keyAlias: String = "yuanav_peer_wrap_key_v2",
    private val prefsName: String = "yuanav_trusted_peers_v2"
) {
    private val prefs get() = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)

    var autoSendToDefaultEnabled: Boolean
        get() = prefs.getBoolean(KEY_AUTO_SEND, true)
        set(value) {
            prefs.edit().putBoolean(KEY_AUTO_SEND, value).commit()
        }

    var defaultPeerIdentityId: String?
        get() = prefs.getString(KEY_DEFAULT_PEER_ID, null)
        private set(value) {
            prefs.edit().putString(KEY_DEFAULT_PEER_ID, value).commit()
        }

    private fun getOrCreateMasterKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = ks.getKey(keyAlias, null) as? SecretKey
        if (existing != null) return existing

        val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        val spec = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGen.init(spec)
        return keyGen.generateKey()
    }

    @Synchronized
    fun saveTrustedPeer(record: TrustedPeerRecord): Boolean {
        require(record.masterPairKey.size == ProtocolCrypto.KEY_BYTES) {
            "masterPairKey must be 32 bytes"
        }
        val encryptedKey = wrapWithKeystore(record.masterPairKey)
        val entry = listOf(
            encodeB64(record.peerIdentityId.toByteArray()),
            encodeB64(record.displayName.toByteArray()),
            encodeB64(record.transportType.toByteArray()),
            encodeB64(record.lastKnownAddress.toByteArray()),
            record.identityHintHex,
            record.pairedAtEpochMs.toString(),
            record.lastConnectedAtEpochMs.toString(),
            encodeB64(encryptedKey)
        ).joinToString("|")

        val editor = prefs.edit().putString(peerPrefKey(record.peerIdentityId), entry)
        val currentDefault = defaultPeerIdentityId
        if (record.isDefault || currentDefault == null || findByIdentityId(currentDefault) == null) {
            editor.putString(KEY_DEFAULT_PEER_ID, record.peerIdentityId)
        }
        return editor.commit()
    }

    @Synchronized
    fun loadAllPeers(): List<TrustedPeerRecord> {
        val defId = defaultPeerIdentityId
        val out = mutableListOf<TrustedPeerRecord>()
        for ((k, v) in prefs.all) {
            if (!k.startsWith(PEER_KEY_PREFIX) || v !is String) continue
            parseEntry(v, defId)?.let { out.add(it) }
        }
        return out.sortedWith(
            compareByDescending<TrustedPeerRecord> { it.isDefault }
                .thenByDescending { it.lastConnectedAtEpochMs }
                .thenByDescending { it.pairedAtEpochMs }
        )
    }

    @Synchronized
    fun findByIdentityId(peerIdentityId: String): TrustedPeerRecord? {
        val raw = prefs.getString(peerPrefKey(peerIdentityId), null) ?: return null
        return parseEntry(raw, defaultPeerIdentityId)
    }

    @Synchronized
    fun findByHintHex(hintHex: String): TrustedPeerRecord? =
        loadAllPeers().firstOrNull { it.identityHintHex.equals(hintHex, ignoreCase = true) }

    @Synchronized
    fun getDefaultPeer(): TrustedPeerRecord? {
        val peers = loadAllPeers()
        if (peers.isEmpty()) return null
        val defId = defaultPeerIdentityId
        if (defId != null) {
            peers.firstOrNull { it.peerIdentityId == defId }?.let { return it }
        }
        // Only auto-select when unambiguous (exactly one paired peer)
        return if (peers.size == 1) peers.first() else null
    }

    @Synchronized
    fun setDefaultPeer(peerIdentityId: String): Boolean {
        if (findByIdentityId(peerIdentityId) == null) return false
        return prefs.edit().putString(KEY_DEFAULT_PEER_ID, peerIdentityId).commit()
    }

    @Synchronized
    fun updateLastKnownAddress(peerIdentityId: String, newAddress: String, connectedAtMs: Long = System.currentTimeMillis()) {
        val existing = findByIdentityId(peerIdentityId) ?: return
        saveTrustedPeer(
            existing.copy(
                lastKnownAddress = newAddress,
                lastConnectedAtEpochMs = connectedAtMs
            )
        )
    }

    @Synchronized
    fun updatePeerMetadata(
        peerIdentityId: String,
        displayName: String,
        revision: Long,
        updatedAtEpochMs: Long,
        capabilitiesMask: Int
    ): Int {
        if (revision < 0L || updatedAtEpochMs < 0L) return AckPayload.STATUS_BAD_FORMAT
        val normalized = try {
            com.yuanav.protocol.DisplayNameRules.normalizeAndValidate(displayName)
        } catch (_: Exception) {
            return AckPayload.STATUS_BAD_FORMAT
        }
        val existing = findByIdentityId(peerIdentityId) ?: return AckPayload.STATUS_METADATA_UNAUTHORIZED
        when {
            revision < existing.nameRevision -> return AckPayload.STATUS_METADATA_STALE
            revision == existing.nameRevision && normalized == existing.displayName -> return AckPayload.STATUS_OK
            revision == existing.nameRevision -> return AckPayload.STATUS_METADATA_CONFLICT
        }
        val key = peerPrefKey(peerIdentityId)
        val fields = prefs.getString(key, null)?.split("|") ?: return AckPayload.STATUS_METADATA_UNAUTHORIZED
        if (fields.size != 8) return AckPayload.STATUS_BAD_FORMAT
        val replacement = fields.toMutableList()
        replacement[1] = encodeB64(normalized.toByteArray(Charsets.UTF_8))
        val storedCapabilities = capabilitiesMask and com.yuanav.protocol.PeerCapabilities.LOCAL_MASK
        val sidecar = listOf(
            revision.toString(),
            updatedAtEpochMs.toString(),
            storedCapabilities.toString(),
            encodeB64(normalized.toByteArray(Charsets.UTF_8))
        ).joinToString("|")
        val committed = prefs.edit()
            .putString(key, replacement.joinToString("|"))
            .putString(peerMetadataKey(peerIdentityId), sidecar)
            .commit()
        return if (committed) AckPayload.STATUS_OK else AckPayload.STATUS_BAD_FORMAT
    }

    @Synchronized
    fun revokePeer(peerIdentityId: String): Boolean {
        val editor = prefs.edit().remove(peerPrefKey(peerIdentityId)).remove(peerMetadataKey(peerIdentityId))
        if (defaultPeerIdentityId == peerIdentityId) {
            editor.remove(KEY_DEFAULT_PEER_ID)
        }
        val ok = editor.commit()
        // If exactly one other peer remains, leave default explicit (user chooses) or unset
        return ok
    }

    private fun parseEntry(raw: String, currentDefaultId: String?): TrustedPeerRecord? {
        return try {
            val parts = raw.split("|")
            if (parts.size != 8) return null
            val peerId = String(decodeB64(parts[0]))
            val displayName = String(decodeB64(parts[1]))
            val transportType = String(decodeB64(parts[2]))
            val lastAddr = String(decodeB64(parts[3]))
            val hintHex = parts[4]
            val pairedAt = parts[5].toLong()
            val lastConn = parts[6].toLong()
            val masterKey = unwrapWithKeystore(decodeB64(parts[7]))
            if (masterKey.size != ProtocolCrypto.KEY_BYTES) return null
            val sidecar = parseMetadata(peerId)
            TrustedPeerRecord(
                peerIdentityId = peerId,
                displayName = displayName,
                transportType = transportType,
                lastKnownAddress = lastAddr,
                identityHintHex = hintHex,
                pairedAtEpochMs = pairedAt,
                lastConnectedAtEpochMs = lastConn,
                isDefault = peerId == currentDefaultId,
                masterPairKey = masterKey,
                nameRevision = sidecar?.first ?: 0L,
                nameUpdatedAtEpochMs = sidecar?.second ?: 0L,
                capabilitiesMask = sidecar?.third ?: 0
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun wrapWithKeystore(plaintext: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateMasterKey())
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plaintext)
        return byteArrayOf(iv.size.toByte()) + iv + ciphertext
    }

    private fun unwrapWithKeystore(blob: ByteArray): ByteArray {
        require(blob.size > 14) { "Invalid wrapped blob" }
        val ivLen = blob[0].toInt() and 0xFF
        val iv = blob.copyOfRange(1, 1 + ivLen)
        val ciphertext = blob.copyOfRange(1 + ivLen, blob.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateMasterKey(), GCMParameterSpec(128, iv))
        return cipher.doFinal(ciphertext)
    }

    private fun peerPrefKey(peerIdentityId: String): String = "$PEER_KEY_PREFIX$peerIdentityId"
    private fun peerMetadataKey(peerIdentityId: String): String = "$PEER_METADATA_PREFIX$peerIdentityId"
    private fun parseMetadata(peerIdentityId: String): Triple<Long, Long, Int>? {
        return try {
            val fields = prefs.getString(peerMetadataKey(peerIdentityId), null)?.split("|") ?: return null
            if (fields.size != 4) return null
            val revision = fields[0].toLong()
            val updatedAt = fields[1].toLong()
            val caps = fields[2].toInt()
            val entry = prefs.getString(peerPrefKey(peerIdentityId), null)?.split("|") ?: return null
            if (entry.size != 8 || revision < 0L || updatedAt < 0L ||
                fields[3] != encodeB64(decodeB64(entry[1]))
            ) null else Triple(revision, updatedAt, caps)
        } catch (_: Exception) {
            null
        }
    }

    private fun encodeB64(bytes: ByteArray): String = Base64.encodeToString(bytes, Base64.NO_WRAP)
    private fun decodeB64(str: String): ByteArray = Base64.decode(str, Base64.NO_WRAP)

    companion object {
        private const val PEER_KEY_PREFIX = "trusted_peer_"
        private const val PEER_METADATA_PREFIX = "peer_meta_v1_"
        private const val KEY_DEFAULT_PEER_ID = "default_peer_identity_id"
        private const val KEY_AUTO_SEND = "auto_send_default_enabled"
    }
}
