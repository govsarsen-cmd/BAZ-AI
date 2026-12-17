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
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import java.io.File
import java.io.FileOutputStream
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Stage 4: button-activated local voice loop.
 * AudioRecord -> Silero VAD -> GigaAM-v4 -> text normalization -> local intent preview.
 * Audio is processed in RAM only; no audio file is written and no network request is made.
 */
class VoiceLoopActivity : Activity() {
    companion object {
        private const val SAMPLE_RATE = 16_000
        private const val FEATURE_DIM = 64
        private const val VAD_WINDOW = 512
        private const val VAD_SILENCE_SECONDS = 0.45F
        private const val MAX_LISTEN_SECONDS = 20
        private const val PICK_VAD = 8401
        private const val REQUEST_MIC = 8402
    }

    private val worker = Executors.newSingleThreadExecutor()
    private val modelFile: File by lazy { File(filesDir, "models/gigaam-v4/model.int8.onnx") }
    private val tokensFile: File by lazy { File(filesDir, "models/gigaam-v4/tokens.txt") }
    private val vadFile: File by lazy { File(filesDir, "models/gigaam-v4/silero_vad.int8.onnx") }

    private lateinit var filesText: TextView
    private lateinit var statusText: TextView
    private lateinit var transcriptText: TextView
    private lateinit var interpretationText: TextView
    private lateinit var vadButton: Button
    private lateinit var listenButton: Button

