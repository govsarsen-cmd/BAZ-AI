package com.bazassistant.app.ui

/**
 * Short Russian vocalizations used by the existing Android TTS voice.
 * These are deliberately brief so they can be queued between sentences.
 */
object EmotionEffectSpeech {
    private val phrases = mapOf(
        "laugh" to "Ха-ха!",
        "chuckle" to "Хе-хе.",
        "sigh" to "Фух...",
        "hmm" to "Хм...",
        "gasp" to "Ах!",
        "snort" to "Пф!"
    )

    fun phrase(tag: String): String? = phrases[tag]
}
