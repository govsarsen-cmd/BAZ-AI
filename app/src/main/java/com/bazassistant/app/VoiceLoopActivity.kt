package com.bazassistant.app

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.text.method.LinkMovementMethod
import android.text.util.Linkify
import android.provider.OpenableColumns
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineNemoEncDecCtcModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import java.io.File
import java.io.FileOutputStream
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicBoolean
import com.bazassistant.app.commands.LocalCommandEngine
import com.bazassistant.app.performance.PerfMonitor
import com.bazassistant.app.ui.BazModelInstallValidation
import com.bazassistant.app.ui.BazModelFileInstaller
import com.bazassistant.app.voice.synthesis.AndroidSpeechOutput
import com.bazassistant.app.ai.AiChatMessage
import com.bazassistant.app.ai.AiSettingsActivity
import com.bazassistant.app.ai.AiCredentialStore
import com.bazassistant.app.ai.AiProviderClient
import com.bazassistant.app.ai.AiProviderSettings
import com.bazassistant.app.ai.OpenRouterQuota
import com.bazassistant.app.ai.AiPrivacy
import com.bazassistant.app.ai.AiProviderStreamListener
import com.bazassistant.app.ai.AiGroundingFormatter
import com.bazassistant.app.ai.AiGroundingSource
import okhttp3.Call
import android.view.View
import kotlin.math.abs

/**
 * Stage 4: button-activated local voice loop.
 * AudioRecord -> Silero VAD -> GigaAM-v4 -> text normalization -> local intent routing.
 * Audio is processed in RAM only; optional cloud requests receive recognized text, never audio.
 */
class VoiceLoopActivity : Activity() {
    private val palette: BazPalette by lazy { BazAppearance.palette(this) }
    private val returnTranscriptOnly: Boolean by lazy { intent.getBooleanExtra(EXTRA_RETURN_TRANSCRIPT, false) }
    private val developerPanelMode: Boolean by lazy { intent.getBooleanExtra(EXTRA_DEVELOPER_PANEL, false) }
    companion object {
        private const val SAMPLE_RATE = 16_000
        private const val FEATURE_DIM = 64
        private const val VAD_WINDOW = 512
        private const val VAD_SILENCE_SECONDS = 0.45F
        private const val MAX_LISTEN_SECONDS = 20
        private const val PICK_VAD = 8401
        private const val REQUEST_MIC = 8402
        const val EXTRA_RETURN_TRANSCRIPT = "baz_return_transcript"
        const val EXTRA_RECOGNIZED_TEXT = "baz_recognized_text"
        const val EXTRA_DEVELOPER_PANEL = "baz_developer_panel"
    }

    private val worker = Executors.newSingleThreadExecutor()
    private val requestGeneration = AtomicLong(0L)
    // Keep the native recognizer single-owner even after a request is invalidated.
    private val processingOwner = AtomicLong(0L)
    private val aiCallLock = Any()
    @Volatile private var isProcessing = false
    @Volatile private var activeAiCall: Call? = null
    private val modelFile: File by lazy { File(filesDir, "models/gigaam-v4/model.int8.onnx") }
    private val tokensFile: File by lazy { File(filesDir, "models/gigaam-v4/tokens.txt") }
    private val vadFile: File by lazy { File(filesDir, "models/gigaam-v4/silero_vad.int8.onnx") }

    private lateinit var filesText: TextView
    private lateinit var statusText: TextView
    private lateinit var transcriptText: TextView
    private lateinit var interpretationText: TextView
    private lateinit var vadButton: Button
    private lateinit var listenButton: Button
    private var assistantOrb: BazMotionOrbView? = null

    @Volatile private var isListening = false
    @Volatile private var audioRecord: AudioRecord? = null
    private var captureThread: Thread? = null
    private var recognizer: OfflineRecognizer? = null
    private var pendingStartAfterPermission = false
    private lateinit var commandEngine: LocalCommandEngine // BAZ_STAGE5_COMMAND_ENGINE
    private lateinit var speechOutput: AndroidSpeechOutput
    private var lastSpeechText: String = ""
    // BAZ_STAGE6_MULTIPROVIDER
    private lateinit var aiCredentialStore: AiCredentialStore
    private lateinit var aiProviderClient: AiProviderClient
    private val aiHistory = mutableListOf<AiChatMessage>()

    private fun cancelActiveAiCall() {
        val call = synchronized(aiCallLock) {
            activeAiCall.also { activeAiCall = null }
        }
        call?.cancel()
    }

    private fun assignActiveAiCall(requestId: Long, call: Call) {
        val stale = synchronized(aiCallLock) {
            if (isFinishing || isDestroyed || requestId != requestGeneration.get()) true
            else {
                activeAiCall = call
                false
            }
        }
        if (stale) {
            call.cancel()
            finishProcessing(requestId)
        }
    }

    private fun clearActiveAiCall(requestId: Long) {
        synchronized(aiCallLock) {
            if (requestId == requestGeneration.get()) activeAiCall = null
        }
    }

    private fun beginProcessing(requestId: Long): Boolean {
        if (!processingOwner.compareAndSet(0L, requestId)) return false
        isProcessing = true
        return true
    }

