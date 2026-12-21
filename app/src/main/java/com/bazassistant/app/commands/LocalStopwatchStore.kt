package com.bazassistant.app.commands

import android.content.Context
import android.os.SystemClock
import org.json.JSONArray

data class StopwatchSnapshot(
    val running: Boolean,
    val elapsedMs: Long,
    val laps: List<Long>
)

/** Stopwatch state survives Activity recreation and process restarts. */
class LocalStopwatchStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @Synchronized
    fun start(): Boolean {
        if (prefs.getBoolean(KEY_RUNNING, false)) {
            currentElapsed()
            if (prefs.getBoolean(KEY_RUNNING, false)) return false
        }
        val accumulated = prefs.getLong(KEY_ACCUMULATED, 0L)
        prefs.edit()
            .putBoolean(KEY_RUNNING, true)
            .putLong(KEY_STARTED_AT, SystemClock.elapsedRealtime())
            // A resumed stopwatch starts a new lap split after the paused interval.
            .putLong(KEY_LAST_LAP, accumulated)
            .apply()
        return true
    }

    @Synchronized
    fun stop(): Long? {
        if (!prefs.getBoolean(KEY_RUNNING, false)) return null
        val elapsed = currentElapsed()
        prefs.edit()
            .putBoolean(KEY_RUNNING, false)
            .putLong(KEY_ACCUMULATED, elapsed)
            .putLong(KEY_LAST_LAP, elapsed)
            .remove(KEY_STARTED_AT)
            .apply()
        return elapsed
    }

    @Synchronized
    fun lap(): Long? {
        if (!prefs.getBoolean(KEY_RUNNING, false)) return null
        val elapsed = currentElapsed()
        if (!prefs.getBoolean(KEY_RUNNING, false)) return null
        val laps = readLaps().toMutableList()
        if (laps.size >= MAX_LAPS) return null
        val previousLap = prefs.getLong(KEY_LAST_LAP, 0L)
        val split = (elapsed - previousLap).coerceAtLeast(0L)
        laps += split
        writeLaps(laps)
        prefs.edit().putLong(KEY_LAST_LAP, elapsed).apply()
        return split
    }

    @Synchronized
    fun reset() {
        prefs.edit()
            .putBoolean(KEY_RUNNING, false)
            .putLong(KEY_ACCUMULATED, 0L)
            .remove(KEY_STARTED_AT)
            .putLong(KEY_LAST_LAP, 0L)
            .putString(KEY_LAPS, "[]")
            .apply()
    }

    @Synchronized
    fun snapshot(): StopwatchSnapshot {
        val elapsed = currentElapsed()
        return StopwatchSnapshot(
            running = prefs.getBoolean(KEY_RUNNING, false),
            elapsedMs = elapsed,
            laps = readLaps()
        )
    }

    private fun currentElapsed(): Long {
        val accumulated = prefs.getLong(KEY_ACCUMULATED, 0L)
        if (!prefs.getBoolean(KEY_RUNNING, false)) return accumulated
        val startedAt = prefs.getLong(KEY_STARTED_AT, 0L)
        if (startedAt <= 0L) {
            // Recover from a partial/corrupt saved state so the stopwatch can be started again.
            prefs.edit().putBoolean(KEY_RUNNING, false).remove(KEY_STARTED_AT).apply()
            return accumulated
        }
        val now = SystemClock.elapsedRealtime()
        if (now < startedAt) {
            // A reboot resets elapsedRealtime; stop the old run safely.
            prefs.edit().putBoolean(KEY_RUNNING, false).remove(KEY_STARTED_AT).apply()
            return accumulated
        }
        return accumulated + (now - startedAt)
    }

    private fun readLaps(): List<Long> = runCatching {
        val array = JSONArray(prefs.getString(KEY_LAPS, "[]") ?: "[]")
        (0 until array.length()).mapNotNull { index ->
            array.optLong(index).takeIf { it >= 0L }
        }
    }.getOrDefault(emptyList())

    private fun writeLaps(laps: List<Long>) {
        val array = JSONArray()
        laps.forEach { array.put(it) }
        prefs.edit().putString(KEY_LAPS, array.toString()).apply()
    }

    companion object {
        private const val PREFS = "baz_local_stopwatch"
        private const val KEY_RUNNING = "running"
        private const val KEY_STARTED_AT = "started_at"
        private const val KEY_ACCUMULATED = "accumulated_ms"
        private const val KEY_LAPS = "laps"
        private const val KEY_LAST_LAP = "last_lap_ms"
        private const val MAX_LAPS = 100
    }
}
