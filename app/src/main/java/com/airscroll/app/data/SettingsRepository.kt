package com.airscroll.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.airScrollDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "airscroll_settings"
)

enum class SwipeSpeed(
    val label: String,
    val durationMs: Long
) {
    SOFT("Lembut", 300L),
    NORMAL("Normal", 220L),
    FAST("Cepat", 160L);

    companion object {
        fun fromName(name: String?): SwipeSpeed =
            entries.firstOrNull { it.name == name } ?: NORMAL
    }
}

/**
 * Actions assignable to any camera hand gesture, allowing full user customization.
 */
enum class GestureAction(
    val label: String,
    val shortLabel: String
) {
    SWIPE_UP("Swipe Up (Berikutnya)", "Swipe Up"),
    SWIPE_DOWN("Swipe Down (Sebelumnya)", "Swipe Down"),
    SWIPE_RIGHT("Swipe Kanan", "Swipe Kanan"),
    SWIPE_LEFT("Swipe Kiri", "Swipe Kiri"),
    PAUSE_PLAY("Jeda / Putar Video", "Jeda / Putar"),
    NONE("Nonaktif", "Nonaktif");

    companion object {
        fun fromName(name: String?, fallback: GestureAction): GestureAction =
            entries.firstOrNull { it.name == name } ?: fallback
    }
}

data class GestureMappings(
    val onMoveUp: GestureAction = GestureAction.SWIPE_UP,
    val onMoveDown: GestureAction = GestureAction.SWIPE_DOWN,
    val onMoveRight: GestureAction = GestureAction.NONE,
    val onMoveLeft: GestureAction = GestureAction.NONE,
    val onIndexOne: GestureAction = GestureAction.NONE
) {
    val activeCount: Int
        get() = listOf(onMoveUp, onMoveDown, onMoveRight, onMoveLeft, onIndexOne)
            .count { it != GestureAction.NONE }
}

data class VoiceCommandPreferences(
    val customNextPhrase: String = "",
    val customBackPhrase: String = "",
    val customPausePhrase: String = "",
    val customRightPhrase: String = "",
    val customLeftPhrase: String = ""
)

data class AirScrollSettings(
    val sensitivity: Float = DEFAULT_SENSITIVITY,
    val cooldownMs: Long = DEFAULT_COOLDOWN_MS,
    val swipeSpeed: SwipeSpeed = SwipeSpeed.NORMAL,
    val showFloatingDot: Boolean = DEFAULT_SHOW_FLOATING_DOT,
    val gestureMappings: GestureMappings = GestureMappings(),
    val voiceCommands: VoiceCommandPreferences = VoiceCommandPreferences()
) {
    /**
     * Normalized fingertip displacement threshold for 1-finger gestures.
     * Sensitivity 0.0 (Rendah) -> 0.165f, 0.5 (Sedang) -> 0.115f, 1.0 (Tinggi) -> 0.065f.
     */
    val movementThreshold: Float
        get() = 0.165f - (sensitivity.coerceIn(0f, 1f) * 0.10f)

    val sensitivityLabel: String
        get() = when {
            sensitivity < 0.34f -> "Rendah"
            sensitivity < 0.67f -> "Sedang"
            else -> "Tinggi"
        }

    companion object {
        const val DEFAULT_SENSITIVITY = 0.5f
        const val DEFAULT_COOLDOWN_MS = 600L
        const val MIN_COOLDOWN_MS = 200L
        const val DEFAULT_SHOW_FLOATING_DOT = true
        val COOLDOWN_OPTIONS_MS = listOf(200L, 400L, 600L, 1000L)
    }
}

