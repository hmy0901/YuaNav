/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.protocol

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Directional authenticated-encryption session keys derived from ECDH P-256 + HKDF-SHA256.
 */
data class SessionKeys(
    val mobileToHeadunitKey: ByteArray,
    val headunitToMobileKey: ByteArray,
    val ivSaltMobileToHeadunit: ByteArray,
    val ivSaltHeadunitToMobile: ByteArray,
    val sasCode: String
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SessionKeys) return false
        return mobileToHeadunitKey.contentEquals(other.mobileToHeadunitKey) &&
            headunitToMobileKey.contentEquals(other.headunitToMobileKey) &&
            ivSaltMobileToHeadunit.contentEquals(other.ivSaltMobileToHeadunit) &&
            ivSaltHeadunitToMobile.contentEquals(other.ivSaltHeadunitToMobile) &&
            sasCode == other.sasCode
    }

    override fun hashCode(): Int {
        var r = mobileToHeadunitKey.contentHashCode()
        r = 31 * r + headunitToMobileKey.contentHashCode()
        r = 31 * r + ivSaltMobileToHeadunit.contentHashCode()
        r = 31 * r + ivSaltHeadunitToMobile.contentHashCode()
        r = 31 * r + sasCode.hashCode()
        return r
    }
}

/**
 * Standard JCA cryptography primitives (ECDH P-256, HKDF-SHA256 RFC 5869, AES-256-GCM).
 * No custom cryptographic primitives are invented.
 */
object ProtocolCrypto {
    private const val EC_CURVE = "secp256r1"
    private const val AES_GCM_ALGO = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128
    private const val KEY_BYTES = 32
    private const val IV_SALT_BYTES = 4
    private const val IV_TOTAL_BYTES = 12
    private val secureRandom = SecureRandom()

    fun generateNonce(length: Int = 16): ByteArray =
        ByteArray(length).also { secureRandom.nextBytes(it) }

    fun generateEcdhKeyPair(): KeyPair {
        val kpg = KeyPairGenerator.getInstance("EC")
        kpg.initialize(ECGenParameterSpec(EC_CURVE), secureRandom)
        return kpg.generateKeyPair()
    }

    fun computeEcdhSharedSecret(localPrivateKey: PrivateKey, peerPublicKeyDer: ByteArray): ByteArray {
        val kf = KeyFactory.getInstance("EC")
        val peerPub = kf.generatePublic(X509EncodedKeySpec(peerPublicKeyDer))
        val ka = KeyAgreement.getInstance("ECDH")
        ka.init(localPrivateKey)
        ka.doPhase(peerPub, true)
        return ka.generateSecret()
    }

    /**
     * RFC 5869 HKDF-SHA256 Extract + Expand.
     */
    fun hkdfSha256(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray {
        require(length in 1..(255 * 32)) { "Invalid HKDF length: $length" }
        val effectiveSalt = if (salt.isEmpty()) ByteArray(32) else salt
        val prk = hmacSha256(effectiveSalt, ikm)
        val out = ByteArray(length)
        var t = ByteArray(0)
        var offset = 0
        var counter = 1
        while (offset < length) {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(prk, "HmacSHA256"))
            mac.update(t)
            mac.update(info)
            mac.update(counter.toByte())
            t = mac.doFinal()
            val toCopy = minOf(t.size, length - offset)
            System.arraycopy(t, 0, out, offset, toCopy)
            offset += toCopy
            counter++
        }
        return out
    }

