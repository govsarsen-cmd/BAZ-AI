package com.bazassistant.app.ui

import androidx.lifecycle.ViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.bazassistant.app.ai.AiChatMessage
import com.bazassistant.app.ai.AiGroundingFormatter
import com.bazassistant.app.ai.AiGroundingSource
import com.bazassistant.app.ai.AiCredentialStore
import com.bazassistant.app.ai.AiPrivacy
import com.bazassistant.app.ai.AiProvider
import com.bazassistant.app.ai.AiProviderClient
import com.bazassistant.app.ai.AiProviderStreamListener
import com.bazassistant.app.ai.AiProviderSettings
import com.bazassistant.app.ai.OpenRouterQuota
import com.bazassistant.app.commands.LocalCommandEngine
import com.bazassistant.app.voice.synthesis.AndroidSpeechOutput
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineNemoEncDecCtcModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import okhttp3.Call
import java.io.Closeable
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs

/**
 * UI-independent BAZ voice pipeline.
 * AudioRecord -> Silero VAD -> GigaAM-v4 -> local commands -> optional text-only cloud AI.
 * Microphone samples remain in memory; no audio file is created or uploaded.
 */
class AssistantController(
    context: Context,
    private val listener: Listener
) : ViewModel(), Closeable {

    interface Listener {
        fun onState(text: String, listening: Boolean = false) {}
        fun onTranscript(text: String) {}
        fun onAnswer(text: String) {}
        fun onError(text: String) {}
        fun onSpeakingChanged(speaking: Boolean) {}
    }

    private companion object {
        const val SAMPLE_RATE = 16_000
        const val FEATURE_DIM = 64
        const val VAD_WINDOW = 512
        const val VAD_SILENCE_SECONDS = 0.45F
        const val MAX_LISTEN_SECONDS = 20
        const val MIN_SPEECH_SAMPLES = SAMPLE_RATE / 5
    }

    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val commandEngine = LocalCommandEngine(appContext)
    private val speechOutput = AndroidSpeechOutput(appContext)
    private val emotionEffectPlayer = EmotionEffectPlayer(appContext)
    private val pendingSpeechChunks = java.util.ArrayDeque<String>()
    private val pendingEmotionEffects = java.util.ArrayDeque<String>()
    private var minimumEmotionSentenceGap = 2
    private var sentencesSinceEmotionEffect = 0
    @Volatile private var speechSequenceActive = false
    private val credentialsStore = AiCredentialStore(appContext)
    private val aiClient = AiProviderClient(appContext)
    private val aiHistory = mutableListOf<AiChatMessage>()
    private val historyLock = Any()
    private val mutableUiState = MutableStateFlow<AssistantUiState>(AssistantUiState.LoadingModel)
    val uiState: StateFlow<AssistantUiState> = mutableUiState.asStateFlow()
    private val mutableTranscript = MutableStateFlow("")
    val transcript: StateFlow<String> = mutableTranscript.asStateFlow()
    private val mutableAnswer = MutableStateFlow("")
    val answer: StateFlow<String> = mutableAnswer.asStateFlow()
    private val mutableDebugTimings = MutableStateFlow<Map<String, Long>>(emptyMap())
    val debugTimings: StateFlow<Map<String, Long>> = mutableDebugTimings.asStateFlow()
    @Volatile private var speechEndedAt = 0L
    @Volatile private var textReadyAt = 0L
    @Volatile private var answerReadyAtElapsed = 0L
    private val requestGeneration = AtomicLong(0L)

    // These paths deliberately match GigaAmTestActivity and VoiceLoopActivity.
    private val modelFile = File(appContext.filesDir, "models/gigaam-v4/model.int8.onnx")
    private val tokensFile = File(appContext.filesDir, "models/gigaam-v4/tokens.txt")
    private val vadFile = File(appContext.filesDir, "models/gigaam-v4/silero_vad.int8.onnx")

    @Volatile private var listening = false
    @Volatile private var closed = false
    @Volatile private var audioRecord: AudioRecord? = null
    @Volatile private var activeAiCall: Call? = null
    private val aiCallLock = Any()
    @Volatile private var recognizer: OfflineRecognizer? = null

    val isListening: Boolean get() = listening

    private fun cancelActiveAiCall() {
        val call = synchronized(aiCallLock) {
            activeAiCall.also { activeAiCall = null }
        }
        call?.cancel()
    }

    private fun assignActiveAiCall(requestId: Long, call: Call) {
        val stale = synchronized(aiCallLock) {
            if (closed || requestId != requestGeneration.get()) {
                true
            } else {
                activeAiCall = call
                false
            }
        }
        if (stale) call.cancel()
    }

    private fun clearActiveAiCall(requestId: Long) {
        synchronized(aiCallLock) {
            if (requestId == requestGeneration.get()) activeAiCall = null
        }
    }

    init {
        speechOutput.onSpeakingChanged = { speaking ->
            post {
                if (!closed) {
                    // Ignore delayed speech callbacks while a newer microphone request is active.
                    listener.onSpeakingChanged(speaking && !listening)
                    if (listening) {
                        listener.onState("Слушаю…", true)
                    } else if (speaking) {
                        listener.onState("Озвучиваю ответ…", false)
                        mutableDebugTimings.value = mutableDebugTimings.value + ("sound_started_after_answer_ms" to (SystemClock.elapsedRealtime() - answerReadyAtElapsed).coerceAtLeast(0L))
                        transition(AssistantUiEvent.OutputStarted)
                    } else if (speechSequenceActive) {
                        advanceSpeechSequence()
                    } else {
                        listener.onState("Готово", false)
                        transition(AssistantUiEvent.OutputFinished)
                    }
                }
            }
        }
        worker.execute {
            try {
                if (closed) return@execute
                if (BazModelInstallValidation.isModelReady(modelFile) &&
                    BazModelInstallValidation.isTokensReady(tokensFile) &&
                    BazModelInstallValidation.isVadReady(vadFile)) {
                    val loaded = createRecognizer()
                    if (closed) {
                        loaded.release()
                        return@execute
                    }
                    recognizer = loaded
                    transition(AssistantUiEvent.ModelReady)
                } else if (!closed) {
                    transition(AssistantUiEvent.ModelMissing)
                }
            } catch (error: Exception) {
                if (!closed) {
                    transition(AssistantUiEvent.Failed(AssistantErrorKind.MODEL, error.message ?: "Не удалось загрузить модель"))
                }
            }
        }
    }

    fun hasMicrophonePermission(): Boolean =
        appContext.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    fun reloadModel() {
        if (closed) return
        // Model replacement is exclusive with microphone/ASR/cloud work. Invalidate the
        // active request first; the single worker queue lets native ASR release its resources
        // before the model reload task starts.
        cancelRequest()
        mutableUiState.value = AssistantUiState.LoadingModel
        worker.execute {
            try {
                if (closed) return@execute
                if (!BazModelInstallValidation.isModelReady(modelFile) ||
                    !BazModelInstallValidation.isTokensReady(tokensFile) ||
                    !BazModelInstallValidation.isVadReady(vadFile)) {
                    if (!closed) transition(AssistantUiEvent.ModelMissing)
                    return@execute
                }
                // Release the previous native model before loading another one.
                // Holding two GigaAM sessions at once can exhaust RAM on mid-range phones.
                val previous = recognizer
                recognizer = null
                try { previous?.release() } catch (_: Exception) { }
                if (closed) return@execute
                val replacement = createRecognizer()
                if (closed) {
                    replacement.release()
                    return@execute
                }
                recognizer = replacement
                transition(AssistantUiEvent.ModelReady)
            } catch (error: Exception) {
                if (!closed) {
                    transition(AssistantUiEvent.Failed(AssistantErrorKind.MODEL, error.message ?: "Не удалось загрузить модель"))
                }
            }
        }
    }

    fun modelStatus(): String {
        val modelReady = BazModelInstallValidation.isModelReady(modelFile)
        val tokensReady = BazModelInstallValidation.isTokensReady(tokensFile)
        val vadReady = BazModelInstallValidation.isVadReady(vadFile)
        return "GigaAM: ${if (modelReady) "готова" else "нет модели"} · " +
            "tokens: ${if (tokensReady) "готовы" else "нет словаря"} · " +
            "Silero VAD: ${if (vadReady) "готов" else "нет модели"}"
    }

    fun startListening() {
        if (closed || listening) return
        if (!hasMicrophonePermission()) {
            transition(AssistantUiEvent.Failed(AssistantErrorKind.PERMISSION, "Нужно разрешение на микрофон."))
            emitState("Нужно разрешение на микрофон.")
            return
        }
        if (!BazModelInstallValidation.isModelReady(modelFile) ||
            !BazModelInstallValidation.isTokensReady(tokensFile)) {
            transition(AssistantUiEvent.Failed(AssistantErrorKind.MODEL, "Сначала установи GigaAM-v4 и tokens.txt через режим разработчика."))
            emitState("Сначала установи GigaAM-v4 и tokens.txt через режим разработчика.")
            return
        }
        if (!BazModelInstallValidation.isVadReady(vadFile)) {
            transition(AssistantUiEvent.Failed(AssistantErrorKind.MODEL, "Не найдена модель Silero VAD."))
            emitState("Не найдена модель Silero VAD. Выбери её в режиме разработчика.")
            return
        }
        if (recognizer == null) {
            transition(AssistantUiEvent.Failed(AssistantErrorKind.MODEL, "Модель ещё загружается. Подожди немного."))
            emitState("Модель ещё загружается. Подожди немного.")
            return
        }

        val requestId = requestGeneration.incrementAndGet()
        cancelActiveAiCall()
        try {
            val current = audioRecord
            if (current?.recordingState == AudioRecord.RECORDSTATE_RECORDING) current.stop()
        } catch (_: Exception) { }
        clearSpeechSequence()
        speechOutput.stop()
        listening = true
        mutableUiState.value = AssistantUiState.Listening(0f)
        emitState("Слушаю… произнеси фразу и сделай короткую паузу.", true, requestId)
        post {
            if (!closed && requestId == requestGeneration.get()) listener.onTranscript("Ожидаю речь…")
        }
        try {
            worker.execute { captureVadAndRecognize(requestId) }
        } catch (_: Exception) {
            if (requestId == requestGeneration.get()) {
                listening = false
                emitState("Не удалось запустить голосовой поток.", requestId = requestId)
            }
        }
    }

    fun stopListening() {
        if (!listening) return
        listening = false
        try {
            val current = audioRecord
            if (current?.recordingState == AudioRecord.RECORDSTATE_RECORDING) current.stop()
        } catch (_: Exception) {
            // The capture thread owns release and handles a concurrent stop.
        }
        transition(AssistantUiEvent.SpeechEnded)
        emitState("Останавливаю прослушивание…", requestId = requestGeneration.get())
    }

    fun setSpeechRate(rate: Float) {
        speechOutput.setSpeechRate(rate)
    }

    fun selectSpeechEngine(engineName: String?) {
        speechOutput.selectEngine(engineName)
    }

    fun testVoice() {
        speechOutput.speak("Привет! Это проверка голоса помощника БАЗ.")
    }

    fun stopSpeaking() {
        clearSpeechSequence()
        speechOutput.stop()
        listener.onSpeakingChanged(false)
        transition(AssistantUiEvent.OutputFinished)
    }

    fun submitText(text: String) {
        val phrase = text.trim()
        if (phrase.isBlank() || closed) return
        val requestId = requestGeneration.incrementAndGet()
        cancelActiveAiCall()
        listening = false
        try {
            val current = audioRecord
            if (current?.recordingState == AudioRecord.RECORDSTATE_RECORDING) current.stop()
        } catch (_: Exception) { }
        clearSpeechSequence()
        speechOutput.stop()
        transition(AssistantUiEvent.LocalCommandStarted)
        mutableTranscript.value = phrase
        speechEndedAt = 0L
        textReadyAt = SystemClock.elapsedRealtime()
        post {
            if (!closed && requestId == requestGeneration.get()) listener.onTranscript(phrase)
        }
        try {
            worker.execute { dispatchRecognizedText(phrase, requestId) }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            if (!closed && requestId == requestGeneration.get()) emitError("Не удалось запустить обработку текста.", requestId)
        }
    }

    fun cancelRequest() {
        requestGeneration.incrementAndGet()
        cancelActiveAiCall()
        clearSpeechSequence()
        speechOutput.stop()
        listening = false
        try {
            val current = audioRecord
            if (current?.recordingState == AudioRecord.RECORDSTATE_RECORDING) current.stop()
        } catch (_: Exception) { }
        transition(AssistantUiEvent.Reset)
        emitState("Запрос отменён.")
    }

    private fun transition(event: AssistantUiEvent) {
        mutableUiState.value = AssistantUiReducer.reduce(mutableUiState.value, event)
    }

    private fun captureVadAndRecognize(requestId: Long) {
        var vad: Vad? = null
        var recorder: AudioRecord? = null
        var speechSamples: FloatArray? = null
        var captureError: String? = null
        var sawSpeech = false
        val captureStart = SystemClock.elapsedRealtime()

        try {
            vad = Vad(
                config = VadModelConfig(
                    sileroVadModelConfig = SileroVadModelConfig(
                        model = vadFile.absolutePath,
                        threshold = 0.5F,
                        minSilenceDuration = VAD_SILENCE_SECONDS,
                        minSpeechDuration = 0.25F,
                        windowSize = VAD_WINDOW,
                        maxSpeechDuration = 15.0F
                    ),
                    sampleRate = SAMPLE_RATE,
                    numThreads = 1,
                    provider = "cpu",
                    debug = false
                )
            )

            val minBuffer = AudioRecord.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBuffer <= 0) throw IllegalStateException("AudioRecord buffer error: $minBuffer")

            val localRecorder = AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuffer, VAD_WINDOW * 2 * 8)
            )
            if (localRecorder.state != AudioRecord.STATE_INITIALIZED) {
                localRecorder.release()
                throw IllegalStateException("AudioRecord не инициализировался")
            }

            recorder = localRecorder
            audioRecord = localRecorder
            if (closed || !listening || requestId != requestGeneration.get()) return
            localRecorder.startRecording()

            val shortBuffer = ShortArray(VAD_WINDOW)
            val floatWindow = FloatArray(VAD_WINDOW)
            var filled = 0
            var sumSquares = 0.0
            while (listening && requestId == requestGeneration.get() && SystemClock.elapsedRealtime() - captureStart < MAX_LISTEN_SECONDS * 1000L) {
                val count = localRecorder.read(shortBuffer, 0, shortBuffer.size, AudioRecord.READ_BLOCKING)
                if (count < 0) {
                    if (!listening) break
                    throw IllegalStateException("AudioRecord.read вернул код $count")
                }
                if (count == 0) continue

                for (i in 0 until count) {
                    val sample = shortBuffer[i] / 32768.0F
                    floatWindow[filled++] = sample
                    val sampleAsDouble = sample.toDouble()
                    sumSquares += sampleAsDouble * sampleAsDouble
                    if (filled == VAD_WINDOW) {
                        vad.acceptWaveform(floatWindow.copyOf())
                        val rms = kotlin.math.sqrt(sumSquares / VAD_WINDOW).toFloat()
                        sumSquares = 0.0
                        if (listening) transition(AssistantUiEvent.LevelChanged(rms.coerceIn(0f, 1f)))
                        filled = 0
                        if (vad.isSpeechDetected() && !sawSpeech) {
                            sawSpeech = true
                            emitState("Речь обнаружена. Жду окончания фразы…", true, requestId)
                        }
                        if (!vad.empty()) {
                            val segment = vad.front()
                            vad.pop()
                            if (segment.samples.isNotEmpty()) {
                                speechSamples = segment.samples
                                listening = false
                                break
                            }
                        }
                    }
                }
                if (speechSamples != null) break
            }

            if (speechSamples == null && vad != null) {
                vad.flush()
                while (!vad.empty()) {
                    val segment = vad.front()
                    vad.pop()
                    if (segment.samples.isNotEmpty()) speechSamples = segment.samples
                }
            }
        } catch (error: Exception) {
            captureError = error.message ?: error.javaClass.simpleName
        } finally {
            if (requestId == requestGeneration.get()) listening = false
            try {
                if (recorder?.recordingState == AudioRecord.RECORDSTATE_RECORDING) recorder?.stop()
            } catch (_: Exception) { }
            try { recorder?.release() } catch (_: Exception) { }
            if (audioRecord === recorder) audioRecord = null
            try { vad?.release() } catch (_: Exception) { }
        }

        if (closed || requestId != requestGeneration.get()) return
        if (captureError != null) {
            emitError("Ошибка микрофона/VAD: $captureError", requestId)
            return
        }
        speechEndedAt = SystemClock.elapsedRealtime()
        transition(AssistantUiEvent.SpeechEnded)
        val samples = speechSamples
        if (samples == null || samples.size < MIN_SPEECH_SAMPLES) {
            transition(AssistantUiEvent.Reset)
            emitState(
                if (sawSpeech) "Не удалось завершить фразу. Попробуй сказать короче."
                else "Речь не обнаружена. Нажми кнопку и повтори.",
                false,
                requestId
            )
            return
        }
        recognizeAndDispatch(samples, requestId)
    }

    private fun createRecognizer(): OfflineRecognizer = OfflineRecognizer(
        config = OfflineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = FEATURE_DIM),
            modelConfig = OfflineModelConfig(
                nemo = OfflineNemoEncDecCtcModelConfig(model = modelFile.absolutePath),
                tokens = tokensFile.absolutePath,
                numThreads = 2,
                debug = false,
                provider = "cpu",
                modelType = "nemo_ctc"
            )
        )
    )

    private fun recognizeAndDispatch(samples: FloatArray, requestId: Long) {
        try {
            emitState("Распознаю речь локально на GigaAM-v4…", requestId = requestId)
            var current = recognizer
            if (current == null) {
                current = OfflineRecognizer(
                    config = OfflineRecognizerConfig(
                        featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = FEATURE_DIM),
                        modelConfig = OfflineModelConfig(
                            nemo = OfflineNemoEncDecCtcModelConfig(model = modelFile.absolutePath),
                            tokens = tokensFile.absolutePath,
                            numThreads = 2,
                            debug = false,
                            provider = "cpu",
                            modelType = "nemo_ctc"
                        )
                    )
                )
                recognizer = current
            }

            val stream = current.createStream()
            val recognized: String
            try {
                stream.acceptWaveform(samples, sampleRate = SAMPLE_RATE)
                current.decode(stream)
                recognized = current.getResult(stream).text.trim()
            } finally {
                stream.release()
            }

            if (closed || requestId != requestGeneration.get()) return
            if (recognized.isBlank()) {
                transition(AssistantUiEvent.Reset)
                emitState("Не удалось распознать слова. Попробуй ещё раз.", requestId = requestId)
                return
            }
            textReadyAt = SystemClock.elapsedRealtime()
            mutableTranscript.value = recognized
            mutableDebugTimings.value = mutableDebugTimings.value + ("speech_to_text_ms" to (textReadyAt - speechEndedAt).coerceAtLeast(0L))
            post {
                if (!closed && requestId == requestGeneration.get()) listener.onTranscript(recognized)
            }
            dispatchRecognizedText(recognized, requestId)
        } catch (error: Exception) {
            if (!closed && requestId == requestGeneration.get()) {
                emitError("Ошибка ASR: ${error.message ?: error.javaClass.simpleName}", requestId)
            }
        }
    }

    private fun dispatchRecognizedText(userText: String, requestId: Long) {
        if (closed || requestId != requestGeneration.get()) return
        transition(AssistantUiEvent.LocalCommandStarted)
        emitState("Выполняю локальную команду…", requestId = requestId)
        val outcome = commandEngine.execute(userText)
        if (closed || requestId != requestGeneration.get()) return
        val savedSpeechRate = appContext.getSharedPreferences("baz_voice_settings", Context.MODE_PRIVATE)
            .getFloat("speech_rate", 1.0f).coerceIn(0.5f, 2.5f)
        speechOutput.setSpeechRate(savedSpeechRate)
        mutableDebugTimings.value = mutableDebugTimings.value + ("command_ms" to (SystemClock.elapsedRealtime() - textReadyAt).coerceAtLeast(0L))
        if (outcome.handled) {
            deliverAnswer(outcome.speechText.ifBlank { outcome.displayText }, requestId = requestId)
        } else requestCloudAnswer(userText, requestId)
    }

    private fun requestCloudAnswer(userText: String, requestId: Long) {
        if (closed || requestId != requestGeneration.get()) return
        transition(AssistantUiEvent.CloudStarted)
        // The generation starts with the user's input and covers microphone, ASR and cloud callbacks.
        cancelActiveAiCall()

        val sensitiveContext = AiPrivacy.looksSensitive(userText) ||
            synchronized(historyLock) { aiHistory.any { AiPrivacy.looksSensitive(it.content) } }
        if (sensitiveContext) {
            deliverAnswer("В запросе или истории диалога могут быть личные или секретные данные. Я не отправил их в облако.", requestId = requestId)
            return
        }
        if (!AiPrivacy.isCloudTextAllowed(appContext)) {
            deliverAnswer("Локальная команда не найдена. Облачный ИИ выключен: разреши отправку текста в настройках приватности, если хочешь использовать его.", requestId = requestId)
            return
        }

        val selection = AiProviderSettings.selection(appContext)
        val provider: AiProvider = selection.provider
        val credentials = try { credentialsStore.read(provider) } catch (_: Exception) { null }
        if (credentials == null) {
            deliverAnswer("Для разговорного режима добавь API-ключ ${provider.displayName} в настройках ИИ. Локальные команды работают без него.", requestId = requestId)
            return
        }

        if (closed || requestId != requestGeneration.get()) return
        val quota = OpenRouterQuota.reserve(appContext)
        if (!quota.allowed) {
            deliverAnswer(quota.message, requestId = requestId)
            return
        }

        val answer = StringBuilder()
        val emotionParser = EmotionTagParser()
        val emotionEffects = mutableListOf<String>()
        var groundingSources: List<AiGroundingSource> = emptyList()
        var groundingQueries: List<String> = emptyList()
        val history = synchronized(historyLock) { aiHistory.takeLast(12).toList() }
        if (closed || requestId != requestGeneration.get()) return
        emitState("Обрабатываю текст через ${provider.displayName}. Аудио не отправляется.", requestId = requestId)
        try {
            val request = aiClient.stream(
                provider = provider,
                model = selection.model,
                credentials = credentials,
                history = history,
                userMessage = userText,
                listener = object : AiProviderStreamListener {
                    override fun onDelta(text: String) {
                        if (closed || requestId != requestGeneration.get()) return
                        emotionParser.feed(text).forEach { event ->
                            when (event) {
                                is EmotionTagParser.Event.Text -> answer.append(event.value)
                                is EmotionTagParser.Event.Effect -> emotionEffects += event.tag
                            }
                        }
                        val partial = answer.toString()
                        if (closed || requestId != requestGeneration.get()) return
            mutableAnswer.value = partial
                        post { if (!closed && requestId == requestGeneration.get()) listener.onAnswer(partial) }
                    }

                    override fun onGrounding(
                        sources: List<AiGroundingSource>,
                        searchQueries: List<String>,
                        searchSuggestionsHtml: String?
                    ) {
                        if (closed || requestId != requestGeneration.get()) return
                        groundingSources = sources
                        groundingQueries = searchQueries
                    }

                    override fun onComplete() {
                        if (closed || requestId != requestGeneration.get()) return
                        clearActiveAiCall(requestId)
                        emotionParser.finish().forEach { event ->
                            when (event) {
                                is EmotionTagParser.Event.Text -> answer.append(event.value)
                                is EmotionTagParser.Event.Effect -> emotionEffects += event.tag
                            }
                        }
                        val fullAnswer = answer.toString().trim()
                        if (fullAnswer.isBlank()) {
                            deliverAnswer("ИИ вернул пустой ответ. Попробуй переформулировать вопрос.", requestId = requestId)
                            return
                        }
                        synchronized(historyLock) {
                            if (closed || requestId != requestGeneration.get()) return
                            aiHistory += AiChatMessage("user", userText)
                            aiHistory += AiChatMessage("assistant", fullAnswer)
                            while (aiHistory.size > 12) aiHistory.removeAt(0)
                        }
                        val displayAnswer = AiGroundingFormatter.appendToAnswerPlainText(
                            fullAnswer,
                            groundingSources,
                            groundingQueries
                        )
                        deliverAnswer(
                            fullAnswer,
                            emotionEffects.toList(),
                            requestId,
                            displayText = displayAnswer
                        )
                    }

                    override fun onError(message: String) {
                        if (closed || requestId != requestGeneration.get()) return
                        clearActiveAiCall(requestId)
                        deliverAnswer("Не удалось получить ответ от ${provider.displayName}. $message", requestId = requestId)
                    }
                }
            )
            assignActiveAiCall(requestId, request)
        } catch (error: Exception) {
            if (requestId == requestGeneration.get() && !closed) {
                clearActiveAiCall(requestId)
                deliverAnswer(error.message ?: "Не удалось запустить запрос к ${provider.displayName}.", requestId = requestId)
            }
        }
    }

    private fun deliverAnswer(
        text: String,
        emotionEffects: List<String> = emptyList(),
        requestId: Long? = null,
        displayText: String = text
    ) {
        if (closed || (requestId != null && requestId != requestGeneration.get())) return
        post {
            if (closed || (requestId != null && requestId != requestGeneration.get())) return@post
            mutableAnswer.value = displayText
            listener.onAnswer(displayText)
            listener.onState("Готово · ${speechOutput.engineLabel}")
            answerReadyAtElapsed = SystemClock.elapsedRealtime()
            val chunks = SentenceChunker.split(text)
            clearSpeechSequence()
            if (chunks.isNotEmpty()) {
                if (speechEndedAt > 0L) {
                    mutableDebugTimings.value = mutableDebugTimings.value + ("answer_ready_after_speech_ms" to (answerReadyAtElapsed - speechEndedAt).coerceAtLeast(0L))
                }
                minimumEmotionSentenceGap = appContext.getSharedPreferences(
                    "baz_voice_preferences", Context.MODE_PRIVATE
                ).getInt("emotion_effect_sentence_gap", 2).coerceAtLeast(2)
                sentencesSinceEmotionEffect = 1
                pendingSpeechChunks.addAll(chunks.drop(1))
                pendingEmotionEffects.addAll(emotionEffects)
                speechSequenceActive = true
                speechOutput.speak(chunks.first())
            } else transition(AssistantUiEvent.OutputFinished)
        }
    }

    /** Called only after the current TTS sentence has completed. */
    private fun advanceSpeechSequence() {
        if (closed || !speechSequenceActive) return
        if (pendingSpeechChunks.isEmpty()) {
            speechSequenceActive = false
            transition(AssistantUiEvent.OutputFinished)
            listener.onState("Готово", false)
            return
        }

        val shouldPlayEffect = pendingEmotionEffects.isNotEmpty() &&
            sentencesSinceEmotionEffect >= minimumEmotionSentenceGap
        if (shouldPlayEffect) {
            val tag = pendingEmotionEffects.removeFirst()
            sentencesSinceEmotionEffect = 0
            val started = emotionEffectPlayer.play(tag) {
                main.post {
                    if (!closed && speechSequenceActive) speakNextQueuedSentence()
                }
            }
            if (started) return
        }
        speakNextQueuedSentence()
    }

    private fun speakNextQueuedSentence() {
        if (closed || !speechSequenceActive) return
        if (pendingSpeechChunks.isEmpty()) {
            speechSequenceActive = false
            transition(AssistantUiEvent.OutputFinished)
            listener.onState("Готово", false)
            return
        }
        val next = pendingSpeechChunks.removeFirst()
        sentencesSinceEmotionEffect++
        speechOutput.speak(next)
    }

    private fun clearSpeechSequence() {
        speechSequenceActive = false
        pendingSpeechChunks.clear()
        pendingEmotionEffects.clear()
        emotionEffectPlayer.stop()
    }

    fun pauseForBackground() {
        if (closed) return
        // This screen is not a microphone foreground service: stop capture, cloud work,
        // and speech as soon as the Activity leaves the foreground.
        cancelRequest()
        stopSpeaking()
        emitState("БАЗ приостановлен, пока приложение находится в фоне.")
    }

    fun clearConversation() {
        requestGeneration.incrementAndGet()
        synchronized(historyLock) { aiHistory.clear() }
        cancelActiveAiCall()
        listening = false
        try {
            val current = audioRecord
            if (current?.recordingState == AudioRecord.RECORDSTATE_RECORDING) current.stop()
        } catch (_: Exception) { }
        clearSpeechSequence()
        speechOutput.stop()
        emitState("Контекст разговора очищен.")
    }

    private fun emitState(
        text: String,
        isListening: Boolean = false,
        requestId: Long? = null
    ) {
        post {
            if (!closed && (requestId == null || requestId == requestGeneration.get())) {
                listener.onState(text, isListening)
            }
        }
    }

    private fun emitError(text: String, requestId: Long? = null) {
        if (closed || (requestId != null && requestId != requestGeneration.get())) return
        val kind = when {
            text.contains("ASR", ignoreCase = true) -> AssistantErrorKind.ASR
            text.contains("микрофон", ignoreCase = true) || text.contains("VAD", ignoreCase = true) -> AssistantErrorKind.MICROPHONE
            else -> AssistantErrorKind.INTERNAL
        }
        transition(AssistantUiEvent.Failed(kind, text))
        post {
            if (!closed && (requestId == null || requestId == requestGeneration.get())) {
                listener.onError(text)
                listener.onState(text, false)
            }
        }
    }

    private fun post(action: () -> Unit) {
        main.post(action)
    }

    override fun onCleared() {
        close()
        super.onCleared()
    }

    override fun close() {
        if (closed) return
        closed = true
        requestGeneration.incrementAndGet()
        commandEngine.shutdown()
        listening = false
        try {
            val current = audioRecord
            if (current?.recordingState == AudioRecord.RECORDSTATE_RECORDING) current.stop()
        } catch (_: Exception) { }
        cancelActiveAiCall()
        clearSpeechSequence()
        speechOutput.onSpeakingChanged = null
        speechOutput.shutdown()
        emotionEffectPlayer.release()
        aiClient.shutdown()
        try {
            worker.execute {
                try { recognizer?.release() } catch (_: Exception) { }
                recognizer = null
            }
            worker.shutdown()
        } catch (_: Exception) {
            try { recognizer?.release() } catch (_: Exception) { }
            recognizer = null
        }
    }
}
