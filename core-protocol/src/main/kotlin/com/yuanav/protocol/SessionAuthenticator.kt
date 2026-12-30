/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.protocol

import java.security.KeyPair

private fun safePeerDisplayName(name: String, fallback: String): String =
    runCatching { DisplayNameRules.normalizeAndValidate(name) }.getOrNull()
        ?: runCatching { DisplayNameRules.normalizeAndValidate(fallback) }.getOrDefault("YuaNav Device")

/**
 * Pure Kotlin/JVM trust credential representing a permanently paired peer.
 * Identified strictly by stable application-layer [peerIdentityId] (never BLE MAC or device name).
 */
data class TrustedPeerCredential(
    val peerIdentityId: String,
    val displayName: String,
    val masterPairKey: ByteArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is TrustedPeerCredential) return false
        return peerIdentityId == other.peerIdentityId &&
            displayName == other.displayName &&
            masterPairKey.contentEquals(other.masterPairKey)
    }

    override fun hashCode(): Int {
        var r = peerIdentityId.hashCode()
        r = 31 * r + displayName.hashCode()
        r = 31 * r + masterPairKey.contentHashCode()
        return r
    }
}

sealed class SessionAuthOutcome {
    data class Authenticated(
        val peerIdentityId: String,
        val peerDisplayName: String,
        val freshSessionKeys: SessionKeys
    ) : SessionAuthOutcome()

    data class Rejected(
        val reasonCode: Int,
        val detail: String,
        val requiresRePairing: Boolean
    ) : SessionAuthOutcome()
}

/**
 * Transport-agnostic Wire Protocol v2 handshake & silent mutual authentication engine.
 *
 * Guarantees:
 * - First-time pairing derives a 32-byte persistent [masterPairKey] + 6-digit SAS + atomic commit MACs.
 * - Subsequent reconnections perform fresh ephemeral ECDH P-256 + mutual HMAC-SHA256 proof with fresh nonces,
 *   producing brand-new forward-secret [SessionKeys] with ZERO user SAS prompts.
 * - Fail-closed on unknown peer, tampered MAC, key mismatch, or spoofed name/address.
 */
