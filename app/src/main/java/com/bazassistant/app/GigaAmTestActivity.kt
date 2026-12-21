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
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import com.bazassistant.app.ui.BazModelInstallValidation
import com.bazassistant.app.ui.BazModelFileInstaller

/**
 * Stage 2 proof-of-concept: one-shot offline transcription with GigaAM-v4 CTC E2E.
 * Audio is captured and kept in RAM only; it is never written to disk or uploaded.
 */
class GigaAmTestActivity : Activity() {
    private val palette: BazPalette by lazy { BazAppearance.palette(this) }
    companion object {
        private const val SAMPLE_RATE = 16_000
        private const val FEATURE_DIM = 64
        private const val MAX_RECORD_SECONDS = 20
        private const val PICK_MODEL = 8201
        private const val PICK_TOKENS = 8202
        private const val REQUEST_MICROPHONE = 8203
    }

    private val worker = Executors.newSingleThreadExecutor()
    private val modelFile: File by lazy {
        File(filesDir, "models/gigaam-v4/model.int8.onnx")
    }
    private val tokensFile: File by lazy {
        File(filesDir, "models/gigaam-v4/tokens.txt")
    }

    private lateinit var statusText: TextView
    private lateinit var filesText: TextView
    private lateinit var resultText: TextView
    private lateinit var recordButton: Button
    private lateinit var recognizeButton: Button

