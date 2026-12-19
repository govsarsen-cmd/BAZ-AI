package com.bazassistant.app.commands

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

data class LocalRoutine(
    val name: String,
    val steps: List<String>,
    val updatedAt: Long
)

/** Stores voice-created routines. Only the engine's allow-list may be appended. */
class LocalRoutineStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @Synchronized
    fun create(nameRaw: String): Boolean {
        val name = cleanName(nameRaw)
        if (name.isBlank()) return false
        val routines = readAll().toMutableList()
        if (routines.any { it.name.equals(name, ignoreCase = true) }) return false
        if (routines.size >= MAX_ROUTINES) return false
        routines += LocalRoutine(name, emptyList(), System.currentTimeMillis())
        writeAll(routines)
        return true
    }

    @Synchronized
    fun addStep(nameRaw: String, commandRaw: String): Boolean {
        val routine = find(nameRaw) ?: return false
        val command = commandRaw.trim().take(MAX_STEP_LENGTH)
        if (command.isBlank() || routine.steps.size >= MAX_STEPS) return false
        val routines = readAll().toMutableList()
        val index = routines.indexOfFirst { it.name.equals(routine.name, ignoreCase = true) }
        if (index < 0) return false
        routines[index] = routine.copy(
            steps = routine.steps + command,
            updatedAt = System.currentTimeMillis()
        )
        writeAll(routines)
        return true
    }

    @Synchronized
    fun find(nameRaw: String): LocalRoutine? =
        readAll().firstOrNull { it.name.equals(nameRaw.trim(), ignoreCase = true) }

    @Synchronized
    fun list(): List<LocalRoutine> = readAll().sortedBy { it.name.lowercase(Locale.ROOT) }

    private fun cleanName(raw: String): String =
        raw.trim().replace(Regex("\\s+"), " ").take(MAX_NAME_LENGTH)

    private fun readAll(): List<LocalRoutine> = runCatching {
        val array = JSONArray(prefs.getString(KEY_ROUTINES, "[]") ?: "[]")
        (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            val name = item.optString("name").trim()
            if (name.isBlank()) return@mapNotNull null
            val stepsArray = item.optJSONArray("steps") ?: JSONArray()
            val steps = (0 until stepsArray.length())
                .map { stepsArray.optString(it) }
                .filter { it.isNotBlank() }
                .take(MAX_STEPS)
            LocalRoutine(name, steps, item.optLong("updatedAt", 0L))
        }
    }.getOrDefault(emptyList())

    private fun writeAll(routines: List<LocalRoutine>) {
        val array = JSONArray()
        routines.forEach { routine ->
            val steps = JSONArray()
            routine.steps.forEach { steps.put(it) }
            array.put(JSONObject()
                .put("name", routine.name)
                .put("steps", steps)
                .put("updatedAt", routine.updatedAt))
        }
        prefs.edit().putString(KEY_ROUTINES, array.toString()).apply()
    }

    companion object {
        private const val PREFS = "baz_local_routines"
        private const val KEY_ROUTINES = "routines_json"
        private const val MAX_NAME_LENGTH = 48
        private const val MAX_STEP_LENGTH = 180
        private const val MAX_ROUTINES = 30
        private const val MAX_STEPS = 6
    }
}
