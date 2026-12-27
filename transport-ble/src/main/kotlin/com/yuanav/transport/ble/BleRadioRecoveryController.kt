/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.transport.ble

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong

/**
 * Deterministic, testable BLE radio off/on lifecycle & generation-token recovery controller.
 *
 * Root-cause fix for alpha.2 real-device failure ("Bluetooth OFF -> ON failed to auto-reconnect"):
 * 1. Assigns a strictly increasing [generation] token to every radio/session lifecycle so delayed
 *    callbacks from dead BluetoothGatt / BluetoothGattServer / Advertise handles are ignored.
 * 2. Immediately tears down ephemeral runtime sessions/sockets on TURNING_OFF/OFF WITHOUT ever
 *    modifying or clearing persisted long-term pairing credentials in AndroidKeystorePeerStore.
 * 3. Runs bounded exponential backoff restarts on STATE_ON so Android 10-17 / Samsung Bluetooth
 *    HAL warm-up delays (null advertiser or transient ADVERTISE_FAILED_INTERNAL_ERROR) recover
 *    automatically without prompting for SAS re-pairing.
 */
class BleRadioRecoveryController(
    private val scope: CoroutineScope,
    private val backoffScheduleMs: List<Long> = listOf(300L, 650L, 1_300L, 2_500L, 4_000L),
    private val hasRequiredPermissions: () -> Boolean,
    private val teardownRuntimeSession: (staleGeneration: Long) -> Unit,
    private val startRuntimeStack: suspend (generation: Long) -> Boolean,
    private val onStateTransition: (BleLinkUiState, String) -> Unit
) {
    private val generationCounter = AtomicLong(0L)
    @Volatile
    private var recoveryJob: Job? = null
    @Volatile
    var lastRadioState: BleRadioState = BleRadioState.OFF
        private set

    fun currentGeneration(): Long = generationCounter.get()

    fun isCurrentGeneration(gen: Long): Boolean = generationCounter.get() == gen

    fun onRadioStateChanged(newState: BleRadioState) {
        val prev = lastRadioState
        lastRadioState = newState
        when (newState) {
            BleRadioState.TURNING_OFF, BleRadioState.OFF -> {
                recoveryJob?.cancel()
                recoveryJob = null
                val nextGen = generationCounter.incrementAndGet()
                teardownRuntimeSession(nextGen - 1)
                onStateTransition(BleLinkUiState.RADIO_OFF, "radio_off")
            }
            BleRadioState.UNAVAILABLE -> {
                recoveryJob?.cancel()
                recoveryJob = null
                val nextGen = generationCounter.incrementAndGet()
                teardownRuntimeSession(nextGen - 1)
                onStateTransition(BleLinkUiState.ERROR, "radio_unavailable")
            }
            BleRadioState.TURNING_ON -> {
                recoveryJob?.cancel()
                recoveryJob = null
                onStateTransition(BleLinkUiState.RECOVERING, "radio_turning_on")
            }
            BleRadioState.ON -> {
                if (prev == BleRadioState.ON && recoveryJob?.isActive == true) return
                scheduleBoundedRestart("radio_on")
            }
        }
    }

    /**
     * Called when BLE advertiser/GATT start fails transiently (e.g., ADVERTISE_FAILED_INTERNAL_ERROR
     * right after STATE_ON) for the active generation. Triggers bounded recovery if radio is still ON.
     */
    fun onTransientStackFailure(failedGeneration: Long, reasonCode: String) {
        if (!isCurrentGeneration(failedGeneration)) return
        if (lastRadioState != BleRadioState.ON) return
        scheduleBoundedRestart("transient_failure_$reasonCode")
    }

    fun requestStartOrRecover(reason: String = "manual_start") {
        if (lastRadioState == BleRadioState.OFF || lastRadioState == BleRadioState.TURNING_OFF) {
            onStateTransition(BleLinkUiState.RADIO_OFF, "radio_off")
            return
        }
        scheduleBoundedRestart(reason)
    }

    private fun scheduleBoundedRestart(reason: String) {
        recoveryJob?.cancel()
        val targetGen = generationCounter.incrementAndGet()
        teardownRuntimeSession(targetGen - 1)

        if (!hasRequiredPermissions()) {
            onStateTransition(BleLinkUiState.PERMISSION_REQUIRED, "missing_ble_permission")
            return
        }

        onStateTransition(BleLinkUiState.RECOVERING, "recovering_$reason")
        recoveryJob = scope.launch {
            for ((idx, delayMs) in backoffScheduleMs.withIndex()) {
                if (!isCurrentGeneration(targetGen) || lastRadioState != BleRadioState.ON) return@launch
                if (idx > 0 || reason == "radio_on" || reason.startsWith("transient_failure")) {
                    delay(delayMs)
                }
                if (!isCurrentGeneration(targetGen) || lastRadioState != BleRadioState.ON) return@launch
                if (!hasRequiredPermissions()) {
                    onStateTransition(BleLinkUiState.PERMISSION_REQUIRED, "missing_ble_permission")
                    return@launch
                }
                val started = try {
                    startRuntimeStack(targetGen)
                } catch (_: Exception) {
                    false
                }
                if (started && isCurrentGeneration(targetGen)) {
                    onStateTransition(BleLinkUiState.READY_STANDBY, "ready_gen_$targetGen")
                    return@launch
                }
                // Teardown partial handle before next bounded backoff attempt
                if (isCurrentGeneration(targetGen)) {
                    teardownRuntimeSession(targetGen)
                }
            }
            if (isCurrentGeneration(targetGen) && lastRadioState == BleRadioState.ON) {
                onStateTransition(BleLinkUiState.ERROR, "recovery_exhausted")
            }
        }
    }

    fun shutdown() {
        recoveryJob?.cancel()
        recoveryJob = null
        val old = generationCounter.getAndIncrement()
        teardownRuntimeSession(old)
    }
}
