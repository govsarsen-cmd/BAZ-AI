package com.bazassistant.app.performance

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import androidx.core.content.FileProvider
import java.io.File
import java.util.ArrayDeque
import java.util.Locale

/**
 * Privacy-safe latency monitor. It stores only elapsed-time measurements,
 * route, app version and ASR model name. No transcript or audio is accepted.
 */
object PerfMonitor {
    private const val MAX_RECORDS = 200
    private const val MODEL_NAME = "GigaAM-v4 CTC INT8"
    private val lock = Any()
    private val completed = ArrayDeque<Trace>()
    private var active: Trace? = null
    private var appVersion = "unknown"

    private val eventOrder = listOf(
        "speech_end", "vad_segment", "asr_done", "intent_done", "action_done",
        "tts_requested", "tts_first_audio", "ai_request", "ai_first_token", "ai_first_audio"
    )

    private data class Trace(
        var route: String,
        val startedAtNanos: Long,
        val marks: MutableMap<String, Long> = linkedMapOf()
    )

    data class Percentiles(val count: Int, val p50Ms: Double, val p95Ms: Double)

    fun initialize(context: Context) {
        appVersion = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "unknown"
        }.getOrDefault("unknown")
    }

    fun begin(route: String = "local") = synchronized(lock) {
        active = Trace(route = route, startedAtNanos = SystemClock.elapsedRealtimeNanos())
        active?.marks?.put("speech_end", active!!.startedAtNanos)
    }

    fun setRoute(route: String) = synchronized(lock) {
        active?.route = if (route == "cloud") "cloud" else "local"
    }

    fun mark(event: String) = synchronized(lock) {
        if (event !in eventOrder) return
        val trace = active ?: return
        trace.marks.putIfAbsent(event, SystemClock.elapsedRealtimeNanos())
        if (event == "tts_first_audio") finishLocked()
    }

    fun finish() = synchronized(lock) { finishLocked() }

    private fun finishLocked() {
        val trace = active ?: return
        if (trace.marks.size >= 2) {
            if (completed.size == MAX_RECORDS) completed.removeFirst()
            completed.addLast(trace.copy(marks = trace.marks.toMap().toMutableMap()))
        }
        active = null
    }

    fun recordCount(): Int = synchronized(lock) { completed.size }

    fun percentiles(route: String, from: String, to: String): Percentiles {
        val values = synchronized(lock) {
            completed.filter { it.route == route }
                .mapNotNull { trace ->
                    val start = trace.marks[from] ?: return@mapNotNull null
                    val end = trace.marks[to] ?: return@mapNotNull null
                    if (end < start) null else (end - start) / 1_000_000.0
                }
        }
        return Percentiles(values.size, percentile(values, 0.50), percentile(values, 0.95))
    }

    fun percentile(values: List<Double>, quantile: Double): Double {
        if (values.isEmpty()) return 0.0
        val sorted = values.sorted()
        val index = kotlin.math.ceil((quantile.coerceIn(0.0, 1.0) * sorted.size)).toInt()
            .coerceIn(1, sorted.size) - 1
        return sorted[index]
    }

    fun csv(): String = synchronized(lock) {
        val columns = listOf("route", "app_version", "asr_model") + eventOrder.map { "${it}_ms" }
        buildString {
            append(columns.joinToString(",")).append('\n')
            completed.forEach { trace ->
                val origin = trace.marks["speech_end"] ?: trace.startedAtNanos
                val fields = mutableListOf(trace.route, csvCell(appVersion), csvCell(MODEL_NAME))
                eventOrder.forEach { event ->
                    val time = trace.marks[event]
                    fields += if (time == null) "" else String.format(Locale.US, "%.3f", (time - origin) / 1_000_000.0)
                }
                append(fields.joinToString(",")).append('\n')
            }
        }
    }

    fun exportAndShare(context: Context): File {
        val directory = File(context.filesDir, "performance").apply { mkdirs() }
        val file = File(directory, "baz-performance.csv")
        file.writeText(csv(), Charsets.UTF_8)
        val uri: Uri = FileProvider.getUriForFile(
            context, context.packageName + ".fileprovider", file
        )
        val share = Intent(Intent.ACTION_SEND).apply {
            type = "text/csv"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(share, "Экспорт производительности БАЗ"))
        return file
    }

    private fun csvCell(value: String): String =
        "\"" + value.replace("\"", "\"\"").replace("\n", " ") + "\""
}