class SettingsRepository(
    private val context: Context
) {
    private object Keys {
        val SENSITIVITY = floatPreferencesKey("sensitivity")
        val COOLDOWN_MS = longPreferencesKey("cooldown_ms")
        val SWIPE_SPEED = stringPreferencesKey("swipe_speed")
        val SHOW_FLOATING_DOT = booleanPreferencesKey("show_floating_dot")

        // Customizable Camera Gesture -> Action mappings
        val MAP_MOVE_UP = stringPreferencesKey("map_gesture_move_up")
        val MAP_MOVE_DOWN = stringPreferencesKey("map_gesture_move_down")
        val MAP_MOVE_RIGHT = stringPreferencesKey("map_gesture_move_right")
        val MAP_MOVE_LEFT = stringPreferencesKey("map_gesture_move_left")
        val MAP_INDEX_ONE = stringPreferencesKey("map_gesture_index_one")

        // Custom Voice Command phrases ("suara tambahan")
        val VOICE_CUSTOM_NEXT = stringPreferencesKey("voice_custom_next")
        val VOICE_CUSTOM_BACK = stringPreferencesKey("voice_custom_back")
        val VOICE_CUSTOM_PAUSE = stringPreferencesKey("voice_custom_pause")
        val VOICE_CUSTOM_RIGHT = stringPreferencesKey("voice_custom_right")
        val VOICE_CUSTOM_LEFT = stringPreferencesKey("voice_custom_left")
    }

    val settingsFlow: Flow<AirScrollSettings> = context.airScrollDataStore.data
        .catch { exception ->
            if (exception is IOException) {
                emit(emptyPreferences())
            } else {
                throw exception
            }
        }
        .map { prefs ->
            AirScrollSettings(
                sensitivity = (prefs[Keys.SENSITIVITY] ?: AirScrollSettings.DEFAULT_SENSITIVITY)
                    .coerceIn(0f, 1f),
                cooldownMs = (prefs[Keys.COOLDOWN_MS] ?: AirScrollSettings.DEFAULT_COOLDOWN_MS)
                    .coerceAtLeast(AirScrollSettings.MIN_COOLDOWN_MS),
                swipeSpeed = SwipeSpeed.fromName(prefs[Keys.SWIPE_SPEED]),
                showFloatingDot = prefs[Keys.SHOW_FLOATING_DOT]
                    ?: AirScrollSettings.DEFAULT_SHOW_FLOATING_DOT,
                gestureMappings = GestureMappings(
                    onMoveUp = GestureAction.fromName(prefs[Keys.MAP_MOVE_UP], GestureAction.SWIPE_UP),
                    onMoveDown = GestureAction.fromName(prefs[Keys.MAP_MOVE_DOWN], GestureAction.SWIPE_DOWN),
                    onMoveRight = GestureAction.fromName(prefs[Keys.MAP_MOVE_RIGHT], GestureAction.NONE),
                    onMoveLeft = GestureAction.fromName(prefs[Keys.MAP_MOVE_LEFT], GestureAction.NONE),
                    onIndexOne = GestureAction.fromName(prefs[Keys.MAP_INDEX_ONE], GestureAction.NONE)
                ),
                voiceCommands = VoiceCommandPreferences(
                    customNextPhrase = prefs[Keys.VOICE_CUSTOM_NEXT].orEmpty(),
                    customBackPhrase = prefs[Keys.VOICE_CUSTOM_BACK].orEmpty(),
                    customPausePhrase = prefs[Keys.VOICE_CUSTOM_PAUSE].orEmpty(),
                    customRightPhrase = prefs[Keys.VOICE_CUSTOM_RIGHT].orEmpty(),
                    customLeftPhrase = prefs[Keys.VOICE_CUSTOM_LEFT].orEmpty()
                )
            )
        }

    suspend fun updateSensitivity(value: Float) {
        context.airScrollDataStore.edit { prefs ->
            prefs[Keys.SENSITIVITY] = value.coerceIn(0f, 1f)
        }
    }

    suspend fun updateCooldownMs(cooldownMs: Long) {
        context.airScrollDataStore.edit { prefs ->
            prefs[Keys.COOLDOWN_MS] = cooldownMs.coerceAtLeast(AirScrollSettings.MIN_COOLDOWN_MS)
        }
    }

    suspend fun updateSwipeSpeed(speed: SwipeSpeed) {
        context.airScrollDataStore.edit { prefs ->
            prefs[Keys.SWIPE_SPEED] = speed.name
        }
    }

    suspend fun updateShowFloatingDot(enabled: Boolean) {
        context.airScrollDataStore.edit { prefs ->
            prefs[Keys.SHOW_FLOATING_DOT] = enabled
        }
    }

    suspend fun updateGestureMappings(transform: (GestureMappings) -> GestureMappings) {
        context.airScrollDataStore.edit { prefs ->
            val current = GestureMappings(
                onMoveUp = GestureAction.fromName(prefs[Keys.MAP_MOVE_UP], GestureAction.SWIPE_UP),
                onMoveDown = GestureAction.fromName(prefs[Keys.MAP_MOVE_DOWN], GestureAction.SWIPE_DOWN),
                onMoveRight = GestureAction.fromName(prefs[Keys.MAP_MOVE_RIGHT], GestureAction.NONE),
                onMoveLeft = GestureAction.fromName(prefs[Keys.MAP_MOVE_LEFT], GestureAction.NONE),
                onIndexOne = GestureAction.fromName(prefs[Keys.MAP_INDEX_ONE], GestureAction.NONE)
            )
            val updated = transform(current)
            prefs[Keys.MAP_MOVE_UP] = updated.onMoveUp.name
            prefs[Keys.MAP_MOVE_DOWN] = updated.onMoveDown.name
            prefs[Keys.MAP_MOVE_RIGHT] = updated.onMoveRight.name
            prefs[Keys.MAP_MOVE_LEFT] = updated.onMoveLeft.name
            prefs[Keys.MAP_INDEX_ONE] = updated.onIndexOne.name
        }
    }

    suspend fun updateVoiceCommandPreferences(
        transform: (VoiceCommandPreferences) -> VoiceCommandPreferences
    ) {
        context.airScrollDataStore.edit { prefs ->
            val current = VoiceCommandPreferences(
                customNextPhrase = prefs[Keys.VOICE_CUSTOM_NEXT].orEmpty(),
                customBackPhrase = prefs[Keys.VOICE_CUSTOM_BACK].orEmpty(),
                customPausePhrase = prefs[Keys.VOICE_CUSTOM_PAUSE].orEmpty(),
                customRightPhrase = prefs[Keys.VOICE_CUSTOM_RIGHT].orEmpty(),
                customLeftPhrase = prefs[Keys.VOICE_CUSTOM_LEFT].orEmpty()
            )
            val updated = transform(current)
            prefs[Keys.VOICE_CUSTOM_NEXT] = updated.customNextPhrase.trim()
            prefs[Keys.VOICE_CUSTOM_BACK] = updated.customBackPhrase.trim()
            prefs[Keys.VOICE_CUSTOM_PAUSE] = updated.customPausePhrase.trim()
            prefs[Keys.VOICE_CUSTOM_RIGHT] = updated.customRightPhrase.trim()
            prefs[Keys.VOICE_CUSTOM_LEFT] = updated.customLeftPhrase.trim()
        }
    }
}
