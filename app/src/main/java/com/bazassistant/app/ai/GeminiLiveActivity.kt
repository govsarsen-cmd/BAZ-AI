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
import android.view.View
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
import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Gemini Live native-audio session. Microphone PCM is streamed directly to Google's
 * Live API; audio is held in memory only and is never written to disk.
 */
class GeminiLiveActivity : ComponentActivity() {
    private var credentials: AiProviderCredentials? = null
    private val http by lazy {
        val builder = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .retryOnConnectionFailure(false)

        if (AiProviderSettings.isBezmezhauDnsEnabled(this)) {
            val bootstrapClient = OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .callTimeout(20, TimeUnit.SECONDS)
                .retryOnConnectionFailure(false)
                .build()
            val doh = DnsOverHttps.Builder()
                .client(bootstrapClient)
                .url("https://dns.bezmezhau.com/dns-query".toHttpUrl())
                .build()
            builder.dns(doh)
        }
        builder.build()
    }
    private val audioExecutor = Executors.newSingleThreadExecutor()
    private val playbackExecutor = Executors.newSingleThreadExecutor()
    private val running = AtomicBoolean(false)
    private val playbackEpoch = AtomicLong(0L)
    private var socket: WebSocket? = null
    private var recorder: AudioRecord? = null
    private var player: AudioTrack? = null
    private var statusView: TextView? = null
    private var transcriptView: TextView? = null
    private var startButton: Button? = null
    private var stopButton: Button? = null
    private var setupComplete = false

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
        startButton?.isEnabled = credentials != null && !running.get()
        if (credentials == null && !running.get()) {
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
            text = if (credentials == null) "Сначала добавь API-ключ Google Gemini в настройках провайдера." else "Готов к подключению."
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
                if (ContextCompat.checkSelfPermission(this@GeminiLiveActivity, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                    connectLive()
                } else micPermission.launch(Manifest.permission.RECORD_AUDIO)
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
                startActivity(Intent().setClassName(this@GeminiLiveActivity, "com.bazassistant.app.ai.AiSettingsActivity"))
            }
        }, match(WRAP))
        root.addView(Button(this).apply {
            text = "Назад"
            setOnClickListener { finish() }
        }, match(WRAP))
        setContentView(root)
    }

    private fun connectLive() {
        if (running.get()) return
        val key = credentials?.apiKey
        if (key.isNullOrBlank()) {
            setStatus("Не найден сохранённый ключ Gemini. Открой настройки провайдера.")
            return
        }
        setStatus("Подключаюсь к Gemini Live…")
        startButton?.isEnabled = false
        val request = Request.Builder()
            .url("wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent")
            .header("x-goog-api-key", key)
            .build()
        socket = http.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val setup = JSONObject()
                    .put("model", "models/gemini-3.8-live")
                    .put("generationConfig", JSONObject()
                        .put("responseModalities", org.json.JSONArray().put("AUDIO"))
                        .put("speechConfig", JSONObject().put("languageCode", "ru-RU")))
                    .put("systemInstruction", JSONObject().put("parts",
                        org.json.JSONArray().put(JSONObject().put("text",
                            "Ты — голосовой помощник БАЗ. Разговаривай естественно и кратко на русском языке. " +
                            "Отвечай голосом. Не утверждай, что управляешь телефоном или выполняешь действия, если это не подключено."))))
                    .put("inputAudioTranscription", JSONObject())
                    .put("outputAudioTranscription", JSONObject())
                webSocket.send(JSONObject().put("setup", setup).toString())
                setStatus("Отправлена настройка сессии…")
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                try {
                    val message = JSONObject(text)
                    val apiError = message.optJSONObject("error")
                    if (apiError != null) {
                        disconnectLive("Gemini Live: " + apiError.optString("message", "ошибка API"))
                        return
                    }
                    if (message.has("setupComplete")) {
                        setupComplete = true
                        running.set(true)
                        runOnUiThread {
                            setStatus("Gemini Live подключён. Говори — можно перебивать ответ.")
                            startButton?.isEnabled = false
                            stopButton?.isEnabled = true
                        }
                        startMicrophone(webSocket)
                        return
                    }
                    val serverContent = message.optJSONObject("serverContent") ?: return
                    if (serverContent.optBoolean("interrupted")) {
                        val newEpoch = playbackEpoch.incrementAndGet()
                        playbackExecutor.execute {
                            if (newEpoch == playbackEpoch.get()) {
                                try { player?.pause(); player?.flush(); player?.play() } catch (_: Exception) { }
                            }
                        }
                    }
                    val inputText = serverContent.optJSONObject("inputTranscription")?.optString("text").orEmpty()
                    val outputText = serverContent.optJSONObject("outputTranscription")?.optString("text").orEmpty()
                    if (inputText.isNotBlank() || outputText.isNotBlank()) {
                        runOnUiThread {
                            val prefix = if (inputText.isNotBlank()) "Ты: $inputText" else "Gemini: $outputText"
                            transcriptView?.append(prefix + "\n")
                        }
                    }
                    val parts = serverContent.optJSONObject("modelTurn")?.optJSONArray("parts") ?: return
                    for (i in 0 until parts.length()) {
                        val inline = parts.optJSONObject(i)?.optJSONObject("inlineData") ?: continue
                        val encoded = inline.optString("data")
                        if (encoded.isNotBlank()) {
                            val pcm = Base64.decode(encoded, Base64.DEFAULT)
                            val epoch = playbackEpoch.get()
                            playbackExecutor.execute {
                                if (epoch == playbackEpoch.get()) playPcm(pcm)
                            }
                        }
                    }
                } catch (error: Exception) {
                    setStatus("Не удалось обработать сообщение Gemini: ${error.message ?: "ошибка формата"}")
                }
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                setStatus("Получен неподдерживаемый бинарный кадр Live API.")
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                disconnectLive("Ошибка Gemini Live: ${t.message ?: "соединение прервано"}")
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                disconnectLive("Соединение закрыто: $code ${reason.take(160)}")
            }
        })
    }

    private fun startMicrophone(webSocket: WebSocket) {
        audioExecutor.execute {
            try {
                val minBuffer = AudioRecord.getMinBufferSize(
                    INPUT_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
                )
                if (minBuffer <= 0) throw IllegalStateException("AudioRecord buffer: $minBuffer")
                val local = AudioRecord(
                    MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                    INPUT_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    maxOf(minBuffer, INPUT_CHUNK_SAMPLES * 2 * 4)
                )
                if (local.state != AudioRecord.STATE_INITIALIZED) {
                    local.release()
                    throw IllegalStateException("Микрофон не инициализировался")
                }
                recorder = local
                local.startRecording()
                val buffer = ShortArray(INPUT_CHUNK_SAMPLES)
                while (running.get()) {
                    val count = local.read(buffer, 0, buffer.size, AudioRecord.READ_BLOCKING)
                    if (count <= 0) continue
                    val pcm = ByteArray(count * 2)
                    for (i in 0 until count) {
                        val sample = buffer[i].toInt()
                        pcm[i * 2] = (sample and 0xFF).toByte()
                        pcm[i * 2 + 1] = ((sample shr 8) and 0xFF).toByte()
                    }
                    val chunk = JSONObject()
                        .put("mimeType", "audio/pcm;rate=16000")
                        .put("data", Base64.encodeToString(pcm, Base64.NO_WRAP))
                    webSocket.send(JSONObject().put("realtimeInput",
                        JSONObject().put("audio", chunk)).toString())
                }
            } catch (error: Exception) {
                if (running.get()) disconnectLive("Ошибка микрофона: ${error.message ?: "неизвестная ошибка"}")
            } finally {
                try { recorder?.stop() } catch (_: Exception) { }
                try { recorder?.release() } catch (_: Exception) { }
                recorder = null
            }
        }
    }

    private fun playPcm(pcm: ByteArray) {
        try {
            var track = player
            if (track == null) {
                val min = AudioTrack.getMinBufferSize(
                    OUTPUT_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT
                )
                if (min <= 0) throw IllegalStateException("AudioTrack buffer: $min")
                track = AudioTrack.Builder()
                    .setAudioAttributes(AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                    .setAudioFormat(AudioFormat.Builder()
                        .setSampleRate(OUTPUT_RATE)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setBufferSizeInBytes(maxOf(min, pcm.size * 4))
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
                player = track
                track.play()
            }
            track.write(pcm, 0, pcm.size)
        } catch (error: Exception) {
            setStatus("Ошибка воспроизведения Gemini: ${error.message ?: "неизвестная ошибка"}")
        }
    }

    private fun disconnectLive(message: String) {
        running.set(false)
        playbackEpoch.incrementAndGet()
        setupComplete = false
        try { recorder?.stop() } catch (_: Exception) { }
        try { recorder?.release() } catch (_: Exception) { }
        recorder = null
        try { player?.pause(); player?.flush(); player?.release() } catch (_: Exception) { }
        player = null
        val current = socket
        socket = null
        try { current?.close(1000, "client stop") } catch (_: Exception) { }
        runOnUiThread {
            setStatus(message)
            startButton?.isEnabled = credentials != null
            stopButton?.isEnabled = false
        }
    }

    private fun setStatus(message: String) {
        runOnUiThread { statusView?.text = message }
    }

    override fun onDestroy() {
        disconnectLive("Gemini Live остановлен.")
        http.dispatcher.cancelAll()
        http.connectionPool.evictAll()
        audioExecutor.shutdownNow()
        playbackExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun match(height: Int) = LinearLayout.LayoutParams(-1, height).apply {
        bottomMargin = 10
    }

    private companion object {
        const val WRAP = LinearLayout.LayoutParams.WRAP_CONTENT
        const val INPUT_RATE = 16_000
        const val OUTPUT_RATE = 24_000
        const val INPUT_CHUNK_SAMPLES = 320
    }
}
