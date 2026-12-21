package com.bazassistant.app.ai

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Bundle
import android.util.Base64
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import okhttp3.OkHttpClient
import okhttp3.dnsoverhttps.DnsOverHttps
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Gemini Live native-audio session. Microphone PCM is streamed directly to Google's
 * Live API; audio is held in memory only and is never written to disk.
 */
class GeminiLiveActivity : ComponentActivity() {
    private var credentials: AiProviderCredentials? = null

    private fun liveHttpBuilder() = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .retryOnConnectionFailure(false)

    private val systemHttpDelegate = lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        liveHttpBuilder().build()
    }

    private val dnsBootstrapDelegate = lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .callTimeout(20, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .build()
    }

    private val dohHttpDelegate = lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        val doh = DnsOverHttps.Builder()
            .client(dnsBootstrapDelegate.value)
            .url("https://dns.bezmezhau.com/dns-query".toHttpUrl())
            .build()
        liveHttpBuilder().dns(doh).build()
    }

    /** Read DNS settings for each newly opened WebSocket session. */
    private fun currentHttpClient(): OkHttpClient =
        if (AiProviderSettings.isBezmezhauDnsEnabled(this)) {
            dohHttpDelegate.value
        } else {
            systemHttpDelegate.value
        }

    private val audioExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()

    // AudioTrack writes can lag behind network input. Bound queued work so memory use
    // stays predictable; when overloaded, the oldest not-yet-played chunk is discarded.
    private val playbackExecutor = ThreadPoolExecutor(
        1,
        1,
        0L,
        TimeUnit.MILLISECONDS,
        ArrayBlockingQueue(32),
        ThreadPoolExecutor.DiscardOldestPolicy()
    )

    private val running = AtomicBoolean(false)
    private val sessionGeneration = AtomicLong(0L)
    private val playbackEpoch = AtomicLong(0L)
    private val recorderRef = AtomicReference<AudioRecord?>()
    private val microphoneLock = Any()
    private val playerLock = Any()

    @Volatile private var socket: WebSocket? = null
    @Volatile private var player: AudioTrack? = null
    @Volatile private var setupComplete = false

    private var statusView: TextView? = null
    private var transcriptView: TextView? = null
    private var startButton: Button? = null
    private var stopButton: Button? = null

    private val micPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) connectLive() else setStatus("Для Gemini Live нужно разрешение на микрофон.")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        credentials = AiCredentialStore(this).read(AiProvider.GEMINI)
        buildScreen()
    }

    override fun onResume() {
        super.onResume()
        credentials = AiCredentialStore(this).read(AiProvider.GEMINI)
        startButton?.isEnabled = credentials != null && socket == null && !running.get()
        if (credentials == null && socket == null && !running.get()) {
            setStatus("Сначала добавь API-ключ Google Gemini в настройках провайдера.")
        }
    }

    private fun buildScreen() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(24, 32, 24, 24)
        }
        root.addView(TextView(this).apply {
            text = "Gemini Live"
            textSize = 28f
            setTextColor(0xFF1677D2.toInt())
            gravity = Gravity.CENTER
        }, match(WRAP))
        root.addView(TextView(this).apply {
            text = "Голосовой диалог в реальном времени"
            textSize = 15f
            gravity = Gravity.CENTER
        }, match(WRAP))
        root.addView(TextView(this).apply {
            text = "Во время Live звук с микрофона передаётся Google для обработки. BAZ не записывает аудиофайлы. Нажатие «Начать» подтверждает согласие на передачу звука."
            textSize = 13f
            setPadding(0, 20, 0, 20)
        }, match(WRAP))
        statusView = TextView(this).apply {
            text = if (credentials == null) {
                "Сначала добавь API-ключ Google Gemini в настройках провайдера."
            } else {
                "Готов к подключению."
            }
            textSize = 15f
            gravity = Gravity.CENTER
            setPadding(0, 12, 0, 12)
        }
        root.addView(statusView, match(WRAP))
        transcriptView = TextView(this).apply {
            text = "Здесь появятся расшифровки разговора."
            textSize = 14f
            setPadding(0, 12, 0, 12)
        }
        val transcriptScroll = ScrollView(this).apply { addView(transcriptView) }
        root.addView(transcriptScroll, LinearLayout.LayoutParams(-1, 0, 1f))
        startButton = Button(this).apply {
            text = "Начать Gemini Live"
            isEnabled = credentials != null
            setOnClickListener {
                if (ContextCompat.checkSelfPermission(
                        this@GeminiLiveActivity,
                        Manifest.permission.RECORD_AUDIO
                    ) == PackageManager.PERMISSION_GRANTED
                ) {
                    connectLive()
                } else {
                    micPermission.launch(Manifest.permission.RECORD_AUDIO)
                }
            }
        }
        root.addView(startButton, match(WRAP))
        stopButton = Button(this).apply {
            text = "Завершить разговор"
            isEnabled = false
            setOnClickListener { disconnectLive("Разговор завершён.") }
        }
        root.addView(stopButton, match(WRAP))
        root.addView(Button(this).apply {
            text = "Настройки Gemini"
            setOnClickListener {
                startActivity(
                    Intent().setClassName(
                        this@GeminiLiveActivity,
                        "com.bazassistant.app.ai.AiSettingsActivity"
                    )
                )
            }
        }, match(WRAP))
        root.addView(Button(this).apply {
            text = "Назад"
            setOnClickListener { finish() }
        }, match(WRAP))
        setContentView(root)
    }

    private fun connectLive() {
        if (socket != null || running.get()) return
        val key = credentials?.apiKey
        if (key.isNullOrBlank()) {
            setStatus("Не найден сохранённый ключ Gemini. Открой настройки провайдера.")
            return
        }

        val sessionId = sessionGeneration.incrementAndGet()
        setStatus("Подключаюсь к Gemini Live…")
        startButton?.isEnabled = false

        val request = try {
            Request.Builder()
                .url(GeminiLiveProtocol.websocketUrl(key))
                .build()
        } catch (_: Exception) {
            setStatus("Не удалось подготовить защищённое подключение Gemini Live.")
            startButton?.isEnabled = true
            return
        }

        val newSocket = currentHttpClient().newWebSocket(request, object : WebSocketListener() {
            private fun isCurrent(webSocket: WebSocket): Boolean =
                sessionGeneration.get() == sessionId && (socket == null || socket === webSocket)

            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (!isCurrent(webSocket)) {
                    webSocket.close(1000, "stale session")
                    return
                }

                val generationConfig = JSONObject()
                    .put("responseModalities", JSONArray().put("AUDIO"))
                    .put("speechConfig", JSONObject().put("languageCode", "ru-RU"))

                val setup = JSONObject()
                    .put("model", GeminiLiveProtocol.MODEL)
                    .put("generationConfig", generationConfig)
                    .put(
                        "systemInstruction",
                        JSONObject().put(
                            "parts",
                            JSONArray().put(
                                JSONObject().put(
                                    "text",
                                    "Ты — голосовой помощник БАЗ. Разговаривай естественно и кратко на русском языке. " +
                                        "Отвечай голосом. Не утверждай, что управляешь телефоном или выполняешь действия, " +
                                        "если это не подключено."
                                )
                            )
                        )
                    )
                    .put("inputAudioTranscription", JSONObject())
                    .put("outputAudioTranscription", JSONObject())

                if (!webSocket.send(JSONObject().put("setup", setup).toString())) {
                    disconnectLive("Не удалось отправить настройки сессии Gemini Live.", sessionId)
                    return
                }
                setStatus("Настройка сессии отправлена. Жду подтверждения Google…")
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (!isCurrent(webSocket)) return
                try {
                    val message = JSONObject(text)
                    val apiError = message.optJSONObject("error")
                    if (apiError != null) {
                        val detail = GeminiLiveProtocol.redactApiKey(
                            apiError.optString("message", "ошибка API"),
                            key
                        )
                        disconnectLive("Gemini Live: $detail", sessionId)
                        return
                    }

                    if (message.has("setupComplete")) {
                        if (setupComplete) return
                        setupComplete = true
                        running.set(true)
                        runOnUiThread {
                            if (!isCurrent(webSocket)) return@runOnUiThread
                            setStatus("Gemini Live подключён. Говори — можно перебивать ответ.")
                            startButton?.isEnabled = false
                            stopButton?.isEnabled = true
                        }
                        startMicrophone(webSocket, sessionId)
                        return
                    }

                    val goAway = message.optJSONObject("goAway")
                    if (goAway != null) {
                        val timeLeft = goAway.optString("timeLeft").takeIf { it.isNotBlank() }
                        setStatus(
                            if (timeLeft != null) {
                                "Google скоро завершит это Live-соединение ($timeLeft). Заверши разговор и подключись снова."
                            } else {
                                "Google скоро завершит это Live-соединение. Подключись снова после завершения."
                            }
                        )
                        return
                    }

                    val serverContent = message.optJSONObject("serverContent") ?: return
                    if (serverContent.optBoolean("interrupted")) {
                        playbackEpoch.incrementAndGet()
                        playbackExecutor.queue.clear()
                        synchronized(playerLock) {
                            try {
                                player?.pause()
                                player?.flush()
                                if (running.get()) player?.play()
                            } catch (_: Exception) {
                                // The track may already have been released by disconnectLive().
                            }
                        }
                    }

                    val inputText = serverContent.optJSONObject("inputTranscription")
                        ?.optString("text").orEmpty()
                    val outputText = serverContent.optJSONObject("outputTranscription")
                        ?.optString("text").orEmpty()
                    if (inputText.isNotBlank() || outputText.isNotBlank()) {
                        runOnUiThread {
                            if (!isCurrent(webSocket)) return@runOnUiThread
                            if (inputText.isNotBlank()) appendTranscript("Ты: $inputText")
                            if (outputText.isNotBlank()) appendTranscript("Gemini: $outputText")
                        }
                    }

                    val parts = serverContent.optJSONObject("modelTurn")?.optJSONArray("parts")
                        ?: return
                    for (i in 0 until parts.length()) {
                        val inline = parts.optJSONObject(i)?.optJSONObject("inlineData") ?: continue
                        val encoded = inline.optString("data")
                        if (encoded.isBlank()) continue
                        val pcm = try {
                            Base64.decode(encoded, Base64.DEFAULT)
                        } catch (_: IllegalArgumentException) {
                            continue
                        }
                        val epoch = playbackEpoch.get()
                        try {
                            playbackExecutor.execute {
                                if (isCurrent(webSocket) && epoch == playbackEpoch.get()) {
                                    playPcm(pcm, sessionId, webSocket, epoch)
                                }
                            }
                        } catch (_: java.util.concurrent.RejectedExecutionException) {
                            // Activity is shutting down; dropping this audio chunk is intentional.
                        }
                    }
                } catch (error: Exception) {
                    setStatus("Не удалось обработать сообщение Gemini: ${error.message ?: "ошибка формата"}")
                }
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                if (!isCurrent(webSocket)) return

                // Gemini Live may transport its JSON ServerMessage in a WebSocket
                // binary frame. Decode the UTF-8 JSON envelope and route it through
                // the same parser as text frames; never treat an unknown binary
                // payload as raw PCM because it has no audio MIME/rate metadata.
                if (bytes.size > GeminiLiveFrameDecoder.MAX_FRAME_BYTES) {
                    disconnectLive(
                        "Gemini Live прислал слишком большой кадр (${bytes.size} байт). Сессия остановлена.",
                        sessionId
                    )
                    return
                }
                val decodedFrame = GeminiLiveFrameDecoder.decodeBinaryJsonFrame(bytes.toByteArray())
                if (decodedFrame == null) {
                    disconnectLive(
                        "Gemini Live прислал бинарный кадр неизвестного формата (${bytes.size} байт). " +
                            "Сессия остановлена для безопасного освобождения микрофона.",
                        sessionId
                    )
                    return
                }
                onMessage(webSocket, decodedFrame)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (!isCurrent(webSocket)) return
                val httpStatus = response?.code?.let { " (HTTP $it)" }.orEmpty()
                val failure = when (t) {
                    is java.net.UnknownHostException -> "сервер Google не найден"
                    is java.net.SocketTimeoutException -> "истекло время ожидания"
                    else -> "сетевая ошибка"
                }
                disconnectLive("Ошибка Gemini Live$httpStatus: $failure.", sessionId)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (!isCurrent(webSocket)) return
                val safeReason = GeminiLiveProtocol.redactApiKey(reason.take(160), key)
                disconnectLive("Соединение Gemini Live закрыто: $code $safeReason", sessionId)
            }
        })

        // OkHttp may dispatch onFailure/onClosed before newWebSocket() returns. Only
        // publish the socket if this connection generation is still current; otherwise
        // a late assignment would resurrect a socket that disconnectLive() already cleared.
        if (sessionGeneration.get() == sessionId) {
            socket = newSocket
        } else {
            newSocket.cancel()
        }
    }

    private fun startMicrophone(webSocket: WebSocket, sessionId: Long) {
        try {
            audioExecutor.execute {
            var localRecorder: AudioRecord? = null
            try {
                if (!isCurrentSession(sessionId, webSocket) || !setupComplete) return@execute
                val minBuffer = AudioRecord.getMinBufferSize(
                    GeminiLiveProtocol.INPUT_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                )
                if (minBuffer <= 0) throw IllegalStateException("AudioRecord buffer: $minBuffer")

                val local = AudioRecord(
                    MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                    GeminiLiveProtocol.INPUT_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    maxOf(minBuffer, GeminiLiveProtocol.INPUT_CHUNK_SAMPLES * 2 * 4)
                )
                localRecorder = local
                if (local.state != AudioRecord.STATE_INITIALIZED) {
                    throw IllegalStateException("Микрофон не инициализировался")
                }

                synchronized(microphoneLock) {
                    if (!isCurrentSession(sessionId, webSocket) || !setupComplete || !running.get()) {
                        return@execute
                    }
                    recorderRef.set(local)
                    local.startRecording()
                }
                val buffer = ShortArray(GeminiLiveProtocol.INPUT_CHUNK_SAMPLES)

                while (
                    running.get() &&
                    setupComplete &&
                    isCurrentSession(sessionId, webSocket)
                ) {
                    val count = local.read(
                        buffer,
                        0,
                        buffer.size,
                        AudioRecord.READ_BLOCKING
                    )
                    if (count < 0) {
                        if (running.get()) throw IllegalStateException("AudioRecord.read вернул код $count")
                        break
                    }
                    if (count == 0) continue

                    val pcm = ByteArray(count * 2)
                    for (i in 0 until count) {
                        val sample = buffer[i].toInt()
                        pcm[i * 2] = (sample and 0xFF).toByte()
                        pcm[i * 2 + 1] = ((sample shr 8) and 0xFF).toByte()
                    }

                    val audio = JSONObject()
                        .put("mimeType", GeminiLiveProtocol.INPUT_AUDIO_MIME_TYPE)
                        .put("data", Base64.encodeToString(pcm, Base64.NO_WRAP))
                    val message = JSONObject().put(
                        "realtimeInput",
                        JSONObject().put("audio", audio)
                    )
                    if (!webSocket.send(message.toString())) {
                        throw IllegalStateException("WebSocket не принял аудиофрагмент.")
                    }
                }
            } catch (error: Exception) {
                if (isCurrentSession(sessionId, webSocket) && running.get()) {
                    disconnectLive(
                        "Ошибка микрофона или передачи аудио: ${error.message ?: "неизвестная ошибка"}",
                        sessionId
                    )
                }
            } finally {
                localRecorder?.let { local ->
                    recorderRef.compareAndSet(local, null)
                    try {
                        if (local.recordingState == AudioRecord.RECORDSTATE_RECORDING) local.stop()
                    } catch (_: Exception) { }
                    try { local.release() } catch (_: Exception) { }
                }
            }
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            // The activity may be shutting down while a late setupComplete callback arrives.
            if (isCurrentSession(sessionId, webSocket)) {
                disconnectLive("Gemini Live остановлен до запуска микрофона.", sessionId)
            }
        }
    }

    private fun playPcm(
        pcm: ByteArray,
        sessionId: Long,
        webSocket: WebSocket,
        expectedPlaybackEpoch: Long
    ) {
        if (pcm.isEmpty()) return
        var offset = 0

        try {
            // Complete partial non-blocking writes in the playback worker. The lock protects
            // only track creation/write/release; it is never held while waiting for buffer space.
            while (
                offset < pcm.size &&
                isCurrentSession(sessionId, webSocket) &&
                playbackEpoch.get() == expectedPlaybackEpoch &&
                !Thread.currentThread().isInterrupted
            ) {
                val written = synchronized(playerLock) {
                    if (!isCurrentSession(sessionId, webSocket) ||
                        playbackEpoch.get() != expectedPlaybackEpoch
                    ) return

                    var track = player
                    if (track == null) {
                        val min = AudioTrack.getMinBufferSize(
                            GeminiLiveProtocol.OUTPUT_RATE,
                            AudioFormat.CHANNEL_OUT_MONO,
                            AudioFormat.ENCODING_PCM_16BIT
                        )
                        if (min <= 0) throw IllegalStateException("AudioTrack buffer: $min")
                        track = AudioTrack.Builder()
                            .setAudioAttributes(
                                AudioAttributes.Builder()
                                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                    .build()
                            )
                            .setAudioFormat(
                                AudioFormat.Builder()
                                    .setSampleRate(GeminiLiveProtocol.OUTPUT_RATE)
                                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                                    .build()
                            )
                            .setBufferSizeInBytes(maxOf(min, pcm.size * 4))
                            .setTransferMode(AudioTrack.MODE_STREAM)
                            .build()
                        if (track.state != AudioTrack.STATE_INITIALIZED) {
                            track.release()
                            throw IllegalStateException("AudioTrack не инициализировался")
                        }
                        player = track
                        track.play()
                    }
                    track.write(
                        pcm,
                        offset,
                        pcm.size - offset,
                        AudioTrack.WRITE_NON_BLOCKING
                    )
                }

                when {
                    written < 0 -> throw IllegalStateException("AudioTrack.write вернул код $written")
                    written == 0 -> Thread.sleep(2L)
                    else -> offset += written
                }
            }
        } catch (error: InterruptedException) {
            Thread.currentThread().interrupt()
        } catch (error: Exception) {
            if (isCurrentSession(sessionId, webSocket) &&
                playbackEpoch.get() == expectedPlaybackEpoch
            ) {
                setStatus("Ошибка воспроизведения Gemini: ${error.message ?: "неизвестная ошибка"}")
            }
        }
    }

    private fun isCurrentSession(sessionId: Long, webSocket: WebSocket): Boolean =
        sessionGeneration.get() == sessionId && (socket == null || socket === webSocket)

    private fun disconnectLive(message: String, expectedSessionId: Long? = null) {
        if (expectedSessionId != null && sessionGeneration.get() != expectedSessionId) return

        // Invalidate callbacks before releasing resources; late events from the old socket
        // must never tear down a newly opened session or overwrite its status.
        sessionGeneration.incrementAndGet()
        synchronized(microphoneLock) {
            running.set(false)
            setupComplete = false
            recorderRef.get()?.let { local ->
                try {
                    if (local.recordingState == AudioRecord.RECORDSTATE_RECORDING) local.stop()
                } catch (_: Exception) { }
            }
        }
        playbackEpoch.incrementAndGet()
        playbackExecutor.queue.clear()

        synchronized(playerLock) {
            try {
                player?.pause()
                player?.flush()
                player?.release()
            } catch (_: Exception) { }
            player = null
        }

        val current = socket
        socket = null
        try { current?.close(1000, "client stop") } catch (_: Exception) { }

        runOnUiThread {
            setStatus(message)
            startButton?.isEnabled = credentials != null && !isFinishing && !isDestroyed
            stopButton?.isEnabled = false
        }
    }

    private fun appendTranscript(line: String) {
        val view = transcriptView ?: return
        if (view.text.length > MAX_TRANSCRIPT_CHARS) {
            view.text = view.text.toString().takeLast(MAX_TRANSCRIPT_CHARS / 2)
        }
        view.append(line + "\n")
    }

    private fun setStatus(message: String) {
        runOnUiThread { statusView?.text = message }
    }

    override fun onStop() {
        // Invalidate even a connection that is still in its asynchronous handshake.
        // This prevents a late WebSocket callback from starting the microphone in background.
        disconnectLive("Gemini Live отключён: приложение перешло в фон.")
        super.onStop()
    }

    override fun onDestroy() {
        disconnectLive("Gemini Live остановлен.")
        closeHttpDelegate(systemHttpDelegate)
        closeHttpDelegate(dohHttpDelegate)
        closeHttpDelegate(dnsBootstrapDelegate)
        audioExecutor.shutdownNow()
        playbackExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun closeHttpDelegate(delegate: Lazy<OkHttpClient>) {
        if (!delegate.isInitialized()) return
        val client = delegate.value
        client.dispatcher.cancelAll()
        client.connectionPool.evictAll()
        client.dispatcher.executorService.shutdown()
    }

    private fun match(height: Int) = LinearLayout.LayoutParams(-1, height).apply {
        bottomMargin = 10
    }

    private companion object {
        const val WRAP = LinearLayout.LayoutParams.WRAP_CONTENT
        const val MAX_TRANSCRIPT_CHARS = 12_000
    }
}
