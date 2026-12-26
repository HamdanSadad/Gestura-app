package com.airscroll.app.engine

import com.airscroll.app.data.VoiceCommandPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VoiceCommandParserTest {

    @Test
    fun `matches all 5 voice commands including swipe right, swipe left, and Indonesian phonetic variants`() {
        val parser = VoiceCommandParser(cooldownMs = 800L)

        assertEquals(VoiceCommand.NEXT, parser.parse("neks", 1000L))
        assertEquals(VoiceCommand.BACK, parser.parse("bek", 2000L))
        assertEquals(VoiceCommand.PAUSE_PLAY, parser.parse("paus", 3000L))
        assertEquals(VoiceCommand.SWIPE_RIGHT, parser.parse("geser kanan", 4000L))
        assertEquals(VoiceCommand.SWIPE_LEFT, parser.parse("kiri", 5000L))
    }

    @Test
    fun `matches custom comma-separated extra voice phrases`() {
        val parser = VoiceCommandParser(
            initialPreferences = VoiceCommandPreferences(
                customNextPhrase = "gas, pindah",
                customPausePhrase = "tahan dulu",
                customRightPhrase = "profil"
            ),
            cooldownMs = 800L
        )

        assertEquals(VoiceCommand.NEXT, parser.parse("gas", 1000L))
        assertEquals(VoiceCommand.NEXT, parser.parse("pindah dong", 2000L))
        assertEquals(VoiceCommand.PAUSE_PLAY, parser.parse("tahan dulu", 3000L))
        assertEquals(VoiceCommand.SWIPE_RIGHT, parser.parse("profil", 4000L))
    }

    @Test
    fun `cooldown prevents partial and final speech result double-trigger`() {
        val parser = VoiceCommandParser(cooldownMs = 850L)

        assertEquals(VoiceCommand.NEXT, parser.parse("next", 1000L))
        assertNull(parser.parse("next", 1200L))
        assertEquals(VoiceCommand.PAUSE_PLAY, parser.parse("pause", 1900L))
    }
}