    @Volatile private var isRecording = false
    @Volatile private var isRecognizing = false
    @Volatile private var isInstallingFiles = false
    @Volatile private var audioRecord: AudioRecord? = null
    @Volatile private var recordedSamples: FloatArray? = null
    private val recognitionGeneration = AtomicLong(0L)
    private var recognizer: OfflineRecognizer? = null
    private var pendingStartAfterPermission = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        BazAppearance.applySystemBars(this)
        title = "GigaAM-v4 · тест ASR"
        buildScreen()
        refreshFilesStatus()
    }

    private fun buildScreen() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(22), dp(20), dp(28))
            setBackgroundColor(palette.background)
        }

        root.addView(makeText("BAZ · STAGE 2", 13f, palette.accent, true))
        root.addView(makeText("Тест GigaAM-v4", 27f, palette.primary, true, 6))
        root.addView(makeText(
            "Офлайн-распознавание одной фразы на телефоне. Модель и словарь копируются в приватную папку BAZ. " +
                "Микрофонный звук остаётся только в оперативной памяти и не сохраняется.",
            14f, palette.muted, false, 10
        ))

        filesText = makeText("Проверка файлов модели…", 13f, palette.primary, false, 14)
        root.addView(filesText)
        root.addView(makeButton("ВЫБРАТЬ model.int8.onnx") { chooseFile(PICK_MODEL) }.withTopMargin(12))
        root.addView(makeButton("ВЫБРАТЬ tokens.txt") { chooseFile(PICK_TOKENS) }.withTopMargin(8))

        statusText = makeText("Сначала выбери оба файла модели.", 14f, palette.accent, true, 18)
        root.addView(statusText)

        recordButton = makeButton("НАЧАТЬ ЗАПИСЬ ФРАЗЫ") { toggleRecording() }
        root.addView(recordButton.withTopMargin(12))

        recognizeButton = makeButton("РАСПОЗНАТЬ ЗАПИСЬ") { recognizeRecording() }
        recognizeButton.isEnabled = false
        root.addView(recognizeButton.withTopMargin(8))

        root.addView(makeButton("ОЧИСТИТЬ РЕЗУЛЬТАТ") {
            recognitionGeneration.incrementAndGet()
            recordedSamples = null
            resultText.text = "Результат появится здесь."
            statusText.text = "Запись очищена из оперативной памяти."
            refreshButtons()
        }.withTopMargin(8))

        resultText = makeText("Результат появится здесь.", 17f, palette.primary, true, 18)
        root.addView(resultText)

        root.addView(makeText(
            "Параметры теста: 16 кГц · mono · PCM 16-bit · NeMo CTC · 64 mel-признака · CPU · 3 потока. " +
                "Максимальная длина одной записи — 20 секунд.",
            12f, palette.muted, false, 18
        ))

        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun chooseFile(requestCode: Int) {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = if (requestCode == PICK_TOKENS) "text/plain" else "*/*"
        }
        startActivityForResult(intent, requestCode)
    }

    @Deprecated("Uses ACTION_OPEN_DOCUMENT for broad Android compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        if (isFinishing || isDestroyed) return
        val uri = data?.data ?: return
        val target = when (requestCode) {
            PICK_MODEL -> modelFile
            PICK_TOKENS -> tokensFile
            else -> return
        }
        recognitionGeneration.incrementAndGet()
        isInstallingFiles = true

        statusText.text = "Копирую файл в приватную папку BAZ…"
        recordButton.isEnabled = false
        recognizeButton.isEnabled = false

        try {
            worker.execute {
                try {
                    val displayName = queryDisplayName(uri).orEmpty()
                if (requestCode == PICK_MODEL && displayName.isNotBlank() &&
                    !displayName.endsWith(".onnx", ignoreCase = true)) {
                    throw IllegalArgumentException("Выбран не ONNX-файл: $displayName")
                }
                if (requestCode == PICK_TOKENS && displayName.isNotBlank() &&
                    !displayName.endsWith(".txt", ignoreCase = true)) {
                    throw IllegalArgumentException("Выбери именно tokens.txt")
                }

                copyUriToFile(uri, target) { candidate ->
                    when (requestCode) {
                        PICK_MODEL -> BazModelInstallValidation.isModelReady(candidate)
                        PICK_TOKENS -> BazModelInstallValidation.isTokensReady(candidate)
                        else -> false
                    }
                }

                    releaseRecognizer()
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        refreshFilesStatus()
                        statusText.text = "Файл скопирован."
                    }
                } catch (e: Exception) {
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        statusText.text = "Не удалось скопировать: ${e.message ?: e.javaClass.simpleName}"
                        refreshButtons()
                    }
                } finally {
                    isInstallingFiles = false
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed) refreshButtons()
                    }
                }
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            isInstallingFiles = false
            statusText.text = "Экран тестирования уже закрывается."
            refreshButtons()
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
        val isModel = target.name == BazModelInstallValidation.MODEL_NAME
        BazModelFileInstaller.install(
            input = input,
            target = target,
            maxBytes = if (isModel) BazModelInstallValidation.MODEL_MAX_BYTES
                else BazModelInstallValidation.TOKENS_MAX_BYTES,
            validationError = if (isModel) {
                "Размер model.int8.onnx должен быть от 100 МБ до 2 ГБ."
            } else {
                "Размер tokens.txt должен быть от 100 байт до 20 МБ."
            },
            validate = validate
        )
    }

    private fun refreshFilesStatus() {
        val modelReady = BazModelInstallValidation.isModelReady(modelFile)
        val tokensReady = BazModelInstallValidation.isTokensReady(tokensFile)
        filesText.text = buildString {
            append("Модель: ")
            append(if (modelReady) "готова (${modelFile.length() / 1_000_000} МБ)" else "не выбрана")
            append("\nСловарь: ")
            append(if (tokensReady) "готов (${tokensFile.length()} байт)" else "не выбран")
        }
        refreshButtons()
    }

    private fun refreshButtons() {
        val busy = isRecording || isRecognizing || isInstallingFiles
        recordButton.isEnabled = !busy
        recognizeButton.isEnabled = recordedSamples?.isNotEmpty() == true &&
            BazModelInstallValidation.isModelReady(modelFile) &&
            BazModelInstallValidation.isTokensReady(tokensFile) && !busy
    }

    private fun toggleRecording() {
        if (isRecording) {
            stopRecording()
            return
        }

        val stage1Running = getSharedPreferences(MicTestService.PREFS_NAME, MODE_PRIVATE)
            .getBoolean(MicTestService.PREF_RUNNING, false)
        if (stage1Running) {
            AlertDialog.Builder(this)
                .setTitle("Сначала останови Stage 1")
                .setMessage("Сейчас работает диагностический микрофонный сервис BAZ. Останови его на главном экране или через постоянное уведомление, затем начни запись ASR.")
                .setPositiveButton("Понятно", null)
                .show()
            return
        }

        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            pendingStartAfterPermission = true
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQUEST_MICROPHONE)
            return
        }
        beginRecording()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_MICROPHONE) {
            val granted = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
            val shouldStart = pendingStartAfterPermission && granted
            pendingStartAfterPermission = false
            if (shouldStart) beginRecording()
            else statusText.text = "Для ASR-теста необходимо разрешение на микрофон."
        }
    }

    private fun beginRecording() {
        if (!BazModelInstallValidation.isModelReady(modelFile) ||
            !BazModelInstallValidation.isTokensReady(tokensFile)) {
            statusText.text = "Сначала выбери корректные model.int8.onnx и tokens.txt."
            return
        }

        val minBuffer = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuffer <= 0) {
            statusText.text = "AudioRecord не смог определить размер буфера: $minBuffer"
            return
        }

        val recorder = try {
            AudioRecord(
                MediaRecorder.AudioSource.MIC,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuffer * 2, SAMPLE_RATE * 2)
            )
        } catch (e: Exception) {
            statusText.text = "Не удалось открыть микрофон: ${e.message ?: e.javaClass.simpleName}"
            return
        }

        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            statusText.text = "AudioRecord не инициализировался."
            return
        }

        recognitionGeneration.incrementAndGet()
        recordedSamples = null
        val sampleBuffer = FloatArray(SAMPLE_RATE * MAX_RECORD_SECONDS)
        isRecording = true
        audioRecord = recorder
        recordButton.text = "ОСТАНОВИТЬ ЗАПИСЬ"
        recognizeButton.isEnabled = false
        statusText.text = "Запись идёт. Произнеси одну фразу и нажми «Остановить запись»."

        Thread({
            var sampleCount = 0
            var captureError: String? = null
            val shortBuffer = ShortArray(1024)
            val startedAt = SystemClock.elapsedRealtime()
            try {
                recorder.startRecording()
                while (isRecording && sampleCount < sampleBuffer.size) {
                    val count = recorder.read(shortBuffer, 0, shortBuffer.size, AudioRecord.READ_BLOCKING)
                    if (count > 0) {
                        for (i in 0 until count) {
                            if (sampleCount < sampleBuffer.size) {
                                sampleBuffer[sampleCount++] = shortBuffer[i] / 32768.0f
                            }
                        }
                    } else if (count < 0 && isRecording) {
                        throw IllegalStateException("AudioRecord.read вернул код $count")
                    }
                }
            } catch (e: Exception) {
                captureError = e.message ?: e.javaClass.simpleName
            } finally {
                isRecording = false
                try {
                    if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) recorder.stop()
                } catch (_: Exception) {
                }
                recorder.release()
                if (audioRecord === recorder) audioRecord = null
                recordedSamples = if (!isFinishing && !isDestroyed && sampleCount > 0) {
                    sampleBuffer.copyOf(sampleCount)
                } else {
                    null
                }
                val durationSeconds = sampleCount.toDouble() / SAMPLE_RATE
                val hitLimit = sampleCount >= sampleBuffer.size
                val wallCaptureMs = SystemClock.elapsedRealtime() - startedAt
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    recordButton.text = "НАЧАТЬ ЗАПИСЬ ФРАЗЫ"
                    statusText.text = when {
                        captureError != null -> "Ошибка записи: $captureError"
                        sampleCount == 0 -> "Аудиоданные не получены. Попробуй ещё раз."
                        hitLimit -> "Запись достигла лимита $MAX_RECORD_SECONDS секунд. Готово: ${"%.1f".format(durationSeconds)} с."
                        else -> "Запись готова: ${"%.1f".format(durationSeconds)} с. (захват: ${wallCaptureMs} мс)."
                    }
                    refreshButtons()
                }
            }
        }, "BAZ-GigaAM-Capture").apply {
            isDaemon = true
            start()
        }
    }

    private fun stopRecording() {
        isRecording = false
        recordButton.isEnabled = false
        statusText.text = "Останавливаю запись…"
        try {
            audioRecord?.stop()
        } catch (_: Exception) {
        }
    }

    private fun recognizeRecording() {
        if (isRecognizing || isInstallingFiles || isRecording) return
        val samples = recordedSamples?.copyOf()
        if (samples == null || samples.isEmpty()) {
            statusText.text = "Сначала запиши фразу."
            return
        }
        if (!BazModelInstallValidation.isModelReady(modelFile) ||
            !BazModelInstallValidation.isTokensReady(tokensFile)) {
            statusText.text = "Модель или tokens.txt отсутствуют либо имеют неверный размер. Выбери корректные файлы ещё раз."
            return
        }

        val requestId = recognitionGeneration.incrementAndGet()
        isRecognizing = true
        refreshButtons()
        statusText.text = "Загружаю GigaAM-v4 и распознаю фразу на CPU…"

        try {
            worker.execute {
                var stream: com.k2fsa.sherpa.onnx.OfflineStream? = null
                try {
                    if (requestId != recognitionGeneration.get() || isFinishing || isDestroyed) {
                        return@execute
                    }

                    var initMs = 0L
                    var currentRecognizer = recognizer
                    if (currentRecognizer == null) {
                        val initStart = SystemClock.elapsedRealtime()
                        val modelConfig = OfflineModelConfig(
                            nemo = OfflineNemoEncDecCtcModelConfig(model = modelFile.absolutePath),
                            tokens = tokensFile.absolutePath,
                            numThreads = 3,
                            debug = false,
                            provider = "cpu",
                            modelType = "nemo_ctc"
                        )
                        val config = OfflineRecognizerConfig(
                            featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = FEATURE_DIM),
                            modelConfig = modelConfig
                        )
                        val created = OfflineRecognizer(config = config)
                        if (requestId != recognitionGeneration.get() || isFinishing || isDestroyed) {
                            created.release()
                            return@execute
                        }
                        recognizer = created
                        currentRecognizer = created
                        initMs = SystemClock.elapsedRealtime() - initStart
                    }

                    val activeRecognizer = currentRecognizer ?: return@execute
                    if (requestId != recognitionGeneration.get() || isFinishing || isDestroyed) {
                        return@execute
                    }

                    val audioDuration = samples.size.toDouble() / SAMPLE_RATE
                    val decodeStart = SystemClock.elapsedRealtimeNanos()
                    val activeStream = activeRecognizer.createStream()
                    stream = activeStream
                    activeStream.acceptWaveform(samples, sampleRate = SAMPLE_RATE)
                    activeRecognizer.decode(activeStream)
                    if (requestId != recognitionGeneration.get() || isFinishing || isDestroyed) {
                        return@execute
                    }

                    val transcript = activeRecognizer.getResult(activeStream).text.trim()
                    val decodeMs = (SystemClock.elapsedRealtimeNanos() - decodeStart) / 1_000_000.0
                    val rtf = if (audioDuration > 0.0) (decodeMs / 1000.0) / audioDuration else 0.0

                    runOnUiThread {
                        if (isFinishing || isDestroyed || requestId != recognitionGeneration.get()) {
                            return@runOnUiThread
                        }
                        resultText.text = if (transcript.isBlank()) "(пустой результат)" else transcript
                        statusText.text = buildString {
                            append("Готово · GigaAM-v4 CTC E2E INT8\n")
                            append("Загрузка модели: ${initMs} мс\n")
                            append("Распознавание: ${"%.0f".format(decodeMs)} мс\n")
                            append("Длина аудио: ${"%.2f".format(audioDuration)} с\n")
                            append("RTF: ${"%.3f".format(rtf)}")
                        }
                    }
                } catch (e: Exception) {
                    runOnUiThread {
                        if (isFinishing || isDestroyed || requestId != recognitionGeneration.get()) {
                            return@runOnUiThread
                        }
                        statusText.text = "Ошибка GigaAM/sherpa-onnx: ${e.message ?: e.javaClass.simpleName}"
                    }
                } finally {
                    try {
                        stream?.release()
                    } catch (_: Exception) {
                    }
                    isRecognizing = false
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed) refreshButtons()
                    }
                }
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            isRecognizing = false
            statusText.text = "Обработчик распознавания уже остановлен."
            refreshButtons()
        }
    }

    private fun releaseRecognizer() {
        try {
            recognizer?.release()
        } catch (_: Exception) {
        }
        recognizer = null
    }

    override fun onDestroy() {
        recognitionGeneration.incrementAndGet()
        isRecording = false
        isRecognizing = false
        isInstallingFiles = false
        recordedSamples = null
        try {
            audioRecord?.stop()
        } catch (_: Exception) {
        }
        audioRecord = null
        runCatching { worker.execute { releaseRecognizer() } }
        worker.shutdown()
        super.onDestroy()
    }

    private fun makeButton(label: String, onClick: () -> Unit): Button = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 13f
        setOnClickListener { onClick() }
        minHeight = dp(50)
        setTextColor(android.graphics.Color.BLACK)
        background = android.graphics.drawable.GradientDrawable().apply {
            setColor(palette.accent)
            cornerRadius = dp(14).toFloat()
        }
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
    }

    private fun makeText(
        value: String,
        size: Float,
        color: Int,
        bold: Boolean,
        topMargin: Int = 0
    ): TextView = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(color)
        if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
        setLineSpacing(dp(3).toFloat(), 1f)
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { this.topMargin = dp(topMargin) }
    }

    /** Sets top spacing. The second addView argument is a child index, not a margin. */
    private fun Button.withTopMargin(marginDp: Int): Button {
        val params = (layoutParams as? LinearLayout.LayoutParams)
            ?: LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        params.topMargin = dp(marginDp)
        layoutParams = params
        return this
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
