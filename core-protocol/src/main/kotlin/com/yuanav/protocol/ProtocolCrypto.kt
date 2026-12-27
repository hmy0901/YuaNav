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
 * Always freshly derived per connection in Wire Protocol v2 (forward secrecy, unique AEAD nonces).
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
 * First-time SAS pairing output containing persistent 32-byte masterPairKey, atomic commit MACs,
 * and initial forward-secret session keys.
 */
data class PairingMaterial(
    val masterPairKey: ByteArray,
    val initialSessionKeys: SessionKeys,
    val mobileCommitMac: ByteArray,
    val headunitCommitMac: ByteArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PairingMaterial) return false
        return masterPairKey.contentEquals(other.masterPairKey) &&
            initialSessionKeys == other.initialSessionKeys &&
            mobileCommitMac.contentEquals(other.mobileCommitMac) &&
            headunitCommitMac.contentEquals(other.headunitCommitMac)
    }

    override fun hashCode(): Int {
        var r = masterPairKey.contentHashCode()
        r = 31 * r + initialSessionKeys.hashCode()
        r = 31 * r + mobileCommitMac.contentHashCode()
        r = 31 * r + headunitCommitMac.contentHashCode()
        return r
    }
}

/**
 * Standard JCA cryptography primitives (ECDH P-256, HKDF-SHA256 RFC 5869, HMAC-SHA256, AES-256-GCM).
 * No custom cryptographic primitives are invented.
 */
