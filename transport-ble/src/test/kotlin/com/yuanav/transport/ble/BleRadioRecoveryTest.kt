/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.transport.ble

import com.yuanav.protocol.HeadunitPairingAndAuthServer
import com.yuanav.protocol.MobilePairingAndAuthClient
import com.yuanav.protocol.SessionAuthOutcome
import com.yuanav.protocol.TrustedPeerCredential
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

/**
 * Fault-injection & radio-lifecycle test suite verifying P0-D:
 * Bluetooth OFF -> ON across single/dual-side rapid cycles, stale callback isolation,
 * transient HAL warm-up retries, missing permissions, and zero-SAS silent auth persistence.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BleRadioRecoveryTest {

    @Test
    fun radioOffOnFiveCyclesRestartsStackWithIncrementingGenerationsAndPreservesTrust() = runTest {
        val states = mutableListOf<BleLinkUiState>()
        val teardownGens = mutableListOf<Long>()
        val startedGens = mutableListOf<Long>()
        val persistedTrust = mutableMapOf<String, TrustedPeerCredential>()

        // Establish initial permanent trust once (simulating alpha.2/alpha.3 first-time SAS)
        val mobileAuth = MobilePairingAndAuthClient("YN-MOB-S25U", "Galaxy S25 Ultra")
        val huAuth = HeadunitPairingAndAuthServer("YN-HU-TABS9", "Galaxy Tab S9") { id -> persistedTrust[id] }

        val pInit = mobileAuth.startFirstTimePairing(1L)
        val hPending = huAuth.handleFirstPairInit(pInit.initEnvelope)
        val pComp = mobileAuth.processFirstPairResponse(pInit, hPending.respEnvelope)
        val (ok, ack) = huAuth.verifyAndAckPairCommit(hPending, pComp.commitEnvelope, userApprovedSas = true)
        assertTrue(ok)
        assertTrue(mobileAuth.verifyPairCommitAck(pComp, ack))
        persistedTrust["YN-MOB-S25U"] = TrustedPeerCredential("YN-MOB-S25U", "Galaxy S25 Ultra", pComp.material.masterPairKey)
        val mobileCred = TrustedPeerCredential("YN-HU-TABS9", "Galaxy Tab S9", pComp.material.masterPairKey)

        val controller = BleRadioRecoveryController(
            scope = this,
            backoffScheduleMs = listOf(10L, 20L, 40L),
            hasRequiredPermissions = { true },
            teardownRuntimeSession = { gen -> teardownGens.add(gen) },
            startRuntimeStack = { gen ->
                startedGens.add(gen)
                true
            },
            onStateTransition = { st, _ -> states.add(st) }
        )

        val seenSessionKeys = mutableSetOf<String>()
        // Simulate 5 complete Bluetooth OFF -> ON cycles (plus silent auth after each recovery!)
        for (cycle in 1..5) {
            controller.onRadioStateChanged(BleRadioState.TURNING_OFF)
            controller.onRadioStateChanged(BleRadioState.OFF)
            assertEquals(BleLinkUiState.RADIO_OFF, states.last())

            controller.onRadioStateChanged(BleRadioState.TURNING_ON)
            assertEquals(BleLinkUiState.RECOVERING, states.last())

            controller.onRadioStateChanged(BleRadioState.ON)
            advanceUntilIdle()
            assertEquals(BleLinkUiState.READY_STANDBY, states.last())

            // Verify persisted trust is untouched and silent mutual auth succeeds with ZERO SAS & fresh keys
            assertEquals(1, persistedTrust.size)
            val authInit = mobileAuth.startSilentReconnectAuth(mobileCred, 100L + cycle)
            val (hAuth, resp) = huAuth.handleSilentAuthInit(authInit.initEnvelope)
            assertTrue(hAuth != null)
            val (mOutcome, confirm) = mobileAuth.finishSilentReconnectAuth(authInit, resp)
            assertTrue(mOutcome is SessionAuthOutcome.Authenticated)
            val hOutcome = huAuth.verifySilentAuthConfirm(hAuth!!, confirm!!)
            assertTrue(hOutcome is SessionAuthOutcome.Authenticated)
            val keyFingerprint = (mOutcome as SessionAuthOutcome.Authenticated).freshSessionKeys.mobileToHeadunitKey.joinToString(",")
            assertTrue("Each post-radio-toggle session must derive brand-new forward-secret keys", seenSessionKeys.add(keyFingerprint))
        }

        assertEquals(5, startedGens.size)
        assertTrue(teardownGens.size >= 10)
        assertEquals(5, seenSessionKeys.size)
        controller.shutdown()
    }

    @Test
    fun staleCallbackFromOldGenerationCannotTriggerRecoveryOrCorruptNewGeneration() = runTest {
        val starts = AtomicInteger(0)
        val states = mutableListOf<BleLinkUiState>()

        val controller = BleRadioRecoveryController(
            scope = this,
            backoffScheduleMs = listOf(10L, 20L),
            hasRequiredPermissions = { true },
            teardownRuntimeSession = {},
            startRuntimeStack = {
                starts.incrementAndGet()
                true
            },
            onStateTransition = { st, _ -> states.add(st) }
        )

        controller.onRadioStateChanged(BleRadioState.ON)
        advanceUntilIdle()
        val gen1 = controller.currentGeneration()
        assertEquals(1, starts.get())

        // Radio toggles OFF then ON -> new generation gen2
        controller.onRadioStateChanged(BleRadioState.OFF)
        controller.onRadioStateChanged(BleRadioState.ON)
        advanceUntilIdle()
        val gen2 = controller.currentGeneration()
        assertNotEquals(gen1, gen2)
        assertEquals(2, starts.get())

        // Stale ADVERTISE_FAILED / GATT disconnect arrives late from gen1 -> MUST BE IGNORED
        assertFalse(controller.isCurrentGeneration(gen1))
        controller.onTransientStackFailure(gen1, "stale_adv_err_4")
        advanceUntilIdle()
        assertEquals("Stale generation callback must not restart healthy gen2", 2, starts.get())
        assertEquals(BleLinkUiState.READY_STANDBY, states.last())
        controller.shutdown()
    }

    @Test
    fun transientHalWarmupFailureRecoversViaBoundedExponentialBackoff() = runTest {
        val attempts = AtomicInteger(0)
        val states = mutableListOf<BleLinkUiState>()

        val controller = BleRadioRecoveryController(
            scope = this,
            backoffScheduleMs = listOf(10L, 20L, 40L, 80L),
            hasRequiredPermissions = { true },
            teardownRuntimeSession = {},
            startRuntimeStack = {
                // First 2 attempts fail (simulating Samsung/Android 10 BT HAL null advertiser on STATE_ON)
                attempts.incrementAndGet() >= 3
            },
            onStateTransition = { st, _ -> states.add(st) }
        )

        controller.onRadioStateChanged(BleRadioState.ON)
        advanceUntilIdle()

        assertEquals(3, attempts.get())
        assertEquals(BleLinkUiState.READY_STANDBY, states.last())
        controller.shutdown()
    }

    @Test
    fun missingPermissionOnRadioOnStopsCleanlyWithoutInfiniteRetry() = runTest {
        val starts = AtomicInteger(0)
        val states = mutableListOf<BleLinkUiState>()

        val controller = BleRadioRecoveryController(
            scope = this,
            backoffScheduleMs = listOf(10L, 20L),
            hasRequiredPermissions = { false },
            teardownRuntimeSession = {},
            startRuntimeStack = {
                starts.incrementAndGet()
                true
            },
            onStateTransition = { st, _ -> states.add(st) }
        )

        controller.onRadioStateChanged(BleRadioState.ON)
        advanceUntilIdle()

        assertEquals(0, starts.get())
        assertEquals(BleLinkUiState.PERMISSION_REQUIRED, states.last())
        controller.shutdown()
    }
}
