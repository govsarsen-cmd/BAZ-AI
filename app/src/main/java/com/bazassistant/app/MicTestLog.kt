package com.bazassistant.app

import android.content.Context
import java.io.File
import java.time.Instant

/** Stores diagnostic timestamps and signal levels only. Raw microphone audio is never written. */
object MicTestLog {
    const val FILE_NAME = "baz-mic-test.log"
    private const val MAX_LOG_BYTES = 2L * 1024L * 1024L

    @Synchronized
    fun append(context: Context, event: String) {
        try {
            val file = File(context.filesDir, FILE_NAME)
            if (file.exists() && file.length() > MAX_LOG_BYTES) {
                val backup = File(context.filesDir, "$FILE_NAME.1")
                if (backup.exists()) backup.delete()
                file.renameTo(backup)
            }
            file.appendText("${Instant.now()} | $event\n", Charsets.UTF_8)
        } catch (_: Exception) {
            // Logging must never crash the microphone service.
        }
    }

    fun read(context: Context, maxLines: Int = 80): String {
        return try {
            val file = File(context.filesDir, FILE_NAME)
            if (!file.exists()) "Журнал пока пуст." else
                file.useLines { lines -> lines.toList().takeLast(maxLines).joinToString("\n") }
        } catch (e: Exception) {
            "Не удалось прочитать журнал: ${e.javaClass.simpleName}"
        }
    }

    @Synchronized
    fun clear(context: Context) {
        try {
            File(context.filesDir, FILE_NAME).delete()
            File(context.filesDir, "$FILE_NAME.1").delete()
        } catch (_: Exception) {
            // Best-effort cleanup.
        }
    }
}
