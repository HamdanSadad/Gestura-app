package com.airscroll.app.engine

import android.os.PowerManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class TrackingPowerState {
    ACTIVE,
    IDLE,
    THERMAL_LOW,
    PAUSED
}

/**
 * Adaptive FPS & thermal throttling controller to keep CPU/GPU heat and battery usage low.
 *
 * Target cadence (from technical design):
 * - ACTIVE (hand seen within 3s): ~12-15 FPS (70 ms interval)
 * - IDLE (no hand for > 3s): ~3-4 FPS (300 ms interval)
 * - THERMAL_LOW (thermal >= MODERATE while active): ~6 FPS (160 ms interval)
 * - PAUSED: 0 FPS
 */
class FrameThrottler(
    private val activeIntervalMs: Long = ACTIVE_INTERVAL_MS,
    private val idleIntervalMs: Long = IDLE_INTERVAL_MS,
    private val thermalLowIntervalMs: Long = THERMAL_LOW_INTERVAL_MS,
    private val idleTimeoutMs: Long = IDLE_TIMEOUT_MS
) {
    private val lock = Any()

    private var lastProcessedMs: Long = UNSET_TIME
    private var lastHandDetectedMs: Long = UNSET_TIME
    private var isThermalThrottled: Boolean = false
    private var isPaused: Boolean = false

    private val _powerState = MutableStateFlow(TrackingPowerState.IDLE)
    val powerState: StateFlow<TrackingPowerState> = _powerState.asStateFlow()

    fun shouldProcessFrame(nowMs: Long): Boolean = synchronized(lock) {
        if (isPaused) {
            updateStateLocked(TrackingPowerState.PAUSED)
            return false
        }

        val state = computePowerStateLocked(nowMs)
        updateStateLocked(state)

        val intervalMs = when (state) {
            TrackingPowerState.ACTIVE -> activeIntervalMs
            TrackingPowerState.IDLE -> idleIntervalMs
            TrackingPowerState.THERMAL_LOW -> thermalLowIntervalMs
            TrackingPowerState.PAUSED -> return false
        }

        if (lastProcessedMs == UNSET_TIME || nowMs - lastProcessedMs >= intervalMs) {
            lastProcessedMs = nowMs
            true
        } else {
            false
        }
    }

    fun onHandDetected(nowMs: Long) = synchronized(lock) {
        lastHandDetectedMs = nowMs
        if (!isPaused) {
            val next = if (isThermalThrottled) {
                TrackingPowerState.THERMAL_LOW
            } else {
                TrackingPowerState.ACTIVE
            }
            updateStateLocked(next)
        }
    }

    fun onNoHandDetected(nowMs: Long) = synchronized(lock) {
        if (!isPaused) {
            updateStateLocked(computePowerStateLocked(nowMs))
        }
    }

    fun updateThermalStatus(thermalStatus: Int) = synchronized(lock) {
        isThermalThrottled = thermalStatus >= PowerManager.THERMAL_STATUS_MODERATE
        if (!isPaused && _powerState.value != TrackingPowerState.IDLE) {
            val next = if (isThermalThrottled) {
                TrackingPowerState.THERMAL_LOW
            } else {
                TrackingPowerState.ACTIVE
            }
            updateStateLocked(next)
        }
    }

    fun setPaused(paused: Boolean) = synchronized(lock) {
        isPaused = paused
        if (paused) {
            updateStateLocked(TrackingPowerState.PAUSED)
        } else {
            // Force immediate frame processing on resume
            lastProcessedMs = UNSET_TIME
            updateStateLocked(TrackingPowerState.IDLE)
        }
    }

    fun reset() = synchronized(lock) {
        lastProcessedMs = UNSET_TIME
        lastHandDetectedMs = UNSET_TIME
        isPaused = false
        updateStateLocked(TrackingPowerState.IDLE)
    }

    private fun computePowerStateLocked(nowMs: Long): TrackingPowerState {
        if (isPaused) return TrackingPowerState.PAUSED
        val isIdle = lastHandDetectedMs == UNSET_TIME || (nowMs - lastHandDetectedMs) > idleTimeoutMs
        return when {
            isIdle -> TrackingPowerState.IDLE
            isThermalThrottled -> TrackingPowerState.THERMAL_LOW
            else -> TrackingPowerState.ACTIVE
        }
    }

    private fun updateStateLocked(next: TrackingPowerState) {
        if (_powerState.value != next) {
            _powerState.value = next
        }
    }

    companion object {
        const val ACTIVE_INTERVAL_MS = 50L       // ~20 FPS for low-latency hand tracking
        const val IDLE_INTERVAL_MS = 180L        // ~5.5 FPS for fast wake-up while staying cool
        const val THERMAL_LOW_INTERVAL_MS = 120L // ~8.3 FPS under thermal load
        const val IDLE_TIMEOUT_MS = 5_000L
        private const val UNSET_TIME = -1L
    }
}