    private fun finishProcessing(requestId: Long) {
        // Old requests may finish after cancellation; only their own token can free the slot.
        if (processingOwner.compareAndSet(requestId, 0L)) {
            isProcessing = false
            runOnUiThread {
                // Even a stale request must refresh enabled controls after releasing its
                // own slot; it may not update transcript/status or touch another request.
                if (!isFinishing && !isDestroyed) refreshFiles()
            }
        }
    }
    private lateinit var cancelAiButton: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        BazAppearance.applySystemBars(this)
        commandEngine = LocalCommandEngine(this)
        PerfMonitor.initialize(this)
        speechOutput = AndroidSpeechOutput(this)
        speechOutput.onUtteranceRequested = { PerfMonitor.mark("tts_requested") }
        speechOutput.onUtteranceStarted = { PerfMonitor.mark("ai_first_audio"); PerfMonitor.mark("tts_first_audio") }
        speechOutput.onSpeakingChanged = { speaking ->
            runOnUiThread {
                if (!isFinishing && !isDestroyed) {
                    assistantOrb?.setState(if (speaking) BazOrbState.SPEAKING else BazOrbState.IDLE)
                }
            }
        }
        aiCredentialStore = AiCredentialStore(this)
        aiProviderClient = AiProviderClient(this)
        title = "BAZ · Stage 6"
        buildScreen()
        refreshFiles()
    }

    private fun buildScreen() {
        if (returnTranscriptOnly) {
            buildChatInputScreen()
            return
        }
        if (!developerPanelMode) {
            buildVoiceAssistantScreen()
            return
        }
        buildDeveloperDiagnosticsScreen()
    }

    private fun buildDeveloperDiagnosticsScreen() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(22), dp(20), dp(28))
            setBackgroundColor(palette.background)
        }
        root.addView(makeText("BAZ · STAGE 6", 13f, palette.accent, true))
        root.addView(makeText("Кнопочный Voice Loop", 26f, palette.primary, true, 6))
        root.addView(makeText(
            "Нажми кнопку, произнеси команду и замолчи. Сначала BAZ проверит локальные команды; " +
                "только если команда не распознана, после отдельного согласия может отправить в выбранный облачный ИИ " +
                "распознанный текст и ограниченную историю. Аудио остаётся в RAM.",
            14f, palette.muted, false, 10
        ))

        filesText = makeText("Проверка моделей…", 13f, palette.primary, false, 14)
        root.addView(filesText)
        vadButton = makeButton("ВЫБРАТЬ silero_vad.int8.onnx") { chooseVadFile() }
        root.addView(vadButton, topParams(12))
        statusText = makeText("Готов к настройке.", 14f, palette.accent, true, 16)
        root.addView(statusText)
        listenButton = makeButton("НАЧАТЬ ГОВОРИТЬ") { toggleListening() }
        root.addView(listenButton, topParams(12))
        root.addView(makeButton("ПОВТОРИТЬ ОТВЕТ") {
            if (lastSpeechText.isNotBlank()) speechOutput.speak(lastSpeechText)
        }, topParams(8))
        root.addView(makeButton("НАСТРОЙКИ ИИ · ПРОВАЙДЕРЫ") {
            startActivity(Intent(this, AiSettingsActivity::class.java))
        }, topParams(8))
        root.addView(makeButton("ЭКСПОРТ МЕТРИК CSV") { PerfMonitor.exportAndShare(this) }, topParams(8))
        root.addView(makeButton("P50 / P95 · СТАТИСТИКА") { AlertDialog.Builder(this).setTitle("BAZ Performance").setMessage(PerfMonitor.report()).setPositiveButton("Закрыть", null).show() }, topParams(8))
        root.addView(makeButton("ОЧИСТИТЬ КОНТЕКСТ ИИ") {
            val owner = processingOwner.get()
            val cloudWasActive = synchronized(aiCallLock) { activeAiCall != null }
            requestGeneration.incrementAndGet()
            cancelActiveAiCall()
            aiHistory.clear()
            isListening = false
            try { audioRecord?.stop() } catch (_: Exception) { }
            // Native ASR keeps its slot until decode actually returns.
            if (cloudWasActive && owner != 0L) finishProcessing(owner)
            speechOutput.stop()
            interpretationText.text = "Контекст разговора очищен."
            statusText.text = "Локальный контекст очищен."
            refreshFiles()
        }, topParams(8))
        cancelAiButton = makeButton("ОТМЕНИТЬ AI-ЗАПРОС") { cancelAiRequest() }.apply {
            visibility = View.GONE
        }
        root.addView(cancelAiButton, topParams(8))

        root.addView(makeText("РАСПОЗНАННЫЙ ТЕКСТ", 12f, palette.accent, true, 20))
        transcriptText = makeText("Здесь появится текст твоей команды.", 18f, palette.primary, true, 6)
        root.addView(transcriptText)
        root.addView(makeText("ЛОКАЛЬНОЕ ПОНИМАНИЕ BAZ", 12f, palette.accent, true, 20))
        interpretationText = makeText("Пока команды не выполняются. Здесь будет показано, что именно понял BAZ.", 15f, palette.primary, false, 6)
        interpretationText.autoLinkMask = Linkify.WEB_URLS
        interpretationText.linksClickable = true
        interpretationText.movementMethod = LinkMovementMethod.getInstance()
        root.addView(interpretationText)
        root.addView(makeButton("ОЧИСТИТЬ РЕЗУЛЬТАТ") {
            transcriptText.text = "Здесь появится текст твоей команды."
            interpretationText.text = "Пока команды не выполняются. Здесь будет показано, что именно понял BAZ."
            statusText.text = "Результат очищен."
        }, topParams(18))
        root.addView(makeText(
            "Параметры: 16 кГц · mono · Silero VAD INT8 · тишина 450 мс · GigaAM-v4 CTC E2E INT8 · " +
                "CPU 3 потока. Аудио хранится только в RAM. Для выхода из прослушивания нажми кнопку ещё раз.",
            12f, palette.muted, false, 18
        ))
        setContentView(ScrollView(this).apply { addView(root) })
    }



    private fun buildVoiceAssistantScreen() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = android.view.Gravity.CENTER_HORIZONTAL
            setPadding(dp(22), dp(26), dp(22), dp(24))
            setBackgroundColor(palette.background)
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
        }
        val brand = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        brand.addView(makeText("BAZ", 28f, palette.primary, true))
        brand.addView(makeText("Голосовой помощник", 12f, palette.muted, false, 1))
        header.addView(brand, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(makeButton("ИИ") {
            startActivity(Intent(this, AiSettingsActivity::class.java))
        })
        root.addView(header)

        val orb = BazMotionOrbView(this, palette).apply {
            assistantOrb = this
            setState(BazOrbState.IDLE)
            elevation = dp(4).toFloat()
            setOnClickListener { toggleListening() }
            contentDescription = "Начать голосовое общение"
        }
        root.addView(orb, LinearLayout.LayoutParams(dp(190), dp(190)).apply {
            gravity = android.view.Gravity.CENTER_HORIZONTAL
            topMargin = dp(38)
            bottomMargin = dp(22)
        })

        statusText = makeText("Готов к работе", 16f, palette.primary, true, 4)
        statusText.gravity = android.view.Gravity.CENTER
        root.addView(statusText)
        listenButton = makeButton("НАЧАТЬ ГОВОРИТЬ") { toggleListening() }
        root.addView(listenButton, topParams(18))

        val resultCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(BazAppearance.cardColor(this@VoiceLoopActivity, palette))
                cornerRadius = dp(18).toFloat()
            }
        }
        resultCard.addView(makeText("ТВОЯ ФРАЗА", 10f, palette.accent, true))
        transcriptText = makeText("Здесь появится распознанная речь.", 15f, palette.primary, false, 5)
        resultCard.addView(transcriptText)
        resultCard.addView(makeText("ОТВЕТ BAZ", 10f, palette.accent, true, 14))
        interpretationText = makeText("Скажи команду или задай вопрос.", 14f, palette.muted, false, 5)
        resultCard.addView(interpretationText)
        root.addView(resultCard, topParams(22))

        filesText = makeText("Проверяю локальные модели…", 11f, palette.muted, false, 16)
        root.addView(filesText)
        vadButton = makeButton("ВЫБРАТЬ SILERO VAD") { chooseVadFile() }
        root.addView(vadButton, topParams(8))
        cancelAiButton = makeButton("ОТМЕНИТЬ ЗАПРОС") { cancelAiRequest() }.apply {
            visibility = View.GONE
        }
        root.addView(cancelAiButton, topParams(8))
        root.addView(makeButton("ЗАКРЫТЬ") { finish() }, topParams(8))

        setContentView(ScrollView(this).apply {
            isFillViewport = true
            addView(root)
        })
    }

    private fun buildChatInputScreen() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = android.view.Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(28), dp(24), dp(28))
            setBackgroundColor(palette.background)
        }
        root.addView(makeText("BAZ", 32f, palette.primary, true))
        root.addView(makeText("Голосовой ввод", 20f, palette.primary, true, 6))
        root.addView(makeText(
            "Произнеси сообщение. BAZ распознает речь на устройстве и вернёт текст в чат.",
            14f, palette.muted, false, 8
        ))

        val orb = BazMotionOrbView(this, palette).apply {
            assistantOrb = this
            setState(BazOrbState.IDLE)
            elevation = dp(4).toFloat()
            setOnClickListener { toggleListening() }
            contentDescription = "Начать распознавание речи"
        }
        root.addView(orb, LinearLayout.LayoutParams(dp(160), dp(160)).apply {
            topMargin = dp(36)
            bottomMargin = dp(22)
        })

        statusText = makeText("Готов к записи.", 15f, palette.muted, true, 4)
        statusText.gravity = android.view.Gravity.CENTER
        root.addView(statusText)
        listenButton = makeButton("НАЧАТЬ ГОВОРИТЬ") { toggleListening() }
        root.addView(listenButton, topParams(18))

        filesText = makeText("Проверка моделей…", 12f, palette.muted, false, 18)
        root.addView(filesText)
        vadButton = makeButton("ВЫБРАТЬ SILERO VAD") { chooseVadFile() }
        root.addView(vadButton, topParams(10))
        root.addView(makeButton("НАСТРОИТЬ МОДЕЛЬ GIGAAM") {
            startActivity(Intent(this, GigaAmTestActivity::class.java))
        }, topParams(8))
        root.addView(makeButton("ЗАКРЫТЬ") {
            setResult(RESULT_CANCELED)
            finish()
        }, topParams(8))

        transcriptText = makeText("", 14f, palette.primary, false).apply { visibility = View.GONE }
        interpretationText = makeText("", 14f, palette.primary, false).apply { visibility = View.GONE }
        cancelAiButton = makeButton("ОТМЕНИТЬ") { cancelAiRequest() }.apply { visibility = View.GONE }
        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun chooseVadFile() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        startActivityForResult(intent, PICK_VAD)
    }

    @Deprecated("Uses ACTION_OPEN_DOCUMENT for broad Android compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != PICK_VAD || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        statusText.text = "Копирую Silero VAD в приватную папку BAZ…"
        vadButton.isEnabled = false
        listenButton.isEnabled = false
        worker.execute {
            try {
                val name = queryDisplayName(uri).orEmpty()
                if (name.isNotBlank() && !name.endsWith(".onnx", ignoreCase = true)) {
                    throw IllegalArgumentException("Выбери ONNX-файл silero_vad.int8.onnx")
                }
                copyUriToFile(uri, vadFile) { candidate ->
                    BazModelInstallValidation.isVadReady(candidate)
                }
                runOnUiThread {
                    refreshFiles()
                    statusText.text = "Silero VAD готов. Можно начинать говорить."
                }
            } catch (e: Exception) {
                runOnUiThread {
                    statusText.text = "Ошибка VAD-файла: ${e.message ?: e.javaClass.simpleName}"
                    refreshFiles()
                }
            }
        }
    }

    private fun queryDisplayName(uri: Uri): String? {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index >= 0) return cursor.getString(index)
            }
        }
        return null
    }

    private fun copyUriToFile(uri: Uri, target: File, validate: (File) -> Boolean) {
        val input = contentResolver.openInputStream(uri)
            ?: throw IllegalStateException("Android не смог открыть выбранный файл")
        BazModelFileInstaller.install(
            input = input,
            target = target,
            maxBytes = BazModelInstallValidation.VAD_MAX_BYTES,
            validationError = "Размер Silero VAD не соответствует допустимому диапазону 50 КБ–2 МБ.",
            validate = validate
        )
    }

    private fun refreshFiles() {
        val modelOk = BazModelInstallValidation.isModelReady(modelFile)
        val tokensOk = BazModelInstallValidation.isTokensReady(tokensFile)
        val vadOk = BazModelInstallValidation.isVadReady(vadFile)
        filesText.text = "GigaAM-v4: ${if (modelOk) "готова" else "не найдена — сначала выбери её на экране Stage 2"}\n" +
            "Tokens: ${if (tokensOk) "готовы" else "не найдены — выбери их на экране Stage 2"}\n" +
            "Silero VAD: ${if (vadOk) "готов" else "нужно выбрать файл"}"
        vadButton.isEnabled = !isListening
        listenButton.isEnabled = !isListening && !isProcessing && modelOk && tokensOk && vadOk
    }

    private fun toggleListening() {
        if (isListening) {
            stopListeningByUser()
            return
        }
        if (isProcessing) {
            statusText.text = "Предыдущая фраза ещё обрабатывается. Подожди завершения."
            return
        }
        if (captureThread?.isAlive == true) {
            statusText.text = "Завершаю предыдущую обработку. Подожди пару секунд."
            return
        }
        if (!BazModelInstallValidation.isModelReady(modelFile) ||
            !BazModelInstallValidation.isTokensReady(tokensFile)) {
            statusText.text = "Сначала открой экран Stage 2 и выбери корректные модель GigaAM-v4 и tokens.txt."
            return
        }
        if (!BazModelInstallValidation.isVadReady(vadFile)) {
            statusText.text = "Сначала выбери корректный silero_vad.int8.onnx."
            return
        }
        val stage1Running = getSharedPreferences(MicTestService.PREFS_NAME, MODE_PRIVATE)
            .getBoolean(MicTestService.PREF_RUNNING, false)
        if (stage1Running) {
            AlertDialog.Builder(this)
                .setTitle("Останови Stage 1")
                .setMessage("Диагностический микрофонный сервис ещё работает. Останови его через уведомление BAZ и повтори запуск Voice Loop.")
                .setPositiveButton("Понятно", null)
                .show()
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            pendingStartAfterPermission = true
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQUEST_MIC)
            return
        }
        startListening()
    }


    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_MIC) {
            val granted = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
            val start = pendingStartAfterPermission && granted
            pendingStartAfterPermission = false
            if (start) startListening() else statusText.text = "Нужно разрешение на микрофон."
        }
    }

    private fun startListening() {
        if (isProcessing || isFinishing || isDestroyed) return
        if (!BazModelInstallValidation.isModelReady(modelFile) ||
            !BazModelInstallValidation.isTokensReady(tokensFile) ||
            !BazModelInstallValidation.isVadReady(vadFile)
        ) {
            isListening = false
            statusText.text = "Файлы GigaAM, tokens.txt или Silero VAD отсутствуют либо имеют неверный размер."
            refreshFiles()
            return
        }
        val requestId = requestGeneration.incrementAndGet()
        cancelActiveAiCall()
        if (::cancelAiButton.isInitialized) cancelAiButton.visibility = View.GONE
        speechOutput.stop()
        isListening = true
        assistantOrb?.setInputLevel(0f)
        assistantOrb?.setState(BazOrbState.LISTENING)
        listenButton.text = "ОСТАНОВИТЬ ПРОСЛУШИВАНИЕ"
        listenButton.isEnabled = true
        vadButton.isEnabled = false
        statusText.text = "Слушаю… произнеси одну команду и сделай паузу примерно полсекунды."
        transcriptText.text = "Слушаю микрофон…"
        interpretationText.text = "Жду конец фразы по Silero VAD."
        captureThread = Thread({ captureWithVadAndRecognize(requestId) }, "BAZ-Stage4-VoiceLoop").apply {
            isDaemon = true
            start()
        }
    }

    private fun stopListeningByUser() {
        isListening = false
        assistantOrb?.setState(BazOrbState.PROCESSING)
        statusText.text = "Останавливаю прослушивание…"
        try { audioRecord?.stop() } catch (_: Exception) { }
        listenButton.isEnabled = false
    }

    private fun captureWithVadAndRecognize(requestId: Long) {
        var vad: Vad? = null
        var recorder: AudioRecord? = null
        var speechSamples: FloatArray? = null
        var captureError: String? = null
        var sawSpeech = false
        val captureStart = SystemClock.elapsedRealtime()
        try {
            val vadConfig = VadModelConfig(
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
            vad = Vad(config = vadConfig)

            val minBuffer = AudioRecord.getMinBufferSize(
                SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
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
            if (isFinishing || isDestroyed || !isListening || requestId != requestGeneration.get()) return
            localRecorder.startRecording()

            val shortBuffer = ShortArray(VAD_WINDOW)
            val floatWindow = FloatArray(VAD_WINDOW)
            var filled = 0
            var absoluteLevelSum = 0f
            var lastLevelUpdate = 0L
            while (isListening && requestId == requestGeneration.get() && SystemClock.elapsedRealtime() - captureStart < MAX_LISTEN_SECONDS * 1000L) {
                val count = localRecorder.read(shortBuffer, 0, shortBuffer.size, AudioRecord.READ_BLOCKING)
                if (count < 0) {
                    if (!isListening) break
                    throw IllegalStateException("AudioRecord.read вернул код $count")
                }
                if (count == 0) continue
                for (i in 0 until count) {
                    val sample = shortBuffer[i] / 32768.0F
                    floatWindow[filled++] = sample
                    absoluteLevelSum += abs(sample)
                    if (filled == VAD_WINDOW) {
                        val window = floatWindow.copyOf()
                        vad.acceptWaveform(window)
                        val now = SystemClock.elapsedRealtime()
                        if (now - lastLevelUpdate >= 96L) {
                            val level = (absoluteLevelSum / VAD_WINDOW * 4.2f).coerceIn(0f, 1f)
                            runOnUiThread {
                                if (!isFinishing && !isDestroyed && isListening && requestId == requestGeneration.get()) assistantOrb?.setInputLevel(level)
                            }
                            lastLevelUpdate = now
                        }
                        absoluteLevelSum = 0f
                        filled = 0
                        if (vad.isSpeechDetected() && !sawSpeech) {
                            sawSpeech = true
                            runOnUiThread { if (!isFinishing && !isDestroyed && requestId == requestGeneration.get()) statusText.text = "Речь обнаружена. Жду конец фразы…" }
                        }
                        if (!vad.empty()) {
                            val segment = vad.front()
                            vad.pop()
                            if (segment.samples.isNotEmpty()) {
                                speechSamples = segment.samples
                                PerfMonitor.begin("local"); PerfMonitor.mark("speech_end"); PerfMonitor.mark("vad_segment")
                                isListening = false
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
        } catch (e: Exception) {
            captureError = e.message ?: e.javaClass.simpleName
        } finally {
            if (requestId == requestGeneration.get()) isListening = false
            try { if (recorder?.recordingState == AudioRecord.RECORDSTATE_RECORDING) recorder?.stop() } catch (_: Exception) { }
            try { recorder?.release() } catch (_: Exception) { }
            if (audioRecord === recorder) audioRecord = null
            try { vad?.release() } catch (_: Exception) { }
        }

        if (isFinishing || isDestroyed || requestId != requestGeneration.get()) return
        runOnUiThread { if (!isFinishing && !isDestroyed && requestId == requestGeneration.get()) assistantOrb?.setInputLevel(0f) }
        val samples = speechSamples
        if (captureError != null) {
            runOnUiThread {
                if (isFinishing || isDestroyed || requestId != requestGeneration.get()) return@runOnUiThread
                assistantOrb?.setState(BazOrbState.IDLE)
                statusText.text = "Ошибка микрофона/VAD: $captureError"
                listenButton.text = "НАЧАТЬ ГОВОРИТЬ"
                refreshFiles()
            }
            return
        }
        if (samples == null || samples.size < SAMPLE_RATE / 5) {
            runOnUiThread {
                if (isFinishing || isDestroyed || requestId != requestGeneration.get()) return@runOnUiThread
                assistantOrb?.setState(BazOrbState.IDLE)
                statusText.text = if (sawSpeech) "Не удалось завершить фразу. Попробуй сказать короче и сделать паузу." else "Речь не обнаружена. Нажми кнопку и произнеси команду ещё раз."
                listenButton.text = "НАЧАТЬ ГОВОРИТЬ"
                refreshFiles()
            }
            return
        }
        if (!beginProcessing(requestId)) return
        runOnUiThread { if (!isFinishing && !isDestroyed && requestId == requestGeneration.get()) refreshFiles() }
        recognizeAndInterpret(samples, requestId)
    }

    private fun recognizeAndInterpret(samples: FloatArray, requestId: Long) {
        try {
            if (isFinishing || isDestroyed || requestId != requestGeneration.get()) {
                finishProcessing(requestId)
                return
            }
            runOnUiThread {
                if (!isFinishing && !isDestroyed && requestId == requestGeneration.get()) {
                    assistantOrb?.setState(BazOrbState.PROCESSING)
                    statusText.text = "Распознаю фразу локально на GigaAM-v4…"
                }
            }

            var initMs = 0L
            var current = recognizer
            if (current == null) {
                val startInit = SystemClock.elapsedRealtime()
                val modelConfig = OfflineModelConfig(
                    nemo = OfflineNemoEncDecCtcModelConfig(model = modelFile.absolutePath),
                    tokens = tokensFile.absolutePath,
                    numThreads = 3,
                    debug = false,
                    provider = "cpu",
                    modelType = "nemo_ctc"
                )
                current = OfflineRecognizer(
                    config = OfflineRecognizerConfig(
                        featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = FEATURE_DIM),
                        modelConfig = modelConfig
                    )
                )
                recognizer = current
                initMs = SystemClock.elapsedRealtime() - startInit
            }

            val duration = samples.size.toDouble() / SAMPLE_RATE
            val startNanos = SystemClock.elapsedRealtimeNanos()
            val stream = current.createStream()
            val result: String
            val decodeMs: Double
            try {
                stream.acceptWaveform(samples, sampleRate = SAMPLE_RATE)
                current.decode(stream)
                result = current.getResult(stream).text.trim()
                decodeMs = (SystemClock.elapsedRealtimeNanos() - startNanos) / 1_000_000.0
                PerfMonitor.mark("asr_done")
            } finally {
                stream.release()
            }

            if (isFinishing || isDestroyed || requestId != requestGeneration.get()) {
                finishProcessing(requestId)
                return
            }
            if (returnTranscriptOnly) {
                finishProcessing(requestId)
                runOnUiThread {
                    if (isFinishing || isDestroyed || requestId != requestGeneration.get()) return@runOnUiThread
                    if (result.isNotBlank()) {
                        setResult(RESULT_OK, Intent().putExtra(EXTRA_RECOGNIZED_TEXT, result))
                    } else {
                        setResult(RESULT_CANCELED)
                    }
                    finish()
                }
                return
            }

            if (isFinishing || isDestroyed || requestId != requestGeneration.get()) {
                finishProcessing(requestId)
                return
            }
            val commandOutcome = commandEngine.execute(result)
            if (isFinishing || isDestroyed || requestId != requestGeneration.get()) {
                finishProcessing(requestId)
                return
            }
            PerfMonitor.mark("intent_done")
            if (commandOutcome.handled) PerfMonitor.mark("action_done")

            runOnUiThread {
                if (isFinishing || isDestroyed || requestId != requestGeneration.get()) {
                    finishProcessing(requestId)
                    return@runOnUiThread
                }
                transcriptText.text = if (result.isBlank()) "(пустой результат)" else result
                statusText.text = "Готово · Stage 6 · ${speechOutput.engineLabel}\n" +
                    "Длина фразы: ${"%.2f".format(Locale.US, duration)} с\n" +
                    "Загрузка ASR: ${initMs} мс\n" +
                    "Распознавание: ${"%.0f".format(Locale.US, decodeMs)} мс\n" +
                    "RTF ASR: ${if (duration > 0) "%.3f".format(Locale.US, decodeMs / 1000.0 / duration) else "—"}\n" +
                    "Аудиофайл не создавался."
                listenButton.text = "НАЧАТЬ ГОВОРИТЬ"
                refreshFiles()
                if (commandOutcome.handled) {
                    interpretationText.text = commandOutcome.displayText
                    lastSpeechText = commandOutcome.speechText
                    speechOutput.speak(commandOutcome.speechText)
                    finishProcessing(requestId)
                } else {
                    interpretationText.text = "Локальная команда не найдена. Передаю запрос разговорному ИИ…"
                    requestAiAnswer(result, requestId)
                }
            }
        } catch (error: Exception) {
            finishProcessing(requestId)
            runOnUiThread {
                if (!isFinishing && !isDestroyed && requestId == requestGeneration.get()) {
                    statusText.text = "Ошибка ASR: ${error.message ?: error.javaClass.simpleName}"
                    listenButton.text = "НАЧАТЬ ГОВОРИТЬ"
                    refreshFiles()
                }
            }
        }
    }

    private fun requestAiAnswer(userText: String, requestId: Long) {
        if (isFinishing || isDestroyed || requestId != requestGeneration.get()) {
            finishProcessing(requestId)
            return
        }
        cancelActiveAiCall()
        if (!::cancelAiButton.isInitialized) {
            finishProcessing(requestId)
            return
        }

        if (AiPrivacy.looksSensitive(userText)) {
            cancelAiButton.visibility = View.GONE
            val message = "Похоже, в запросе есть пароль, ключ, платёжные или медицинские данные. Я не отправил его в облако. Удали личные сведения и повтори вопрос."
            interpretationText.text = message
            lastSpeechText = message
            speechOutput.speak(message)
            statusText.text = "Запрос остановлен локальным фильтром приватности."
            finishProcessing(requestId)
            return
        }

        if (!AiPrivacy.isCloudTextAllowed(this)) {
            cancelAiButton.visibility = View.GONE
            val message = "Облачный ИИ отключён настройкой приватности. Открой настройки ИИ и отдельно разреши отправку текста несекретных вопросов."
            interpretationText.text = message
            lastSpeechText = message
            speechOutput.speak(message)
            statusText.text = "Передача текста в облако не разрешена."
            finishProcessing(requestId)
            return
        }

        val selection = AiProviderSettings.selection(this)
        val provider = selection.provider
        val credentials = try {
            aiCredentialStore.read(provider)
        } catch (_: Exception) {
            null
        }
        if (credentials == null) {
            cancelAiButton.visibility = View.GONE
            val message = "Для разговорного режима добавь API-ключ ${provider.displayName} в настройках ИИ. Локальные команды работают без него."
            interpretationText.text = message
            lastSpeechText = message
            speechOutput.speak(message)
            statusText.text = "Нет учётных данных ${provider.displayName}. Открой настройки ИИ."
            finishProcessing(requestId)
            return
        }

        val quota = OpenRouterQuota.reserve(this)
        if (!quota.allowed) {
            cancelAiButton.visibility = View.GONE
            val message = quota.message
            interpretationText.text = message
            lastSpeechText = message
            speechOutput.speak(message)
            statusText.text = quota.message
            finishProcessing(requestId)
            return
        }

        val answer = StringBuilder()
        var groundingSources: List<AiGroundingSource> = emptyList()
        var groundingQueries: List<String> = emptyList()
        val requestFinished = AtomicBoolean(false)
        val historySnapshot = aiHistory.takeLast(12).toList()
        cancelAiButton.visibility = View.VISIBLE
        interpretationText.text = "BAZ подключается к ${provider.displayName}…"
        statusText.text = "Запрос отправлен · ${quota.usedToday} запросов сегодня, дневной лимит BAZ отключён. Автоматических повторов и переключения провайдера нет."

        PerfMonitor.setRoute("cloud")
        PerfMonitor.mark("ai_request")
        val call = try {
            aiProviderClient.stream(
                provider = provider,
                model = selection.model,
                credentials = credentials,
                history = historySnapshot,
                userMessage = userText,
                listener = object : AiProviderStreamListener {
                    private var firstToken = true
                    override fun onDelta(text: String) {
                        if (isFinishing || isDestroyed || requestId != requestGeneration.get()) return
                        if (firstToken) { firstToken = false; PerfMonitor.mark("ai_first_token") }
                        answer.append(text)
                        val partial = answer.toString()
                        runOnUiThread {
                            if (!isFinishing && !isDestroyed && requestId == requestGeneration.get()) {
                                interpretationText.text = partial
                            }
                        }
                    }

                    override fun onGrounding(
                        sources: List<AiGroundingSource>,
                        searchQueries: List<String>,
                        searchSuggestionsHtml: String?
                    ) {
                        if (isFinishing || isDestroyed || requestId != requestGeneration.get()) return
                        groundingSources = sources
                        groundingQueries = searchQueries
                    }

                    override fun onComplete() {
                        if (!requestFinished.compareAndSet(false, true)) return
                        clearActiveAiCall(requestId)
                        finishProcessing(requestId)
                        val fullAnswer = answer.toString().trim()
                        val displayAnswer = AiGroundingFormatter.appendToAnswerPlainText(
                            fullAnswer, groundingSources, groundingQueries
                        )
                        runOnUiThread {
                            if (requestId != requestGeneration.get()) return@runOnUiThread
                            cancelAiButton.visibility = View.GONE
                            if (isFinishing || isDestroyed) return@runOnUiThread
                            if (fullAnswer.isBlank()) {
                                val message = "ИИ вернул пустой ответ. Попробуй сформулировать вопрос иначе."
                                interpretationText.text = message
                                lastSpeechText = message
                                speechOutput.speak(message)
                                return@runOnUiThread
                            }
                            aiHistory += AiChatMessage("user", userText)
                            aiHistory += AiChatMessage("assistant", fullAnswer)
                            while (aiHistory.size > 12) aiHistory.removeAt(0)
                            interpretationText.text = displayAnswer
                            lastSpeechText = fullAnswer
                            speechOutput.speak(fullAnswer)
                            statusText.text = "Ответ получен через ${provider.displayName} · ${OpenRouterQuota.status(this@VoiceLoopActivity)}"
                        }
                    }

                    override fun onError(message: String) {
                        if (!requestFinished.compareAndSet(false, true)) return
                        clearActiveAiCall(requestId)
                        finishProcessing(requestId)
                        runOnUiThread {
                            if (requestId != requestGeneration.get()) return@runOnUiThread
                            cancelAiButton.visibility = View.GONE
                            if (isFinishing || isDestroyed) return@runOnUiThread
                            val fallback = "Сейчас не удалось получить ответ от облачного ИИ. Проверь интернет, API-ключ и лимит. Локальные команды продолжают работать."
                            interpretationText.text = "$message\n\n$fallback"
                            lastSpeechText = fallback
                            speechOutput.speak(fallback)
                            statusText.text = "${provider.displayName} недоступен. Автоматический повтор и переключение не выполнялись."
                        }
                    }
                }
            )
        } catch (error: Exception) {
            if (requestFinished.compareAndSet(false, true)) finishProcessing(requestId)
            cancelAiButton.visibility = View.GONE
            val message = error.message ?: "Не удалось запустить запрос к ${provider.displayName}."
            interpretationText.text = message
            lastSpeechText = message
            speechOutput.speak(message)
            statusText.text = "Ошибка запроса ${provider.displayName}."
            return
        }
        if (!requestFinished.get()) assignActiveAiCall(requestId, call)
    }

    private fun cancelAiRequest() {
        val owner = processingOwner.get()
        requestGeneration.incrementAndGet()
        cancelActiveAiCall()
        if (owner != 0L) finishProcessing(owner)
        if (::cancelAiButton.isInitialized) cancelAiButton.visibility = View.GONE
        speechOutput.stop()
        statusText.text = "Запрос к ИИ отменён."
        interpretationText.text = "Запрос отменён."
        refreshFiles()
    }
    override fun onPause() {
        // Stop capture/cloud work on backgrounding, but do not release an in-flight
        // native ASR slot until the decoder has actually returned.
        val owner = processingOwner.get()
        val cloudWasActive = synchronized(aiCallLock) { activeAiCall != null }
        if (isListening || owner != 0L) {
            requestGeneration.incrementAndGet()
            isListening = false
            try { audioRecord?.stop() } catch (_: Exception) { }
            if (cloudWasActive && owner != 0L) {
                cancelActiveAiCall()
                finishProcessing(owner)
            } else if (owner == 0L) {
                cancelActiveAiCall()
            }
            speechOutput.stop()
            if (!isFinishing && !isDestroyed) {
                statusText.text = "Обработка остановлена: экран помощника скрыт."
                if (::cancelAiButton.isInitialized) cancelAiButton.visibility = View.GONE
                if (::listenButton.isInitialized) {
                    listenButton.text = "НАЧАТЬ ГОВОРИТЬ"
                    listenButton.isEnabled = true
                }
                if (::vadButton.isInitialized) vadButton.isEnabled = true
                assistantOrb?.setState(BazOrbState.IDLE)
                refreshFiles()
            }
        }
        speechOutput.stop()
        super.onPause()
    }

    override fun onDestroy() {
        val owner = processingOwner.get()
        val cloudWasActive = synchronized(aiCallLock) { activeAiCall != null }
        requestGeneration.incrementAndGet()
        isListening = false
        cancelActiveAiCall()
        if (cloudWasActive && owner != 0L) finishProcessing(owner)
        try { audioRecord?.stop() } catch (_: Exception) { }
        val runningCapture = captureThread
        Thread({
            try { runningCapture?.join() } catch (_: InterruptedException) { Thread.currentThread().interrupt() }
            releaseRecognizer()
        }, "BAZ-Stage4-Cleanup").apply { isDaemon = true; start() }
        commandEngine.shutdown()
        speechOutput.onSpeakingChanged = null
        speechOutput.onUtteranceRequested = null
        speechOutput.onUtteranceStarted = null
        aiProviderClient.shutdown()
        worker.shutdown()
        speechOutput.shutdown()

        super.onDestroy()
    }

    private fun releaseRecognizer() {
        try { recognizer?.release() } catch (_: Exception) { }
        recognizer = null
    }

    private fun makeButton(label: String, onClick: () -> Unit): Button = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 13f
        minHeight = dp(50)
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun makeText(value: String, size: Float, color: Int, bold: Boolean, top: Int = 0): TextView = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(color)
        if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
        setLineSpacing(dp(3).toFloat(), 1f)
        layoutParams = topParams(top)
    }

    private fun topParams(top: Int): LinearLayout.LayoutParams = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
    ).apply { topMargin = dp(top) }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