    fun deriveSessionKeys(
        sharedSecret: ByteArray,
        mobilePubDer: ByteArray,
        headunitPubDer: ByteArray,
        mobileNonce: ByteArray,
        headunitNonce: ByteArray
    ): SessionKeys {
        val transcript = ByteBuffer.allocate(
            mobilePubDer.size + headunitPubDer.size + mobileNonce.size + headunitNonce.size
        )
            .put(mobilePubDer)
            .put(headunitPubDer)
            .put(mobileNonce)
            .put(headunitNonce)
            .array()

        val transcriptHash = MessageDigest.getInstance("SHA-256").digest(transcript)
        val m2hKey = hkdfSha256(
            sharedSecret,
            transcriptHash,
            "YuaNav-v1-m2h-key".toByteArray(StandardCharsets.UTF_8),
            KEY_BYTES
        )
        val h2mKey = hkdfSha256(
            sharedSecret,
            transcriptHash,
            "YuaNav-v1-h2m-key".toByteArray(StandardCharsets.UTF_8),
            KEY_BYTES
        )
        val ivSalts = hkdfSha256(
            sharedSecret,
            transcriptHash,
            "YuaNav-v1-iv-salts".toByteArray(StandardCharsets.UTF_8),
            IV_SALT_BYTES * 2
        )
        val sasBytes = hkdfSha256(
            sharedSecret,
            transcriptHash,
            "YuaNav-v1-sas".toByteArray(StandardCharsets.UTF_8),
            4
        )
        val sasUnsigned = ByteBuffer.wrap(sasBytes).order(ByteOrder.BIG_ENDIAN).getInt().toLong() and 0xFFFFFFFFL
        val sasCode = String.format("%06d", sasUnsigned % 1_000_000L)

        return SessionKeys(
            mobileToHeadunitKey = m2hKey,
            headunitToMobileKey = h2mKey,
            ivSaltMobileToHeadunit = ivSalts.copyOfRange(0, IV_SALT_BYTES),
            ivSaltHeadunitToMobile = ivSalts.copyOfRange(IV_SALT_BYTES, IV_SALT_BYTES * 2),
            sasCode = sasCode
        )
    }

    /**
     * Encrypts plaintext with AES-256-GCM using deterministic 96-bit IV (4-byte salt + 8-byte monotonic counter).
     */
    fun encryptAesGcm(
        key32: ByteArray,
        ivSalt4: ByteArray,
        counter: Long,
        plaintext: ByteArray,
        associatedData: ByteArray
    ): ByteArray {
        require(key32.size == KEY_BYTES) { "AES-256 key must be 32 bytes" }
        require(ivSalt4.size == IV_SALT_BYTES) { "IV salt must be 4 bytes" }
        require(counter >= 0) { "Counter must be non-negative" }

        val iv = buildIv(ivSalt4, counter)
        val cipher = Cipher.getInstance(AES_GCM_ALGO)
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key32, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD(associatedData)
        return cipher.doFinal(plaintext)
    }

    fun decryptAesGcm(
        key32: ByteArray,
        ivSalt4: ByteArray,
        counter: Long,
        ciphertextWithTag: ByteArray,
        associatedData: ByteArray
    ): ByteArray {
        require(key32.size == KEY_BYTES) { "AES-256 key must be 32 bytes" }
        require(ivSalt4.size == IV_SALT_BYTES) { "IV salt must be 4 bytes" }
        require(counter >= 0) { "Counter must be non-negative" }

        val iv = buildIv(ivSalt4, counter)
        val cipher = Cipher.getInstance(AES_GCM_ALGO)
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key32, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD(associatedData)
        return try {
            cipher.doFinal(ciphertextWithTag)
        } catch (e: Exception) {
            throw SecurityException("AES-GCM authentication failed", e)
        }
    }

    /**
     * Builds canonical AAD binding protocol version, flags, messageType, messageId, and counter.
     */
    fun buildEnvelopeAad(
        version: Byte,
        flags: Byte,
        type: MessageType,
        messageId: Long,
        counter: Long
    ): ByteArray = ByteBuffer.allocate(19)
        .order(ByteOrder.BIG_ENDIAN)
        .put(version)
        .put(flags)
        .put(type.code)
        .putLong(messageId)
        .putLong(counter)
        .array()

    private fun buildIv(salt4: ByteArray, counter: Long): ByteArray =
        ByteBuffer.allocate(IV_TOTAL_BYTES)
            .order(ByteOrder.BIG_ENDIAN)
            .put(salt4)
            .putLong(counter)
            .array()

    private fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }
}