    @Volatile private var isListening = false
    @Volatile private var audioRecord: AudioRecord? = null
    private var captureThread: Thread? = null
    private var recognizer: OfflineRecognizer? = null
    private var pendingStartAfterPermission = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "BAZ · Голосовой цикл"
        buildScreen()
        refreshFiles()
    }

    private fun buildScreen() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(22), dp(20), dp(28))
            setBackgroundColor(0xFFF4F7FB.toInt())
        }
        root.addView(makeText("BAZ · STAGE 4", 13f, 0xFF3769B4.toInt(), true))
        root.addView(makeText("Кнопочный Voice Loop", 26f, 0xFF142238.toInt(), true, 6))
        root.addView(makeText(
            "Нажми кнопку, произнеси команду и замолчи. Silero VAD завершит фразу после паузы, " +
                "GigaAM-v4 распознает её офлайн, а BAZ покажет локальную интерпретацию. Команды пока только " +
                "определяются — фактическое выполнение будет на Stage 5.",
            14f, 0xFF485970.toInt(), false, 10
        ))

        filesText = makeText("Проверка моделей…", 13f, 0xFF263B59.toInt(), false, 14)
        root.addView(filesText)
        vadButton = makeButton("ВЫБРАТЬ silero_vad.int8.onnx") { chooseVadFile() }
        root.addView(vadButton, topParams(12))
        statusText = makeText("Готов к настройке.", 14f, 0xFF8A5A10.toInt(), true, 16)
        root.addView(statusText)
        listenButton = makeButton("НАЧАТЬ ГОВОРИТЬ") { toggleListening() }
        root.addView(listenButton, topParams(12))

        root.addView(makeText("РАСПОЗНАННЫЙ ТЕКСТ", 12f, 0xFF60728B.toInt(), true, 20))
        transcriptText = makeText("Здесь появится текст твоей команды.", 18f, 0xFF142238.toInt(), true, 6)
        root.addView(transcriptText)
        root.addView(makeText("ЛОКАЛЬНОЕ ПОНИМАНИЕ BAZ", 12f, 0xFF60728B.toInt(), true, 20))
        interpretationText = makeText("Пока команды не выполняются. Здесь будет показано, что именно понял BAZ.", 15f, 0xFF263B59.toInt(), false, 6)
        root.addView(interpretationText)
        root.addView(makeButton("ОЧИСТИТЬ РЕЗУЛЬТАТ") {
            transcriptText.text = "Здесь появится текст твоей команды."
            interpretationText.text = "Пока команды не выполняются. Здесь будет показано, что именно понял BAZ."
            statusText.text = "Результат очищен."
        }, topParams(18))
        root.addView(makeText(
            "Параметры: 16 кГц · mono · Silero VAD INT8 · тишина 450 мс · GigaAM-v4 CTC E2E INT8 · " +
                "CPU 3 потока. Аудио хранится только в RAM. Для выхода из прослушивания нажми кнопку ещё раз.",
            12f, 0xFF6D7B8E.toInt(), false, 18
        ))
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
                copyUriToFile(uri, vadFile)
                if (vadFile.length() !in 50_000L..2_000_000L) {
                    vadFile.delete()
                    throw IllegalArgumentException("Размер VAD-модели выглядит неверным. Нужен silero_vad.int8.onnx (~208 КБ).")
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

    private fun copyUriToFile(uri: Uri, target: File) {
        target.parentFile?.mkdirs()
        val temporary = File(target.parentFile, target.name + ".part")
        try {
            val input = contentResolver.openInputStream(uri)
                ?: throw IllegalStateException("Android не смог открыть выбранный файл")
            input.use { source -> FileOutputStream(temporary).use { output -> source.copyTo(output, 64 * 1024) } }
            if (target.exists() && !target.delete()) throw IllegalStateException("Не удалось заменить старый VAD-файл")
            if (!temporary.renameTo(target)) {
                temporary.copyTo(target, overwrite = true)
                temporary.delete()
            }
        } catch (e: Exception) {
            temporary.delete()
            throw e
        }
    }

    private fun refreshFiles() {
        val modelOk = modelFile.isFile && modelFile.length() > 100_000_000L
        val tokensOk = tokensFile.isFile && tokensFile.length() >= 100L
        val vadOk = vadFile.isFile && vadFile.length() in 50_000L..2_000_000L
        filesText.text = "GigaAM-v4: ${if (modelOk) "готова" else "не найдена — сначала выбери её на экране Stage 2"}\n" +
            "Tokens: ${if (tokensOk) "готовы" else "не найдены — выбери их на экране Stage 2"}\n" +
            "Silero VAD: ${if (vadOk) "готов" else "нужно выбрать файл"}"
        vadButton.isEnabled = !isListening
        listenButton.isEnabled = !isListening && modelOk && tokensOk && vadOk
    }

    private fun toggleListening() {
        if (isListening) {
            stopListeningByUser()
            return
        }
        if (!modelFile.isFile || !tokensFile.isFile) {
            statusText.text = "Сначала открой экран Stage 2 и выбери модель GigaAM-v4 и tokens.txt."
            return
        }
        if (!vadFile.isFile) {
            statusText.text = "Сначала выбери silero_vad.int8.onnx."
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
        isListening = true
        listenButton.text = "ОСТАНОВИТЬ ПРОСЛУШИВАНИЕ"
        listenButton.isEnabled = true
        vadButton.isEnabled = false
        statusText.text = "Слушаю… произнеси одну команду и сделай паузу примерно полсекунды."
        transcriptText.text = "Слушаю микрофон…"
        interpretationText.text = "Жду конец фразы по Silero VAD."
        captureThread = Thread({ captureWithVadAndRecognize() }, "BAZ-Stage4-VoiceLoop").apply {
            isDaemon = true
            start()
        }
    }

    private fun stopListeningByUser() {
        isListening = false
        statusText.text = "Останавливаю прослушивание…"
        try { audioRecord?.stop() } catch (_: Exception) { }
        listenButton.isEnabled = false
    }

    private fun captureWithVadAndRecognize() {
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
            localRecorder.startRecording()

            val shortBuffer = ShortArray(VAD_WINDOW)
            val floatWindow = FloatArray(VAD_WINDOW)
            var filled = 0
            while (isListening && SystemClock.elapsedRealtime() - captureStart < MAX_LISTEN_SECONDS * 1000L) {
                val count = localRecorder.read(shortBuffer, 0, shortBuffer.size, AudioRecord.READ_BLOCKING)
                if (count < 0) {
                    if (!isListening) break
                    throw IllegalStateException("AudioRecord.read вернул код $count")
                }
                if (count == 0) continue
                for (i in 0 until count) {
                    floatWindow[filled++] = shortBuffer[i] / 32768.0F
                    if (filled == VAD_WINDOW) {
                        val window = floatWindow.copyOf()
                        vad.acceptWaveform(window)
                        filled = 0
                        if (vad.isSpeechDetected() && !sawSpeech) {
                            sawSpeech = true
                            runOnUiThread { statusText.text = "Речь обнаружена. Жду конец фразы…" }
                        }
                        if (!vad.empty()) {
                            val segment = vad.front()
                            vad.pop()
                            if (segment.samples.isNotEmpty()) {
                                speechSamples = segment.samples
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
            isListening = false
            try { if (recorder?.recordingState == AudioRecord.RECORDSTATE_RECORDING) recorder?.stop() } catch (_: Exception) { }
            try { recorder?.release() } catch (_: Exception) { }
            if (audioRecord === recorder) audioRecord = null
            try { vad?.release() } catch (_: Exception) { }
        }

        val samples = speechSamples
        if (isFinishing || isDestroyed) return
        if (captureError != null) {
            runOnUiThread {
                statusText.text = "Ошибка микрофона/VAD: $captureError"
                listenButton.text = "НАЧАТЬ ГОВОРИТЬ"
                refreshFiles()
            }
            return
        }
        if (samples == null || samples.size < SAMPLE_RATE / 5) {
            runOnUiThread {
                statusText.text = if (sawSpeech) "Не удалось завершить фразу. Попробуй сказать короче и сделать паузу." else "Речь не обнаружена. Нажми кнопку и произнеси команду ещё раз."
                listenButton.text = "НАЧАТЬ ГОВОРИТЬ"
                refreshFiles()
            }
            return
        }
        recognizeAndInterpret(samples)
    }

    private fun recognizeAndInterpret(samples: FloatArray) {
        try {
            runOnUiThread { statusText.text = "Распознаю фразу локально на GigaAM-v4…" }
            var initMs = 0L
            var current = recognizer
            if (current == null) {
                val start = SystemClock.elapsedRealtime()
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
                initMs = SystemClock.elapsedRealtime() - start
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
            } finally {
                stream.release()
            }
            val interpretation = LocalCommandInterpreter.interpret(result)
            runOnUiThread {
                transcriptText.text = if (result.isBlank()) "(пустой результат)" else result
                interpretationText.text = interpretation
                statusText.text = "Готово · VAD 450 мс · GigaAM-v4\n" +
                    "Длина фразы: ${"%.2f".format(Locale.US, duration)} с\n" +
                    "Загрузка ASR: ${initMs} мс\n" +
                    "Распознавание: ${"%.0f".format(Locale.US, decodeMs)} мс\n" +
                    "RTF ASR: ${if (duration > 0) "%.3f".format(Locale.US, decodeMs / 1000.0 / duration) else "—"}\n" +
                    "Аудиофайл не создавался."
                listenButton.text = "НАЧАТЬ ГОВОРИТЬ"
                refreshFiles()
            }
        } catch (e: Exception) {
            runOnUiThread {
                statusText.text = "Ошибка ASR: ${e.message ?: e.javaClass.simpleName}"
                listenButton.text = "НАЧАТЬ ГОВОРИТЬ"
                refreshFiles()
            }
        }
    }

    override fun onPause() {
        // A button-activated listening session must not continue after the screen is left.
        if (isListening) stopListeningByUser()
        super.onPause()
    }

    override fun onDestroy() {
        isListening = false
        try { audioRecord?.stop() } catch (_: Exception) { }
        val runningCapture = captureThread
        Thread({
            try { runningCapture?.join() } catch (_: InterruptedException) { Thread.currentThread().interrupt() }
            releaseRecognizer()
        }, "BAZ-Stage4-Cleanup").apply { isDaemon = true; start() }
        worker.shutdown()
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

private object LocalCommandInterpreter {
    private val numberWords = mapOf(
        "ноль" to 0, "один" to 1, "одна" to 1, "одно" to 1, "одну" to 1,
        "два" to 2, "две" to 2, "три" to 3, "четыре" to 4, "пять" to 5,
        "шесть" to 6, "семь" to 7, "восемь" to 8, "девять" to 9,
        "десять" to 10, "одиннадцать" to 11, "двенадцать" to 12, "тринадцать" to 13,
        "четырнадцать" to 14, "пятнадцать" to 15, "шестнадцать" to 16, "семнадцать" to 17,
        "восемнадцать" to 18, "девятнадцать" to 19, "двадцать" to 20, "тридцать" to 30,
        "сорок" to 40, "пятьдесят" to 50, "шестьдесят" to 60, "семьдесят" to 70,
        "восемьдесят" to 80, "девяносто" to 90, "сто" to 100, "двести" to 200,
        "триста" to 300, "четыреста" to 400, "пятьсот" to 500, "шестьсот" to 600,
        "семьсот" to 700, "восемьсот" to 800, "девятьсот" to 900
    )

    fun interpret(raw: String): String {
        if (raw.isBlank()) return "Команда не распознана. Попробуй ещё раз."
        val normalized = normalize(raw)
        val actions = mutableListOf<String>()
        if (normalized.contains("таймер")) {
            val duration = parseDuration(normalized)
            actions += if (duration != null && duration > 0) {
                "Поставить таймер на $duration сек."
            } else {
                "Таймер распознан, но длительность нужно уточнить."
            }
        }
        if (normalized.contains("telegram")) {
            if (normalized.contains("открой") || normalized.contains("запусти")) actions += "Открыть Telegram."
            if (normalized.contains("прочитай") || normalized.contains("прочесть") || normalized.contains("читай")) {
                actions += "Прочитать доступные новые уведомления Telegram."
            }
        }
        if (normalized.contains("потише") || normalized.contains("тише") ||
            normalized.contains("уменьши громкость") || normalized.contains("сделай звук меньше")) {
            actions += "Уменьшить громкость."
        }
        if (normalized.contains("следующий трек") || normalized == "следующий") actions += "Переключить следующий трек."
        if (normalized.contains("soundcloud") && (normalized.contains("включи") || normalized.contains("музык") || normalized.contains("открой"))) {
            actions += "Открыть музыкальный сервис SoundCloud / передать поисковый запрос."
        }
        val clean = normalized.removePrefix("баз ").removePrefix("бас ").trim()
        if (actions.isEmpty()) {
            return "Пока не найдено известное локальное намерение.\n" +
                "Нормализованный текст: $clean\n" +
                "На Stage 5 добавим расширенный набор команд."
        }
        return "BAZ понял команду как:\n" + actions.distinct().joinToString("\n") +
            "\n\nЭто предварительный разбор Stage 4. Команда пока не выполнялась."
    }

    private fun normalize(text: String): String {
        var value = Normalizer.normalize(text, Normalizer.Form.NFKC).lowercase(Locale.ROOT)
            .replace('ё', 'е')
            .replace(Regex("[^\\p{L}\\p{N}\\s]"), " ")
            .replace(Regex("\\s+"), " ").trim()
        value = value.replace(Regex("\\bтелеграмм?\\b"), "telegram")
            .replace(Regex("\\bтелеграмму\\b"), "telegram")
            .replace(Regex("\\bсаунд\\s*клауд\\b"), "soundcloud")
            .replace(Regex("\\bсаундклауд\\b"), "soundcloud")
            .replace(Regex("\\bсаунклауд\\b"), "soundcloud")
            .replace(Regex("\\bsound\\s*cloud\\b"), "soundcloud")
        if (value.startsWith("баз ")) value = value.removePrefix("баз ")
        if (value.startsWith("бас ")) value = value.removePrefix("бас ")
        return value.replace(Regex("\\s+"), " ").trim()
    }

    private fun parseDuration(text: String): Long? {
        val digitMatch = Regex("(\\d+)\\s*(секунд|секунды|секунда|минут|минута|минуты)").find(text)
        if (digitMatch != null) {
            val number = digitMatch.groupValues[1].toLongOrNull() ?: return null
            return if (digitMatch.groupValues[2].startsWith("мин")) number * 60L else number
        }
        val unitMatch = Regex("(.+?)\\s*(секунд|секунды|секунда|минут|минута|минуты)").find(text) ?: return null
        val beforeUnit = unitMatch.groupValues[1].trim().split(' ').takeLast(3)
        var value = 0
        for (word in beforeUnit) value += numberWords[word] ?: 0
        if (value <= 0) return null
        return if (unitMatch.groupValues[2].startsWith("мин")) value * 60L else value.toLong()
    }
}
