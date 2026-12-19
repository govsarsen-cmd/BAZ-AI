package com.bazassistant.app.voice.synthesis

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/** Offline Android TTS adapter. RHVoice is preferred when installed; device TTS is fallback. */
class AndroidSpeechOutput(context: Context) {
    private val appContext = context.applicationContext

    @Volatile private var ready = false
    @Volatile private var pendingText: String? = null
    @Volatile var onSpeakingChanged: ((Boolean) -> Unit)? = null
    @Volatile var onReadyChanged: (() -> Unit)? = null
    @Volatile var onUtteranceRequested: (() -> Unit)? = null
    @Volatile var onUtteranceStarted: (() -> Unit)? = null
    @Volatile
    var engineLabel: String = "TTS загружается"
        private set

    private var engine: TextToSpeech? = null
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var audioFocusRequest: AudioFocusRequest? = null
    private var activeUtterances = 0
    private var rhVoiceChecked = false
    private var fallbackStarted = false
    private var autoFallbackToRhVoice = false
    private var utteranceCounter = 0
    private var speechRate: Float = appContext.getSharedPreferences(VOICE_PREFS, Context.MODE_PRIVATE)
        .getFloat(KEY_SPEECH_RATE, 1.0f).coerceIn(0.5f, 2.5f)

    init { initialize(engineName = selectedEngine()) }

    fun availableEngines(): List<Pair<String, String>> {
        val current = engine ?: return emptyList()
        return current.engines.map { it.name to it.label }.distinctBy { it.first }
    }

    fun speechRate(): Float = speechRate

    fun selectedEngine(): String? =
        appContext.getSharedPreferences(VOICE_PREFS, Context.MODE_PRIVATE)
            .getString(KEY_TTS_ENGINE, null)

    fun setSpeechRate(rate: Float) {
        speechRate = rate.coerceIn(0.5f, 2.5f)
        appContext.getSharedPreferences(VOICE_PREFS, Context.MODE_PRIVATE).edit()
            .putFloat(KEY_SPEECH_RATE, speechRate).apply()
        try { engine?.setSpeechRate(speechRate) } catch (_: Exception) { }
    }

    @Synchronized
    fun selectEngine(engineName: String?) {
        appContext.getSharedPreferences(VOICE_PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_TTS_ENGINE, engineName).apply()
        try { engine?.stop() } catch (_: Exception) { }
        releaseSpeechFocus()
        try { engine?.shutdown() } catch (_: Exception) { }
        engine = null
        ready = false
        rhVoiceChecked = false
        fallbackStarted = false
        autoFallbackToRhVoice = false
        initialize(engineName)
    }

    @Synchronized
    fun speak(text: String): Boolean {
        if (text.isBlank()) return false
        onUtteranceRequested?.invoke()
        if (!ready) {
            pendingText = text
            return false
        }
        return speakNow(text)
    }

    /** Adds a sentence to the current TTS queue without flushing earlier sentences. */
    @Synchronized
    fun enqueue(text: String): Boolean {
        if (text.isBlank()) return false
        onUtteranceRequested?.invoke()
        val current = engine ?: return false
        if (!ready) {
            pendingText = listOfNotNull(pendingText, text).joinToString(" ")
            return false
        }
        requestSpeechFocus()
        utteranceCounter += 1
        try { current.setSpeechRate(speechRate) } catch (_: Exception) { }
        val accepted = current.speak(text, TextToSpeech.QUEUE_ADD, null, "BAZ-$utteranceCounter") == TextToSpeech.SUCCESS
        if (accepted) activeUtterances++ else if (activeUtterances == 0) releaseSpeechFocus()
        return accepted
    }

    @Synchronized
    fun stop() {
        pendingText = null
        engine?.stop()
        activeUtterances = 0
        releaseSpeechFocus()
    }

