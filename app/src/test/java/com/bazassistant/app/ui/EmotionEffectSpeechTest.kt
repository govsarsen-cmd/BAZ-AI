package com.bazassistant.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EmotionEffectSpeechTest {
    @Test
    fun mapsEveryAllowedTagToAShortVocalization() {
        assertEquals("Ха-ха!", EmotionEffectSpeech.phrase("laugh"))
        assertEquals("Хе-хе.", EmotionEffectSpeech.phrase("chuckle"))
        assertEquals("Фух...", EmotionEffectSpeech.phrase("sigh"))
        assertEquals("Хм...", EmotionEffectSpeech.phrase("hmm"))
        assertEquals("Ах!", EmotionEffectSpeech.phrase("gasp"))
        assertEquals("Пф!", EmotionEffectSpeech.phrase("snort"))
    }

    @Test
    fun unknownTagsDoNotProduceAudio() {
        assertNull(EmotionEffectSpeech.phrase("unknown"))
    }
}
