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
 * Persists updater channel (Alpha / Beta / Stable), periodic check settings, and safely migrates
 * any legacy Private-repo GitHub PAT encrypted with Android Keystore AES-256-GCM.
 *
 * Public-repo migration guarantees (v0.1.0-alpha.4):
 * - Anonymous public Release updates require NO PAT (`useOptionalPatForPublicApi` defaults to false).
 * - Any legacy PAT saved in alpha.2/alpha.3 remains encrypted in place, is NEVER logged, is NEVER
 *   sent to non-api.github.com hosts, and can be wiped locally via [clearToken] without attempting
 *   remote revocation on GitHub.
 */
class KeystorePatStore(
    private val context: Context,
    private val keyAlias: String = "yuanav_github_pat_wrap_v1",
    private val prefsName: String = "yuanav_updater_prefs_v1"
) {
    private val prefs get() = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)

    var channel: UpdateChannel
        get() {
            val v2 = prefs.getString(KEY_CHANNEL_V2, null)
            if (v2 != null) {
                return when (v2) {
                    UpdateChannel.STABLE.name -> UpdateChannel.STABLE
                    UpdateChannel.BETA.name -> UpdateChannel.BETA
                    else -> UpdateChannel.ALPHA
                }
            }
            // Safe migration from alpha.2/alpha.3: legacy STABLE stays STABLE; legacy BETA (which
            // previously included alpha prereleases) migrates to ALPHA so alpha testers don't stall.
            return when (prefs.getString(KEY_CHANNEL, null)) {
                UpdateChannel.STABLE.name -> UpdateChannel.STABLE
                else -> UpdateChannel.ALPHA
            }
        }
        set(value) {
            prefs.edit()
                .putString(KEY_CHANNEL_V2, value.name)
                .putString(KEY_CHANNEL, if (value == UpdateChannel.STABLE) UpdateChannel.STABLE.name else UpdateChannel.BETA.name)
                .commit()
        }

    /**
     * When false (default in public-repo mode), updater queries GitHub anonymously even if a legacy
     * PAT from alpha.2/alpha.3 still exists locally. Users can clear the legacy PAT anytime.
     */
    var useOptionalPatForApi: Boolean
        get() = prefs.getBoolean(KEY_USE_OPTIONAL_PAT, false)
        set(value) {
            prefs.edit().putBoolean(KEY_USE_OPTIONAL_PAT, value).commit()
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

    /** Returns an optional PAT ONLY when explicitly enabled by the user; otherwise null (anonymous). */
    fun loadActiveTokenOrNull(): String? = if (useOptionalPatForApi) loadToken() else null

    fun saveToken(rawToken: String): Boolean {
        val trimmed = rawToken.trim()
        if (trimmed.isEmpty()) return clearToken()
        val encrypted = wrap(trimmed.toByteArray(StandardCharsets.UTF_8))
        return prefs.edit()
            .putString(KEY_ENC_PAT, Base64.encodeToString(encrypted, Base64.NO_WRAP))
            .putBoolean(KEY_USE_OPTIONAL_PAT, true)
            .commit()
    }

    fun loadToken(): String? {
        val b64 = prefs.getString(KEY_ENC_PAT, null) ?: return null
        return try {
            String(unwrap(Base64.decode(b64, Base64.NO_WRAP)), StandardCharsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }

    fun clearToken(): Boolean = prefs.edit()
        .remove(KEY_ENC_PAT)
        .putBoolean(KEY_USE_OPTIONAL_PAT, false)
        .commit()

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
        private const val KEY_CHANNEL_V2 = "update_channel_v2"
        private const val KEY_USE_OPTIONAL_PAT = "use_optional_pat_v2"
        private const val KEY_PERIODIC_ENABLED = "periodic_check_enabled"
        private const val KEY_LAST_CHECKED = "last_checked_ms"
    }
}
