package com.bazassistant.app.voice.synthesis

import android.content.Context
import android.speech.tts.TextToSpeech
import java.util.Locale

/** Offline Android TTS adapter. RHVoice is preferred when installed; device TTS is fallback. */
class AndroidSpeechOutput(context: Context) {
    private val appContext = context.applicationContext

    @Volatile private var ready = false
    @Volatile private var pendingText: String? = null
    @Volatile
    var engineLabel: String = "TTS загружается"
        private set

    private var engine: TextToSpeech? = null
    private var rhVoiceChecked = false
    private var fallbackStarted = false
    private var utteranceCounter = 0

    init { initialize(engineName = null) }

    @Synchronized
    fun speak(text: String): Boolean {
        if (text.isBlank()) return false
        if (!ready) {
            pendingText = text
            return false
        }
        return speakNow(text)
    }

    @Synchronized
    fun stop() {
        pendingText = null
        engine?.stop()
    }

    @Synchronized
    fun shutdown() {
        ready = false
        pendingText = null
        engine?.stop()
        engine?.shutdown()
        engine = null
    }

    fun isReady(): Boolean = ready

    private fun initialize(engineName: String?) {
        try {
            var candidate: TextToSpeech? = null
            val listener = TextToSpeech.OnInitListener { status ->
                val active = candidate ?: return@OnInitListener
                if (engine !== active) return@OnInitListener
                if (status != TextToSpeech.SUCCESS) {
                    if (engineName != null) switchToSystemFallback(active)
                    else engineLabel = "TTS недоступен"
                    return@OnInitListener
                }

                var languageResult = active.setLanguage(Locale("ru", "RU"))
                if (languageResult == TextToSpeech.LANG_MISSING_DATA ||
                    languageResult == TextToSpeech.LANG_NOT_SUPPORTED) {
                    languageResult = active.setLanguage(Locale("ru"))
                }
                if (languageResult < TextToSpeech.LANG_AVAILABLE) {
                    if (engineName != null) switchToSystemFallback(active)
                    else engineLabel = "Нет русского голоса"
                    return@OnInitListener
                }

                if (engineName == null && !rhVoiceChecked) {
                    rhVoiceChecked = true
                    val rhVoice = active.engines.firstOrNull {
                        it.name.contains("rhvoice", ignoreCase = true) ||
                            it.label.contains("rhvoice", ignoreCase = true)
                    }
                    if (rhVoice != null && active.defaultEngine != rhVoice.name) {
                        active.stop()
                        active.shutdown()
                        initialize(rhVoice.name)
                        return@OnInitListener
                    }
                    engineLabel = if (rhVoice != null) "RHVoice" else "Системный TTS"
                } else {
                    engineLabel = if (engineName != null) "RHVoice" else "Системный TTS"
                }

                ready = true
                val queued = pendingText
                pendingText = null
                if (!queued.isNullOrBlank()) speakNow(queued)
            }

            val created = if (engineName == null) {
                TextToSpeech(appContext, listener)
            } else {
                TextToSpeech(appContext, listener, engineName)
            }
            candidate = created
            engine = created
        } catch (_: Exception) {
            ready = false
            engineLabel = "Ошибка TTS"
        }
    }

    @Synchronized
    private fun switchToSystemFallback(failedEngine: TextToSpeech) {
        if (fallbackStarted) {
            ready = false
            engineLabel = "TTS недоступен"
            return
        }
        fallbackStarted = true
        ready = false
        failedEngine.shutdown()
        engine = null
        initialize(engineName = null)
    }

    @Synchronized
    private fun speakNow(text: String): Boolean {
        val current = engine ?: return false
        if (!ready) {
            pendingText = text
            return false
        }
        utteranceCounter += 1
        return current.speak(text, TextToSpeech.QUEUE_FLUSH, null, "BAZ-$utteranceCounter") == TextToSpeech.SUCCESS
    }
}