/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.updater

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Stores user-provided minimal read-only GitHub PAT encrypted with Android Keystore AES-256-GCM,
 * plus updater channel & periodic reminder preferences. Never logs or exposes plaintext tokens.
 */
class KeystorePatStore(
    private val context: Context,
    private val keyAlias: String = "yuanav_github_pat_wrap_v1",
    private val prefsName: String = "yuanav_updater_prefs_v1"
) {
    private val prefs get() = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)

    var channel: UpdateChannel
        get() = when (prefs.getString(KEY_CHANNEL, UpdateChannel.BETA.name)) {
            UpdateChannel.STABLE.name -> UpdateChannel.STABLE
            else -> UpdateChannel.BETA
        }
        set(value) {
            prefs.edit().putString(KEY_CHANNEL, value.name).commit()
        }

    var periodicCheckEnabled: Boolean
        get() = prefs.getBoolean(KEY_PERIODIC_ENABLED, false)
        set(value) {
            prefs.edit().putBoolean(KEY_PERIODIC_ENABLED, value).commit()
        }

    var lastCheckedEpochMs: Long
        get() = prefs.getLong(KEY_LAST_CHECKED, 0L)
        set(value) {
            prefs.edit().putLong(KEY_LAST_CHECKED, value).commit()
        }

    fun hasToken(): Boolean = !prefs.getString(KEY_ENC_PAT, null).isNullOrBlank()

    fun saveToken(rawToken: String): Boolean {
        val trimmed = rawToken.trim()
        if (trimmed.isEmpty()) return clearToken()
        val encrypted = wrap(trimmed.toByteArray(StandardCharsets.UTF_8))
        return prefs.edit().putString(KEY_ENC_PAT, Base64.encodeToString(encrypted, Base64.NO_WRAP)).commit()
    }

    fun loadToken(): String? {
        val b64 = prefs.getString(KEY_ENC_PAT, null) ?: return null
        return try {
            String(unwrap(Base64.decode(b64, Base64.NO_WRAP)), StandardCharsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }

    fun clearToken(): Boolean = prefs.edit().remove(KEY_ENC_PAT).commit()

    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = ks.getKey(keyAlias, null) as? SecretKey
        if (existing != null) return existing
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(
                keyAlias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    private fun wrap(plain: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = c.iv
        return byteArrayOf(iv.size.toByte()) + iv + c.doFinal(plain)
    }

    private fun unwrap(blob: ByteArray): ByteArray {
        require(blob.size > 14)
        val ivLen = blob[0].toInt() and 0xFF
        val iv = blob.copyOfRange(1, 1 + ivLen)
        val ct = blob.copyOfRange(1 + ivLen, blob.size)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
        return c.doFinal(ct)
    }

    companion object {
        private const val KEY_ENC_PAT = "enc_pat_v1"
        private const val KEY_CHANNEL = "update_channel"
        private const val KEY_PERIODIC_ENABLED = "periodic_check_enabled"
        private const val KEY_LAST_CHECKED = "last_checked_ms"
    }
}