class MobilePairingAndAuthClient(
    private val localIdentityId: String,
    private val localDisplayName: String,
    private val localDisplayNameProvider: () -> String = { localDisplayName },
    private val localMetadataProvider: (() -> SessionAuthTrailingExtension?)? = null
) {
    data class PendingFirstPair(
        val keyPair: KeyPair,
        val mobileNonce: ByteArray,
        val initEnvelope: WireEnvelope
    )

    data class ComputedFirstPair(
        val headunitIdentityId: String,
        val headunitDisplayName: String,
        val material: PairingMaterial,
        val commitEnvelope: WireEnvelope
    )

    data class PendingSilentAuth(
        val targetPeer: TrustedPeerCredential,
        val keyPair: KeyPair,
        val mobileNonce: ByteArray,
        val initEnvelope: WireEnvelope
    )

    fun startFirstTimePairing(messageId: Long): PendingFirstPair {
        val kp = ProtocolCrypto.generateEcdhKeyPair()
        val nonce = ProtocolCrypto.generateNonce(16)
        val payload = HandshakePayload(localIdentityId, localDisplayNameProvider(), kp.public.encoded, nonce)
        val env = WireEnvelope(
            version = ProtocolConstants.PROTOCOL_VERSION_V2,
            flags = EnvelopeFlags.CONTROL,
            type = MessageType.HANDSHAKE_INIT,
            messageId = messageId,
            counter = 0L,
            payload = payload.encode()
        )
        return PendingFirstPair(kp, nonce, env)
    }

    fun processFirstPairResponse(pending: PendingFirstPair, respEnvelope: WireEnvelope): ComputedFirstPair {
        if (respEnvelope.type != MessageType.HANDSHAKE_RESP) {
            throw SecurityException("Expected HANDSHAKE_RESP, got ${respEnvelope.type}")
        }
        val resp = HandshakePayload.decode(respEnvelope.payload)
        val shared = ProtocolCrypto.computeEcdhSharedSecret(pending.keyPair.private, resp.publicKeyDer)
        val material = ProtocolCrypto.derivePairingMaterial(
            sharedSecret = shared,
            mobileIdentityId = localIdentityId,
            headunitIdentityId = resp.deviceId,
            mobilePubDer = pending.keyPair.public.encoded,
            headunitPubDer = resp.publicKeyDer,
            mobileNonce = pending.mobileNonce,
            headunitNonce = resp.nonce
        )
        val commitEnv = WireEnvelope(
            version = ProtocolConstants.PROTOCOL_VERSION_V2,
            flags = EnvelopeFlags.CONTROL,
            type = MessageType.PAIR_COMMIT,
            messageId = pending.initEnvelope.messageId + 1L,
            counter = 0L,
            payload = PairCommitPayload(localIdentityId, material.mobileCommitMac).encode()
        )
        return ComputedFirstPair(
            headunitIdentityId = resp.deviceId,
            headunitDisplayName = safePeerDisplayName(resp.displayName, "YuaNav Headunit"),
            material = material,
            commitEnvelope = commitEnv
        )
    }

    fun verifyPairCommitAck(computed: ComputedFirstPair, ackEnvelope: WireEnvelope): Boolean {
        if (ackEnvelope.type == MessageType.AUTH_REJECTED) return false
        if (ackEnvelope.type != MessageType.PAIR_COMMIT_ACK) return false
        val ack = PairCommitPayload.decode(ackEnvelope.payload)
        return ack.identityId == computed.headunitIdentityId &&
            ProtocolCrypto.constantTimeEquals(ack.commitMac, computed.material.headunitCommitMac)
    }

    fun startSilentReconnectAuth(target: TrustedPeerCredential, messageId: Long): PendingSilentAuth {
        val kp = ProtocolCrypto.generateEcdhKeyPair()
        val nonce = ProtocolCrypto.generateNonce(16)
        val mac = ProtocolCrypto.computeMobileAuthInitMac(
            masterPairKey = target.masterPairKey,
            mobileIdentityId = localIdentityId,
            headunitIdentityId = target.peerIdentityId,
            mobileEphPubDer = kp.public.encoded,
            mobileNonce = nonce
        )
        val payload = SessionAuthPayload(
            identityId = localIdentityId,
            displayName = localDisplayNameProvider(),
            ephemeralPublicKeyDer = kp.public.encoded,
            nonce = nonce,
            proofMac = mac
        )
        val env = WireEnvelope(
            version = ProtocolConstants.PROTOCOL_VERSION_V2,
            flags = EnvelopeFlags.CONTROL,
            type = MessageType.SESSION_AUTH_INIT,
            messageId = messageId,
            counter = 0L,
            payload = localMetadataProvider?.invoke()?.let(payload::encodeWithExtension) ?: payload.encode()
        )
        return PendingSilentAuth(target, kp, nonce, env)
    }

    /**
     * Verifies headunit's mutual auth proof, derives brand-new forward-secret session keys,
     * and returns the final SESSION_AUTH_CONFIRM envelope. Fail-closed on any mismatch.
     */
    fun finishSilentReconnectAuth(
        pending: PendingSilentAuth,
        respEnvelope: WireEnvelope
    ): Pair<SessionAuthOutcome, WireEnvelope?> {
        if (respEnvelope.type == MessageType.AUTH_REJECTED) {
            val rej = AuthRejectedPayload.decode(respEnvelope.payload)
            return SessionAuthOutcome.Rejected(
                reasonCode = rej.reasonCode,
                detail = rej.message,
                requiresRePairing = rej.reasonCode == AuthRejectedPayload.REASON_UNKNOWN_PEER ||
                    rej.reasonCode == AuthRejectedPayload.REASON_KEY_MISMATCH
            ) to null
        }
        if (respEnvelope.type != MessageType.SESSION_AUTH_RESP) {
            return SessionAuthOutcome.Rejected(
                reasonCode = AuthRejectedPayload.REASON_INVALID_PROOF,
                detail = "Unexpected response type ${respEnvelope.type}",
                requiresRePairing = false
            ) to null
        }

        val resp = SessionAuthPayload.decode(respEnvelope.payload)
        if (resp.identityId != pending.targetPeer.peerIdentityId) {
            return SessionAuthOutcome.Rejected(
                reasonCode = AuthRejectedPayload.REASON_KEY_MISMATCH,
                detail = "Peer identity mismatch (possible spoofed device)",
                requiresRePairing = true
            ) to null
        }

        val expectedRespMac = ProtocolCrypto.computeHeadunitAuthRespMac(
            masterPairKey = pending.targetPeer.masterPairKey,
            mobileIdentityId = localIdentityId,
            headunitIdentityId = pending.targetPeer.peerIdentityId,
            mobileEphPubDer = pending.keyPair.public.encoded,
            headunitEphPubDer = resp.ephemeralPublicKeyDer,
            mobileNonce = pending.mobileNonce,
            headunitNonce = resp.nonce
        )
        if (!ProtocolCrypto.constantTimeEquals(expectedRespMac, resp.proofMac)) {
            return SessionAuthOutcome.Rejected(
                reasonCode = AuthRejectedPayload.REASON_INVALID_PROOF,
                detail = "Headunit mutual auth MAC verification failed",
                requiresRePairing = true
            ) to null
        }

        val ephSecret = ProtocolCrypto.computeEcdhSharedSecret(pending.keyPair.private, resp.ephemeralPublicKeyDer)
        val freshKeys = ProtocolCrypto.deriveReconnectedSessionKeys(
            masterPairKey = pending.targetPeer.masterPairKey,
            ephemeralEcdhSecret = ephSecret,
            mobileIdentityId = localIdentityId,
            headunitIdentityId = pending.targetPeer.peerIdentityId,
            mobileEphPubDer = pending.keyPair.public.encoded,
            headunitEphPubDer = resp.ephemeralPublicKeyDer,
            mobileNonce = pending.mobileNonce,
            headunitNonce = resp.nonce
        )
        val confirmMac = ProtocolCrypto.computeMobileAuthConfirmMac(
            masterPairKey = pending.targetPeer.masterPairKey,
            mobileIdentityId = localIdentityId,
            headunitIdentityId = pending.targetPeer.peerIdentityId,
            mobileEphPubDer = pending.keyPair.public.encoded,
            headunitEphPubDer = resp.ephemeralPublicKeyDer,
            mobileNonce = pending.mobileNonce,
            headunitNonce = resp.nonce
        )
        val confirmEnv = WireEnvelope(
            version = ProtocolConstants.PROTOCOL_VERSION_V2,
            flags = EnvelopeFlags.CONTROL,
            type = MessageType.SESSION_AUTH_CONFIRM,
            messageId = pending.initEnvelope.messageId + 1L,
            counter = 0L,
            payload = PairCommitPayload(localIdentityId, confirmMac).encode()
        )
        return SessionAuthOutcome.Authenticated(
            peerIdentityId = resp.identityId,
            peerDisplayName = safePeerDisplayName(resp.displayName, pending.targetPeer.displayName),
            freshSessionKeys = freshKeys
        ) to confirmEnv
    }
}

