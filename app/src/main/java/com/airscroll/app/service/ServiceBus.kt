package com.airscroll.app.service

import com.airscroll.app.engine.DetectedGesture
import com.airscroll.app.engine.TrackingPowerState
import com.airscroll.app.engine.VoiceCommand
import com.airscroll.app.engine.VoiceListenStatus
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

enum class SwipeDirection {
    /** Swipe upward on screen (next video). */
    UP,

    /** Swipe downward on screen (previous video). */
    DOWN,

    /** Swipe from left to right on screen (used by Voice Control). */
    RIGHT,

    /** Swipe from right to left on screen (used by Voice Control). */
    LEFT
}

sealed interface AccessibilityAction {
    data class Swipe(
        val direction: SwipeDirection,
        val durationMs: Long = 220L
    ) : AccessibilityAction

    /** Single tap at screen center to pause or resume video playback (used by Voice Control). */
    data object TapCenter : AccessibilityAction
}

enum class AirScrollRuntimeState {
    STOPPED,
    RUNNING,
    PAUSED_USER,
    PAUSED_SCREEN_OFF,
    PAUSED_CAMERA_IN_USE
}

enum class VoiceRuntimeState {
    STOPPED,
    LISTENING,
    PAUSED_USER,
    PAUSED_SCREEN_OFF
}

/**
 * In-memory event & state bus connecting AirScrollForegroundService, VoiceControlService,
 * AirScrollAccessibilityService, and Compose UI within a single Android process.
 */
object ServiceBus {

    private val _actions = MutableSharedFlow<AccessibilityAction>(extraBufferCapacity = 4)
    val actions: SharedFlow<AccessibilityAction> = _actions.asSharedFlow()

    // Camera gesture service state
    private val _runtimeState = MutableStateFlow(AirScrollRuntimeState.STOPPED)
    val runtimeState: StateFlow<AirScrollRuntimeState> = _runtimeState.asStateFlow()

    private val _powerState = MutableStateFlow(TrackingPowerState.IDLE)
    val powerState: StateFlow<TrackingPowerState> = _powerState.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    private val _isAccessibilityConnected = MutableStateFlow(false)
    val isAccessibilityConnected: StateFlow<Boolean> = _isAccessibilityConnected.asStateFlow()

    // In-app gesture test sandbox channel
    private val _isInGestureTestMode = MutableStateFlow(false)
    val isInGestureTestMode: StateFlow<Boolean> = _isInGestureTestMode.asStateFlow()

    private val _testGestureEvents = MutableSharedFlow<DetectedGesture>(extraBufferCapacity = 8)
    val testGestureEvents: SharedFlow<DetectedGesture> = _testGestureEvents.asSharedFlow()

    // Voice control service state & test sandbox channel
    private val _voiceRuntimeState = MutableStateFlow(VoiceRuntimeState.STOPPED)
    val voiceRuntimeState: StateFlow<VoiceRuntimeState> = _voiceRuntimeState.asStateFlow()

    private val _voiceListenStatus = MutableStateFlow(VoiceListenStatus.IDLE)
    val voiceListenStatus: StateFlow<VoiceListenStatus> = _voiceListenStatus.asStateFlow()

    private val _voiceRmsLevel = MutableStateFlow(0f)
    val voiceRmsLevel: StateFlow<Float> = _voiceRmsLevel.asStateFlow()

    private val _lastHeardSpeech = MutableStateFlow("")
    val lastHeardSpeech: StateFlow<String> = _lastHeardSpeech.asStateFlow()

    private val _voiceError = MutableStateFlow<String?>(null)
    val voiceError: StateFlow<String?> = _voiceError.asStateFlow()

    private val _isInVoiceTestMode = MutableStateFlow(false)
    val isInVoiceTestMode: StateFlow<Boolean> = _isInVoiceTestMode.asStateFlow()

    private val _testVoiceCommands = MutableSharedFlow<VoiceCommand>(extraBufferCapacity = 8)
    val testVoiceCommands: SharedFlow<VoiceCommand> = _testVoiceCommands.asSharedFlow()

    fun emitAction(action: AccessibilityAction) {
        _actions.tryEmit(action)
    }

    fun updateRuntimeState(state: AirScrollRuntimeState) {
        _runtimeState.value = state
    }

    fun updatePowerState(state: TrackingPowerState) {
        _powerState.value = state
    }

    fun updateError(message: String?) {
        _lastError.value = message
    }

    fun setAccessibilityConnected(connected: Boolean) {
        _isAccessibilityConnected.value = connected
    }

    fun setGestureTestMode(active: Boolean) {
        _isInGestureTestMode.value = active
    }

    fun emitTestGesture(event: DetectedGesture) {
        _testGestureEvents.tryEmit(event)
    }

    fun updateVoiceRuntimeState(state: VoiceRuntimeState) {
        _voiceRuntimeState.value = state
    }

    fun updateVoiceListenStatus(status: VoiceListenStatus) {
        _voiceListenStatus.value = status
    }

    fun updateVoiceRmsLevel(level: Float) {
        _voiceRmsLevel.value = level.coerceIn(0f, 1f)
    }

    fun updateLastHeardSpeech(text: String) {
        _lastHeardSpeech.value = text
    }

    fun updateVoiceError(message: String?) {
        _voiceError.value = message
    }

    fun setVoiceTestMode(active: Boolean) {
        _isInVoiceTestMode.value = active
    }

    fun emitTestVoiceCommand(command: VoiceCommand) {
        _testVoiceCommands.tryEmit(command)
    }
}