object ProtocolCrypto {
    private const val EC_CURVE = "secp256r1"
    private const val AES_GCM_ALGO = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128
    const val KEY_BYTES = 32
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
     * Privacy-safe 6-byte hint advertised in BLE Scan Response manufacturer data.
     * Lets trusted phones identify their paired headunit across BLE RPA MAC rotations without
     * leaking device name or raw UUID in broadcast packets.
     */
    fun computeIdentityHint6(identityId: String): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("YuaNav-hint-v2:$identityId".toByteArray(StandardCharsets.UTF_8))
        return digest.copyOfRange(0, 6)
    }

    fun bytesToHex(bytes: ByteArray): String =
        bytes.joinToString("") { "%02x".format(it) }

    fun constantTimeEquals(a: ByteArray, b: ByteArray): Boolean =
        MessageDigest.isEqual(a, b)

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

    /**
     * Wire Protocol v1 session derivation (kept intact for v1 compatibility & regression tests).
     */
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
        return deriveDirectionalSessionKeysFromHash(sharedSecret, transcriptHash, "v1")
    }

    /**
     * Wire Protocol v2 first-time pairing derivation:
     * Binds both stable application-layer identities, both ephemeral ECDH keys, and both nonces.
     */
    fun derivePairingMaterial(
        sharedSecret: ByteArray,
        mobileIdentityId: String,
        headunitIdentityId: String,
        mobilePubDer: ByteArray,
        headunitPubDer: ByteArray,
        mobileNonce: ByteArray,
        headunitNonce: ByteArray
    ): PairingMaterial {
        val transcriptHash = hashTranscript(
            "YuaNav-v2-pair",
            mobileIdentityId,
            headunitIdentityId,
            mobilePubDer,
            headunitPubDer,
            mobileNonce,
            headunitNonce
        )
        val masterPairKey = hkdfSha256(
            sharedSecret,
            transcriptHash,
            "YuaNav-v2-master-pair-key".toByteArray(StandardCharsets.UTF_8),
            KEY_BYTES
        )
        val sessionKeys = deriveDirectionalSessionKeysFromHash(
            sharedSecret + masterPairKey,
            transcriptHash,
            "v2-pair"
        )
        val mobileCommitMac = hmacSha256(
            masterPairKey,
            "YuaNav-v2-pair-commit-m2h".toByteArray(StandardCharsets.UTF_8) + transcriptHash
        )
        val headunitCommitMac = hmacSha256(
            masterPairKey,
            "YuaNav-v2-pair-commit-h2m".toByteArray(StandardCharsets.UTF_8) + transcriptHash
        )
        return PairingMaterial(
            masterPairKey = masterPairKey,
            initialSessionKeys = sessionKeys,
            mobileCommitMac = mobileCommitMac,
            headunitCommitMac = headunitCommitMac
        )
    }

    /**
     * Wire Protocol v2 silent reconnection mutual-authentication MACs & fresh forward-secret session keys.
     */
    fun computeMobileAuthInitMac(
        masterPairKey: ByteArray,
        mobileIdentityId: String,
        headunitIdentityId: String,
        mobileEphPubDer: ByteArray,
        mobileNonce: ByteArray
    ): ByteArray {
        val data = hashParts(
            "YuaNav-v2-auth-init".toByteArray(StandardCharsets.UTF_8),
            mobileIdentityId.toByteArray(StandardCharsets.UTF_8),
            headunitIdentityId.toByteArray(StandardCharsets.UTF_8),
            mobileEphPubDer,
            mobileNonce
        )
        return hmacSha256(masterPairKey, data)
    }

    fun computeHeadunitAuthRespMac(
        masterPairKey: ByteArray,
        mobileIdentityId: String,
        headunitIdentityId: String,
        mobileEphPubDer: ByteArray,
        headunitEphPubDer: ByteArray,
        mobileNonce: ByteArray,
        headunitNonce: ByteArray
    ): ByteArray {
        val th = hashTranscript(
            "YuaNav-v2-auth-resp",
            mobileIdentityId,
            headunitIdentityId,
            mobileEphPubDer,
            headunitEphPubDer,
            mobileNonce,
            headunitNonce
        )
        return hmacSha256(masterPairKey, th)
    }

    fun computeMobileAuthConfirmMac(
        masterPairKey: ByteArray,
        mobileIdentityId: String,
        headunitIdentityId: String,
        mobileEphPubDer: ByteArray,
        headunitEphPubDer: ByteArray,
        mobileNonce: ByteArray,
        headunitNonce: ByteArray
    ): ByteArray {
        val th = hashTranscript(
            "YuaNav-v2-auth-confirm",
            mobileIdentityId,
            headunitIdentityId,
            mobileEphPubDer,
            headunitEphPubDer,
            mobileNonce,
            headunitNonce
        )
        return hmacSha256(masterPairKey, th)
    }

    fun deriveReconnectedSessionKeys(
        masterPairKey: ByteArray,
        ephemeralEcdhSecret: ByteArray,
        mobileIdentityId: String,
        headunitIdentityId: String,
        mobileEphPubDer: ByteArray,
        headunitEphPubDer: ByteArray,
        mobileNonce: ByteArray,
        headunitNonce: ByteArray
    ): SessionKeys {
        require(masterPairKey.size == KEY_BYTES) { "masterPairKey must be 32 bytes" }
        val th = hashTranscript(
            "YuaNav-v2-session",
            mobileIdentityId,
            headunitIdentityId,
            mobileEphPubDer,
            headunitEphPubDer,
            mobileNonce,
            headunitNonce
        )
        return deriveDirectionalSessionKeysFromHash(
            ephemeralEcdhSecret + masterPairKey,
            th,
            "v2-session"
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

    private fun deriveDirectionalSessionKeysFromHash(
        ikm: ByteArray,
        transcriptHash: ByteArray,
        labelPrefix: String
    ): SessionKeys {
        val m2hKey = hkdfSha256(
            ikm,
            transcriptHash,
            "YuaNav-$labelPrefix-m2h-key".toByteArray(StandardCharsets.UTF_8),
            KEY_BYTES
        )
        val h2mKey = hkdfSha256(
            ikm,
            transcriptHash,
            "YuaNav-$labelPrefix-h2m-key".toByteArray(StandardCharsets.UTF_8),
            KEY_BYTES
        )
        val ivSalts = hkdfSha256(
            ikm,
            transcriptHash,
            "YuaNav-$labelPrefix-iv-salts".toByteArray(StandardCharsets.UTF_8),
            IV_SALT_BYTES * 2
        )
        val sasBytes = hkdfSha256(
            ikm,
            transcriptHash,
            "YuaNav-$labelPrefix-sas".toByteArray(StandardCharsets.UTF_8),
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

    private fun hashTranscript(
        domain: String,
        mobileId: String,
        headunitId: String,
        mobilePub: ByteArray,
        headunitPub: ByteArray,
        mobileNonce: ByteArray,
        headunitNonce: ByteArray
    ): ByteArray = hashParts(
        domain.toByteArray(StandardCharsets.UTF_8),
        mobileId.toByteArray(StandardCharsets.UTF_8),
        headunitId.toByteArray(StandardCharsets.UTF_8),
        mobilePub,
        headunitPub,
        mobileNonce,
        headunitNonce
    )

    private fun hashParts(vararg parts: ByteArray): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        val lenBuf = ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN)
        for (p in parts) {
            lenBuf.clear()
            lenBuf.putInt(p.size)
            md.update(lenBuf.array())
            md.update(p)
        }
        return md.digest()
    }

    private fun buildIv(salt4: ByteArray, counter: Long): ByteArray =
        ByteBuffer.allocate(IV_TOTAL_BYTES)
            .order(ByteOrder.BIG_ENDIAN)
            .put(salt4)
            .putLong(counter)
            .array()

    fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }
}