class HeadunitPairingAndAuthServer(
    private val localIdentityId: String,
    private val localDisplayName: String,
    private val localDisplayNameProvider: () -> String = { localDisplayName },
    private val localMetadataProvider: (() -> SessionAuthTrailingExtension?)? = null,
    private val lookupTrustedPeer: (mobileIdentityId: String) -> TrustedPeerCredential?
) {
    constructor(
        localIdentityId: String,
        localDisplayName: String,
        lookupTrustedPeer: (mobileIdentityId: String) -> TrustedPeerCredential?
    ) : this(localIdentityId, localDisplayName, { localDisplayName }, null, lookupTrustedPeer)

    data class PendingHeadunitPair(
        val mobileIdentityId: String,
        val mobileDisplayName: String,
        val material: PairingMaterial,
        val respEnvelope: WireEnvelope
    )

    data class PendingHeadunitSilentAuth(
        val mobileIdentityId: String,
        val mobileDisplayName: String,
        val expectedConfirmMac: ByteArray,
        val freshSessionKeys: SessionKeys,
        val respEnvelope: WireEnvelope
    )

    fun handleFirstPairInit(initEnvelope: WireEnvelope): PendingHeadunitPair {
        val init = HandshakePayload.decode(initEnvelope.payload)
        val kp = ProtocolCrypto.generateEcdhKeyPair()
        val nonce = ProtocolCrypto.generateNonce(16)
        val shared = ProtocolCrypto.computeEcdhSharedSecret(kp.private, init.publicKeyDer)
        val material = ProtocolCrypto.derivePairingMaterial(
            sharedSecret = shared,
            mobileIdentityId = init.deviceId,
            headunitIdentityId = localIdentityId,
            mobilePubDer = init.publicKeyDer,
            headunitPubDer = kp.public.encoded,
            mobileNonce = init.nonce,
            headunitNonce = nonce
        )
        val respEnv = WireEnvelope(
            version = initEnvelope.version,
            flags = EnvelopeFlags.CONTROL,
            type = MessageType.HANDSHAKE_RESP,
            messageId = initEnvelope.messageId,
            counter = 0L,
            payload = HandshakePayload(localIdentityId, localDisplayNameProvider(), kp.public.encoded, nonce).encode()
        )
        return PendingHeadunitPair(
            init.deviceId,
            safePeerDisplayName(init.displayName, "YuaNav Phone"),
            material,
            respEnv
        )
    }

    fun verifyAndAckPairCommit(
        pending: PendingHeadunitPair,
        commitEnvelope: WireEnvelope,
        userApprovedSas: Boolean
    ): Pair<Boolean, WireEnvelope> {
        if (!userApprovedSas) {
            return false to buildRejectEnvelope(
                commitEnvelope.messageId,
                AuthRejectedPayload.REASON_PAIRING_CANCELLED,
                "車機端使用者取消配對"
            )
        }
        val commit = PairCommitPayload.decode(commitEnvelope.payload)
        val valid = commit.identityId == pending.mobileIdentityId &&
            ProtocolCrypto.constantTimeEquals(commit.commitMac, pending.material.mobileCommitMac)
        if (!valid) {
            return false to buildRejectEnvelope(
                commitEnvelope.messageId,
                AuthRejectedPayload.REASON_INVALID_PROOF,
                "配對確認驗證碼不符"
            )
        }
        val ackEnv = WireEnvelope(
            version = ProtocolConstants.PROTOCOL_VERSION_V2,
            flags = EnvelopeFlags.CONTROL,
            type = MessageType.PAIR_COMMIT_ACK,
            messageId = commitEnvelope.messageId,
            counter = 0L,
            payload = PairCommitPayload(localIdentityId, pending.material.headunitCommitMac).encode()
        )
        return true to ackEnv
    }

    fun rejectPairCommitForStorageFailure(commitEnvelope: WireEnvelope): WireEnvelope =
        buildRejectEnvelope(
            commitEnvelope.messageId,
            AuthRejectedPayload.REASON_STORAGE_FAILURE,
            "無法保存永久配對信任，請稍後重試"
        )

    /**
     * Validates incoming silent reconnect request against persistent trusted peers.
     * Strictly fail-closed for unknown peers or invalid HMAC proofs.
     */
    fun handleSilentAuthInit(initEnvelope: WireEnvelope): Pair<PendingHeadunitSilentAuth?, WireEnvelope> {
        val init = SessionAuthPayload.decode(initEnvelope.payload)
        val trusted = lookupTrustedPeer(init.identityId)
            ?: return null to buildRejectEnvelope(
                initEnvelope.messageId,
                AuthRejectedPayload.REASON_UNKNOWN_PEER,
                "未授權的手機裝置（可能已解除配對或清除資料），請重新配對"
            )

        val expectedInitMac = ProtocolCrypto.computeMobileAuthInitMac(
            masterPairKey = trusted.masterPairKey,
            mobileIdentityId = init.identityId,
            headunitIdentityId = localIdentityId,
            mobileEphPubDer = init.ephemeralPublicKeyDer,
            mobileNonce = init.nonce
        )
        if (!ProtocolCrypto.constantTimeEquals(expectedInitMac, init.proofMac)) {
            return null to buildRejectEnvelope(
                initEnvelope.messageId,
                AuthRejectedPayload.REASON_KEY_MISMATCH,
                "金鑰驗證失敗（裝置金鑰可能已變更或遭冒充），已拒絕連線"
            )
        }

        val kp = ProtocolCrypto.generateEcdhKeyPair()
        val huNonce = ProtocolCrypto.generateNonce(16)
        val ephSecret = ProtocolCrypto.computeEcdhSharedSecret(kp.private, init.ephemeralPublicKeyDer)
        val respMac = ProtocolCrypto.computeHeadunitAuthRespMac(
            masterPairKey = trusted.masterPairKey,
            mobileIdentityId = init.identityId,
            headunitIdentityId = localIdentityId,
            mobileEphPubDer = init.ephemeralPublicKeyDer,
            headunitEphPubDer = kp.public.encoded,
            mobileNonce = init.nonce,
            headunitNonce = huNonce
        )
        val expectedConfirmMac = ProtocolCrypto.computeMobileAuthConfirmMac(
            masterPairKey = trusted.masterPairKey,
            mobileIdentityId = init.identityId,
            headunitIdentityId = localIdentityId,
            mobileEphPubDer = init.ephemeralPublicKeyDer,
            headunitEphPubDer = kp.public.encoded,
            mobileNonce = init.nonce,
            headunitNonce = huNonce
        )
        val freshKeys = ProtocolCrypto.deriveReconnectedSessionKeys(
            masterPairKey = trusted.masterPairKey,
            ephemeralEcdhSecret = ephSecret,
            mobileIdentityId = init.identityId,
            headunitIdentityId = localIdentityId,
            mobileEphPubDer = init.ephemeralPublicKeyDer,
            headunitEphPubDer = kp.public.encoded,
            mobileNonce = init.nonce,
            headunitNonce = huNonce
        )
        val respEnv = WireEnvelope(
            version = ProtocolConstants.PROTOCOL_VERSION_V2,
            flags = EnvelopeFlags.CONTROL,
            type = MessageType.SESSION_AUTH_RESP,
            messageId = initEnvelope.messageId,
            counter = 0L,
            payload = SessionAuthPayload(
                identityId = localIdentityId,
                displayName = localDisplayNameProvider(),
                ephemeralPublicKeyDer = kp.public.encoded,
                nonce = huNonce,
                proofMac = respMac
            ).let { payload ->
                localMetadataProvider?.invoke()?.let(payload::encodeWithExtension) ?: payload.encode()
            }
        )
        return PendingHeadunitSilentAuth(
            mobileIdentityId = init.identityId,
            mobileDisplayName = safePeerDisplayName(init.displayName, trusted.displayName),
            expectedConfirmMac = expectedConfirmMac,
            freshSessionKeys = freshKeys,
            respEnvelope = respEnv
        ) to respEnv
    }

    fun verifySilentAuthConfirm(
        pending: PendingHeadunitSilentAuth,
        confirmEnvelope: WireEnvelope
    ): SessionAuthOutcome {
        if (confirmEnvelope.type != MessageType.SESSION_AUTH_CONFIRM) {
            return SessionAuthOutcome.Rejected(
                AuthRejectedPayload.REASON_INVALID_PROOF,
                "Expected SESSION_AUTH_CONFIRM",
                false
            )
        }
        val confirm = PairCommitPayload.decode(confirmEnvelope.payload)
        val valid = confirm.identityId == pending.mobileIdentityId &&
            ProtocolCrypto.constantTimeEquals(confirm.commitMac, pending.expectedConfirmMac)
        return if (valid) {
            SessionAuthOutcome.Authenticated(
                peerIdentityId = pending.mobileIdentityId,
                peerDisplayName = pending.mobileDisplayName,
                freshSessionKeys = pending.freshSessionKeys
            )
        } else {
            SessionAuthOutcome.Rejected(
                AuthRejectedPayload.REASON_INVALID_PROOF,
                "Mobile confirmation MAC mismatch",
                true
            )
        }
    }

    private fun buildRejectEnvelope(messageId: Long, code: Int, message: String): WireEnvelope =
        WireEnvelope(
            version = ProtocolConstants.PROTOCOL_VERSION_V2,
            flags = EnvelopeFlags.CONTROL,
            type = MessageType.AUTH_REJECTED,
            messageId = messageId,
            counter = 0L,
            payload = AuthRejectedPayload(code, message).encode()
        )
}