    @Synchronized
    fun shutdown() {
        ready = false
        pendingText = null
        engine?.stop()
        activeUtterances = 0
        releaseSpeechFocus()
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
                    if (engineName != null) {
                        switchToSystemFallback(active)
                    } else {
                        val defaultInfo = active.engines.firstOrNull { it.name == active.defaultEngine }
                        autoFallbackToRhVoice = defaultInfo != null &&
                            (defaultInfo.name.contains("ruvoice", true) || defaultInfo.label.contains("ruvoice", true))
                        if (autoFallbackToRhVoice) switchToSystemFallback(active) else engineLabel = "TTS недоступен"
                    }
                    return@OnInitListener
                }
                if (engineName == null && !rhVoiceChecked) {
                    val defaultInfo = active.engines.firstOrNull { it.name == active.defaultEngine }
                    if (defaultInfo != null &&
                        (defaultInfo.name.contains("ruvoice", true) || defaultInfo.label.contains("ruvoice", true))) {
                        autoFallbackToRhVoice = true
                    }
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
                    val preferred = active.engines.firstOrNull {
                        it.name.contains("ruvoice", ignoreCase = true) ||
                            it.label.contains("ruvoice", ignoreCase = true)
                    } ?: active.engines.firstOrNull {
                        it.name.contains("rhvoice", ignoreCase = true) ||
                            it.label.contains("rhvoice", ignoreCase = true)
                    }
                    if (preferred != null && (preferred.name.contains("ruvoice", true) || preferred.label.contains("ruvoice", true))) {
                        autoFallbackToRhVoice = true
                    }
                    if (preferred != null && active.defaultEngine != preferred.name) {
                        active.stop()
                        active.shutdown()
                        initialize(preferred.name)
                        return@OnInitListener
                    }
                    engineLabel = when {
                        preferred != null && (preferred.name.contains("ruvoice", true) || preferred.label.contains("ruvoice", true)) -> "RuVoice · Silero TTS"
                        preferred != null -> "RHVoice"
                        else -> labelForEngine(active.defaultEngine, active.engines)
                    }
                } else {
                    engineLabel = labelForEngine(engineName ?: active.defaultEngine, active.engines)
                }

                active.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        onUtteranceStarted?.invoke()
                        onSpeakingChanged?.invoke(true)
                    }

                    override fun onDone(utteranceId: String?) {
                        completeUtterance()
                        onSpeakingChanged?.invoke(false)
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        completeUtterance()
                        onSpeakingChanged?.invoke(false)
                    }

                    override fun onError(utteranceId: String?, errorCode: Int) {
                        completeUtterance()
                        onSpeakingChanged?.invoke(false)
                    }

                    override fun onStop(utteranceId: String?, interrupted: Boolean) {
                        onSpeakingChanged?.invoke(false)
                    }
                })

                ready = true
                onReadyChanged?.invoke()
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

    private fun labelForEngine(name: String, engines: List<TextToSpeech.EngineInfo>): String {
        val engineInfo = engines.firstOrNull { it.name == name }
        val identity = "$name ${engineInfo?.label.orEmpty()}".lowercase(Locale.ROOT)
        return when {
            identity.contains("ruvoice") -> "RuVoice · Silero TTS"
            identity.contains("rhvoice") -> "RHVoice"
            else -> "Системный TTS"
        }
    }

    @Synchronized
    private fun switchToSystemFallback(failedEngine: TextToSpeech) {
        if (autoFallbackToRhVoice) {
            autoFallbackToRhVoice = false
            val rhVoice = failedEngine.engines.firstOrNull {
                it.name.contains("rhvoice", ignoreCase = true) ||
                    it.label.contains("rhvoice", ignoreCase = true)
            }
            if (rhVoice != null) {
                ready = false
                failedEngine.shutdown()
                engine = null
                initialize(rhVoice.name)
                return
            }
        }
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
        activeUtterances = 0
        releaseSpeechFocus()
        requestSpeechFocus()
        utteranceCounter += 1
        try { current.setSpeechRate(speechRate) } catch (_: Exception) { }
        val accepted = current.speak(text, TextToSpeech.QUEUE_FLUSH, null, "BAZ-$utteranceCounter") == TextToSpeech.SUCCESS
        if (accepted) activeUtterances = 1 else releaseSpeechFocus()
        return accepted
    }

    @Synchronized
    private fun requestSpeechFocus() {
        if (audioFocusRequest != null) return
        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(attributes)
            .setAcceptsDelayedFocusGain(false)
            .setOnAudioFocusChangeListener { /* Keep TTS lifecycle controlled by utterance callbacks. */ }
            .build()
        audioFocusRequest = request
        val result = audioManager.requestAudioFocus(request)
        if (result != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            audioFocusRequest = null
        }
    }

    @Synchronized
    private fun completeUtterance() {
        if (activeUtterances > 0) activeUtterances--
        if (activeUtterances == 0) releaseSpeechFocus()
    }

    @Synchronized
    private fun releaseSpeechFocus() {
        val request = audioFocusRequest ?: return
        try { audioManager.abandonAudioFocusRequest(request) } catch (_: Exception) { }
        audioFocusRequest = null
    }

    private companion object {
        const val VOICE_PREFS = "baz_voice_preferences"
        const val KEY_SPEECH_RATE = "speech_rate"
        const val KEY_TTS_ENGINE = "tts_engine"
    }
}
