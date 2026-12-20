package com.bazassistant.app.voice.wakeword

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.openwakeword.OpenWakeWord
import java.io.Closeable
import java.io.File

/**
 * On-device detector for the custom Russian phrase «Эй, Баз».
 * The trained classifier is installed at filesDir/models/wakeword/hey_baz.onnx.
 * Start only from a user-visible foreground experience with RECORD_AUDIO permission.
 */
class OpenWakeWordEngine(context: Context) : Closeable {
    private val appContext = context.applicationContext
    private val modelFile = File(appContext.filesDir, MODEL_RELATIVE_PATH)
    private val lock = Any()

    @Volatile
    private var detector: OpenWakeWord? = null

    val isRunning: Boolean
        get() = synchronized(lock) { detector != null }

    fun start(onDetected: (confidence: Float) -> Unit) {
        check(ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            "Для обнаружения фразы «Эй, Баз» нужно разрешение на микрофон."
        }
        check(modelFile.isFile && modelFile.length() > MIN_MODEL_BYTES) {
            "Не найдена обученная модель: ${modelFile.absolutePath}"
        }

        synchronized(lock) {
            check(detector == null) { "Детектор «Эй, Баз» уже запущен." }
            val instance = OpenWakeWord.Builder(appContext)
                .setModelBytes(modelFile.readBytes())
                .setThreshold(DEFAULT_THRESHOLD)
                .setDebounceMs(DEBOUNCE_MS)
                .build()
            try {
                instance.start { score -> if (score >= DEFAULT_THRESHOLD) onDetected(score) }
                detector = instance
            } catch (error: Exception) {
                instance.release()
                throw error
            }
        }
    }

    fun stop() {
        synchronized(lock) {
            detector?.let { current ->
                try { current.stop() } finally { current.release() }
            }
            detector = null
        }
    }

    override fun close() {
        synchronized(lock) {
            detector?.let { current ->
                try { current.stop() } finally { current.release() }
            }
            detector = null
        }
    }

    companion object {
        const val MODEL_RELATIVE_PATH = "models/wakeword/hey_baz.onnx"
        private const val MIN_MODEL_BYTES = 1_000L
        private const val DEFAULT_THRESHOLD = 0.65f
        private const val DEBOUNCE_MS = 2_500L
    }
}