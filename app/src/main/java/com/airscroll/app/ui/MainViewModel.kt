package com.airscroll.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.airscroll.app.data.AirScrollSettings
import com.airscroll.app.data.GestureAction
import com.airscroll.app.data.GestureMappings
import com.airscroll.app.data.SettingsRepository
import com.airscroll.app.data.SwipeSpeed
import com.airscroll.app.engine.HandGestureType
import com.airscroll.app.engine.TrackingPowerState
import com.airscroll.app.engine.VoiceCommand
import com.airscroll.app.engine.VoiceListenStatus
import com.airscroll.app.service.AirScrollRuntimeState
import com.airscroll.app.service.ServiceBus
import com.airscroll.app.service.VoiceRuntimeState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class MainUiState(
    val runtimeState: AirScrollRuntimeState = AirScrollRuntimeState.STOPPED,
    val powerState: TrackingPowerState = TrackingPowerState.IDLE,
    val voiceRuntimeState: VoiceRuntimeState = VoiceRuntimeState.STOPPED,
    val voiceListenStatus: VoiceListenStatus = VoiceListenStatus.IDLE,
    val voiceRmsLevel: Float = 0f,
    val lastHeardSpeech: String = "",
    val voiceErrorMessage: String? = null,
    val permissions: PermissionState = PermissionState(),
    val settings: AirScrollSettings = AirScrollSettings(),
    val isSettingsSheetOpen: Boolean = false,
    val errorMessage: String? = null
) {
    val isServiceActive: Boolean
        get() = runtimeState != AirScrollRuntimeState.STOPPED

    val isVoiceActive: Boolean
        get() = voiceRuntimeState != VoiceRuntimeState.STOPPED
}

private data class VoiceBusSnapshot(
    val runtimeState: VoiceRuntimeState,
    val listenStatus: VoiceListenStatus,
    val rmsLevel: Float,
    val lastHeard: String,
    val error: String?
)

class MainViewModel(
    private val settingsRepository: SettingsRepository
) : ViewModel() {

    private val _permissions = MutableStateFlow(PermissionState())
    private val _isSettingsSheetOpen = MutableStateFlow(false)

    private val cameraServiceFlow = combine(
        ServiceBus.runtimeState,
        ServiceBus.powerState,
        ServiceBus.lastError
    ) { runtimeState, powerState, lastError ->
        Triple(runtimeState, powerState, lastError)
    }

    private val voiceServiceFlow = combine(
        ServiceBus.voiceRuntimeState,
        ServiceBus.voiceListenStatus,
        ServiceBus.voiceRmsLevel,
        ServiceBus.lastHeardSpeech,
        ServiceBus.voiceError
    ) { voiceState, listenStatus, rmsLevel, lastHeard, voiceError ->
        VoiceBusSnapshot(
            runtimeState = voiceState,
            listenStatus = listenStatus,
            rmsLevel = rmsLevel,
            lastHeard = lastHeard,
            error = voiceError
        )
    }

    val uiState: StateFlow<MainUiState> = combine(
        cameraServiceFlow,
        voiceServiceFlow,
        _permissions,
        settingsRepository.settingsFlow,
        _isSettingsSheetOpen
    ) { (runtimeState, powerState, lastError),
        voice,
        permissions,
        settings,
        isSheetOpen ->
        MainUiState(
            runtimeState = runtimeState,
            powerState = powerState,
            voiceRuntimeState = voice.runtimeState,
            voiceListenStatus = voice.listenStatus,
            voiceRmsLevel = voice.rmsLevel,
            lastHeardSpeech = voice.lastHeard,
            voiceErrorMessage = voice.error,
            permissions = permissions,
            settings = settings,
            isSettingsSheetOpen = isSheetOpen,
            errorMessage = lastError
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = MainUiState()
    )

    fun refreshPermissions(permissionState: PermissionState) {
        _permissions.value = permissionState
    }

    fun clearError() {
        ServiceBus.updateError(null)
    }

    fun clearVoiceError() {
        ServiceBus.updateVoiceError(null)
    }

    fun setSettingsSheetOpen(open: Boolean) {
        _isSettingsSheetOpen.value = open
    }

    fun onSensitivityChange(value: Float) {
        viewModelScope.launch {
            settingsRepository.updateSensitivity(value)
        }
    }

    fun onCooldownChange(cooldownMs: Long) {
        viewModelScope.launch {
            settingsRepository.updateCooldownMs(cooldownMs)
        }
    }

    fun onSwipeSpeedChange(speed: SwipeSpeed) {
        viewModelScope.launch {
            settingsRepository.updateSwipeSpeed(speed)
        }
    }

    fun onFloatingDotToggle(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.updateShowFloatingDot(enabled)
        }
    }

    fun onUpdateGestureAction(gesture: HandGestureType, action: GestureAction) {
        viewModelScope.launch {
            settingsRepository.updateGestureMappings { current ->
                when (gesture) {
                    HandGestureType.MOVE_UP -> current.copy(onMoveUp = action)
                    HandGestureType.MOVE_DOWN -> current.copy(onMoveDown = action)
                    HandGestureType.MOVE_RIGHT -> current.copy(onMoveRight = action)
                    HandGestureType.MOVE_LEFT -> current.copy(onMoveLeft = action)
                    HandGestureType.INDEX_ONE -> current.copy(onIndexOne = action)
                }
            }
        }
    }

    fun onResetGestureMappings() {
        viewModelScope.launch {
            settingsRepository.updateGestureMappings { GestureMappings() }
        }
    }

    fun onUpdateVoiceCustomPhrase(command: VoiceCommand, phrase: String) {
        viewModelScope.launch {
            settingsRepository.updateVoiceCommandPreferences { current ->
                when (command) {
                    VoiceCommand.NEXT -> current.copy(customNextPhrase = phrase)
                    VoiceCommand.BACK -> current.copy(customBackPhrase = phrase)
                    VoiceCommand.PAUSE_PLAY -> current.copy(customPausePhrase = phrase)
                    VoiceCommand.SWIPE_RIGHT -> current.copy(customRightPhrase = phrase)
                    VoiceCommand.SWIPE_LEFT -> current.copy(customLeftPhrase = phrase)
                }
            }
        }
    }

    class Factory(
        private val settingsRepository: SettingsRepository
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            require(modelClass.isAssignableFrom(MainViewModel::class.java)) {
                "Unknown ViewModel class: ${modelClass.name}"
            }
            return MainViewModel(settingsRepository) as T
        }
    }
}
