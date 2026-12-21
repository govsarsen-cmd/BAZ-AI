package com.bazassistant.app.commands

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer
import java.util.Locale

data class CustomVoiceCommand(
    val phrase: String,
    val steps: List<String>,
    val updatedAt: Long
)

/** User-defined trigger phrases and allow-listed local command steps. */
class CustomVoiceCommandStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @Synchronized
    fun save(phraseRaw: String, stepsRaw: List<String>): Boolean {
        if (phraseRaw.length > MAX_PHRASE_LENGTH * 4 || stepsRaw.size > MAX_STEPS) return false
        val phrase = normalize(phraseRaw)
        val steps = stepsRaw.map { it.trim() }.filter { it.isNotBlank() }
        if (phrase.length !in 3..MAX_PHRASE_LENGTH ||
            steps.isEmpty() ||
            steps.size > MAX_STEPS ||
            steps.any { it.length > MAX_STEP_LENGTH }
        ) return false
        val commands = readAll().toMutableList()
        val index = commands.indexOfFirst { normalize(it.phrase) == phrase }
        val command = CustomVoiceCommand(phrase, steps, System.currentTimeMillis())
        if (index >= 0) commands[index] = command
        else {
            if (commands.size >= MAX_COMMANDS) return false
            commands += command
        }
        writeAll(commands)
        return true
    }

    @Synchronized
    fun findMatching(rawPhrase: String): CustomVoiceCommand? {
        val phrase = normalize(rawPhrase)
        return if (phrase.isBlank()) null else readAll().firstOrNull { normalize(it.phrase) == phrase }
    }

    @Synchronized
    fun list(): List<CustomVoiceCommand> = readAll().sortedBy { it.phrase }

    @Synchronized
    fun delete(phraseRaw: String): Boolean {
        val phrase = normalize(phraseRaw)
        val commands = readAll()
        val updated = commands.filterNot { normalize(it.phrase) == phrase }
        if (updated.size == commands.size) return false
        writeAll(updated)
        return true
    }

    private fun readAll(): List<CustomVoiceCommand> = runCatching {
        val raw = prefs.getString(KEY_COMMANDS, "[]") ?: "[]"
        if (raw.length > MAX_STORAGE_CHARS) return@runCatching emptyList()
        val array = JSONArray(raw)
        (0 until array.length()).mapNotNull { i ->
            val item = array.optJSONObject(i) ?: return@mapNotNull null
            val phrase = item.optString("phrase").trim()
            val stepsArray = item.optJSONArray("steps") ?: JSONArray()
            val steps = (0 until stepsArray.length()).map { stepsArray.optString(it) }
                .filter { it.isNotBlank() && it.length <= MAX_STEP_LENGTH }.take(MAX_STEPS)
            if (phrase.length !in 3..MAX_PHRASE_LENGTH || steps.isEmpty()) null
            else CustomVoiceCommand(phrase, steps, item.optLong("updatedAt"))
        }.take(MAX_COMMANDS)
    }.getOrDefault(emptyList())

    private fun writeAll(commands: List<CustomVoiceCommand>) {
        val array = JSONArray()
        commands.forEach { command ->
            val steps = JSONArray()
            command.steps.forEach { steps.put(it) }
            array.put(JSONObject()
                .put("phrase", command.phrase)
                .put("steps", steps)
                .put("updatedAt", command.updatedAt))
        }
        prefs.edit().putString(KEY_COMMANDS, array.toString()).apply()
    }

    private fun normalize(raw: String): String =
        Normalizer.normalize(raw, Normalizer.Form.NFKC)
            .lowercase(Locale.ROOT)
            .replace('ё', 'е')
            .replace(Regex("[^\\p{L}\\p{N}\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

    companion object {
        private const val PREFS = "baz_custom_voice_commands"
        private const val KEY_COMMANDS = "commands_json"
        private const val MAX_COMMANDS = 30
        private const val MAX_STEPS = 6
        private const val MAX_STEP_LENGTH = 180
        private const val MAX_PHRASE_LENGTH = 72
        private const val MAX_STORAGE_CHARS = 64_000
    }
}
