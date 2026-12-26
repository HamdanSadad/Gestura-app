package com.airscroll.app.engine

import com.airscroll.app.data.VoiceCommandPreferences
import java.util.Locale

enum class VoiceCommand(val label: String) {
    NEXT("Next (Berikutnya)"),
    BACK("Back (Sebelumnya)"),
    PAUSE_PLAY("Pause / Play"),
    SWIPE_RIGHT("Swipe Kanan"),
    SWIPE_LEFT("Swipe Kiri")
}

/**
 * Pure-Kotlin voice transcript parser supporting all 5 voice commands
 * (Next, Back, Pause/Play, Swipe Kanan, Swipe Kiri), Indonesian + English phonetic variants,
 * user-defined custom voice phrases ("suara tambahan"), and anti-duplicate cooldown.
 */
class VoiceCommandParser(
    initialPreferences: VoiceCommandPreferences = VoiceCommandPreferences(),
    private val cooldownMs: Long = DEFAULT_VOICE_COOLDOWN_MS
) {
    private val lock = Any()
    private var preferences: VoiceCommandPreferences = initialPreferences
    private var lastCommandTimestampMs: Long = UNSET_TIME

    fun updatePreferences(preferences: VoiceCommandPreferences) = synchronized(lock) {
        this.preferences = preferences
    }

    fun reset() = synchronized(lock) {
        lastCommandTimestampMs = UNSET_TIME
    }

    /**
     * Parses a spoken transcript (partial or final). Returns the matched [VoiceCommand] if
     * recognized and not within cooldown, or null otherwise.
     */
    fun parse(rawTranscript: String, nowMs: Long): VoiceCommand? = synchronized(lock) {
        if (lastCommandTimestampMs != UNSET_TIME && (nowMs - lastCommandTimestampMs) < cooldownMs) {
            return null
        }

        val normalized = normalize(rawTranscript)
        if (normalized.isEmpty()) return null

        val command = matchCustomPhrasesLocked(normalized) ?: matchDefaultPhrases(normalized)
        if (command != null) {
            lastCommandTimestampMs = nowMs
        }
        return command
    }

    private fun matchCustomPhrasesLocked(normalized: String): VoiceCommand? {
        val customEntries = listOf(
            VoiceCommand.NEXT to preferences.customNextPhrase,
            VoiceCommand.BACK to preferences.customBackPhrase,
            VoiceCommand.PAUSE_PLAY to preferences.customPausePhrase,
            VoiceCommand.SWIPE_RIGHT to preferences.customRightPhrase,
            VoiceCommand.SWIPE_LEFT to preferences.customLeftPhrase
        )

        for ((command, rawPhrases) in customEntries) {
            if (rawPhrases.isBlank()) continue
            val phrases = rawPhrases.split(',', ';')
                .map { normalize(it) }
                .filter { it.isNotEmpty() }
            if (phrases.any { containsPhrase(normalized, it) }) {
                return command
            }
        }
        return null
    }

    private fun matchDefaultPhrases(normalized: String): VoiceCommand? {
        if (DEFAULT_RIGHT_KEYWORDS.any { containsPhrase(normalized, it) }) return VoiceCommand.SWIPE_RIGHT
        if (DEFAULT_LEFT_KEYWORDS.any { containsPhrase(normalized, it) }) return VoiceCommand.SWIPE_LEFT
        if (DEFAULT_PAUSE_KEYWORDS.any { containsPhrase(normalized, it) }) return VoiceCommand.PAUSE_PLAY
        if (DEFAULT_NEXT_KEYWORDS.any { containsPhrase(normalized, it) }) return VoiceCommand.NEXT
        if (DEFAULT_BACK_KEYWORDS.any { containsPhrase(normalized, it) }) return VoiceCommand.BACK
        return null
    }

    private fun containsPhrase(transcript: String, phrase: String): Boolean {
        if (transcript == phrase) return true
        val paddedTranscript = " $transcript "
        val paddedPhrase = " $phrase "
        return paddedTranscript.contains(paddedPhrase)
    }

    private fun normalize(text: String): String = text
        .lowercase(Locale.ROOT)
        .replace(NON_WORD_REGEX, " ")
        .trim()
        .replace(MULTI_SPACE_REGEX, " ")

    companion object {
        const val DEFAULT_VOICE_COOLDOWN_MS = 850L
        private const val UNSET_TIME = -1L

        private val NON_WORD_REGEX = Regex("[^\\p{L}\\p{Nd}\\s]")
        private val MULTI_SPACE_REGEX = Regex("\\s+")

        // Includes common Indonesian speech-to-text phonetic variants for English words
        val DEFAULT_NEXT_KEYWORDS = listOf(
            "next", "nex", "neks", "nek", "lanjut", "berikutnya", "bawah", "skip", "ganti"
        )
        val DEFAULT_BACK_KEYWORDS = listOf(
            "back", "bek", "bak", "kembali", "sebelumnya", "atas", "balik"
        )
        val DEFAULT_PAUSE_KEYWORDS = listOf(
            "pause", "paus", "pos", "jeda", "berhenti", "stop", "play", "putar"
        )
        val DEFAULT_RIGHT_KEYWORDS = listOf(
            "geser kanan", "swipe kanan", "kanan", "right", "rait"
        )
        val DEFAULT_LEFT_KEYWORDS = listOf(
            "geser kiri", "swipe kiri", "kiri", "left", "lef"
        )
    }
}
