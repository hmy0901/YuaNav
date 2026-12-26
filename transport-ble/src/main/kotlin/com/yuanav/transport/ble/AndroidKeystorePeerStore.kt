/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.transport.ble

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.yuanav.protocol.SessionKeys
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class AuthorizedPeerRecord(
    val peerId: String,
    val displayName: String,
    val transportHint: String,
    val sasCode: String,
    val pairedAtEpochMs: Long,
    val sessionKeys: SessionKeys
)

/**
 * Persists authorized paired peer session keys wrapped with an Android Keystore AES-256-GCM master key.
 * Keys are never written in plaintext to SharedPreferences or logs.
 */
class AndroidKeystorePeerStore(
    private val context: Context,
    private val keyAlias: String = "yuanav_peer_wrap_key_v1",
    private val prefsName: String = "yuanav_authorized_peers_v1"
) {
    private val prefs get() = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)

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

    fun saveAuthorizedPeer(record: AuthorizedPeerRecord) {
        val blob = serializeKeys(record.sessionKeys)
        val encrypted = wrapWithKeystore(blob)
        val entry = listOf(
            encodeB64(record.peerId.toByteArray()),
            encodeB64(record.displayName.toByteArray()),
            encodeB64(record.transportHint.toByteArray()),
            record.sasCode,
            record.pairedAtEpochMs.toString(),
            encodeB64(encrypted)
        ).joinToString("|")
        prefs.edit().putString("peer_${record.peerId}", entry).apply()
    }

    fun loadAllPeers(): List<AuthorizedPeerRecord> {
        val out = mutableListOf<AuthorizedPeerRecord>()
        for ((k, v) in prefs.all) {
            if (!k.startsWith("peer_") || v !is String) continue
            parseEntry(v)?.let { out.add(it) }
        }
        return out.sortedByDescending { it.pairedAtEpochMs }
    }

    fun findPeer(peerId: String): AuthorizedPeerRecord? {
        val raw = prefs.getString("peer_$peerId", null) ?: return null
        return parseEntry(raw)
    }

    fun revokePeer(peerId: String) {
        prefs.edit().remove("peer_$peerId").apply()
    }

    private fun parseEntry(raw: String): AuthorizedPeerRecord? {
        return try {
            val parts = raw.split("|")
            if (parts.size != 6) return null
            val peerId = String(decodeB64(parts[0]))
            val displayName = String(decodeB64(parts[1]))
            val transportHint = String(decodeB64(parts[2]))
            val sas = parts[3]
            val pairedAt = parts[4].toLong()
            val decrypted = unwrapWithKeystore(decodeB64(parts[5]))
            val keys = deserializeKeys(decrypted, sas)
            AuthorizedPeerRecord(peerId, displayName, transportHint, sas, pairedAt, keys)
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

    private fun serializeKeys(keys: SessionKeys): ByteArray =
        keys.mobileToHeadunitKey + keys.headunitToMobileKey +
            keys.ivSaltMobileToHeadunit + keys.ivSaltHeadunitToMobile

    private fun deserializeKeys(bytes: ByteArray, sas: String): SessionKeys {
        require(bytes.size == 72) { "Invalid session key length: ${bytes.size}" }
        return SessionKeys(
            mobileToHeadunitKey = bytes.copyOfRange(0, 32),
            headunitToMobileKey = bytes.copyOfRange(32, 64),
            ivSaltMobileToHeadunit = bytes.copyOfRange(64, 68),
            ivSaltHeadunitToMobile = bytes.copyOfRange(68, 72),
            sasCode = sas
        )
    }

    private fun encodeB64(bytes: ByteArray): String = Base64.encodeToString(bytes, Base64.NO_WRAP)
    private fun decodeB64(str: String): ByteArray = Base64.decode(str, Base64.NO_WRAP)
}
