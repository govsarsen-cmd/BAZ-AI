package com.bazassistant.app.commands

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

data class LocalNote(
    val title: String,
    val body: String,
    val updatedAt: Long
)

/** Stores notes only in this app's private SharedPreferences. No network access. */
class LocalNotesStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @Synchronized
    fun create(titleRaw: String, bodyRaw: String): Boolean {
        val title = titleRaw.trim().take(MAX_TITLE)
        val body = bodyRaw.trim().take(MAX_BODY)
        if (title.isBlank() || body.isBlank()) return false
        val notes = readAll().toMutableList()
        if (notes.any { it.title.equals(title, ignoreCase = true) }) return false
        if (notes.size >= MAX_NOTES) return false
        notes += LocalNote(title, body, System.currentTimeMillis())
        writeAll(notes)
        return true
    }

    @Synchronized
    fun append(titleRaw: String, textRaw: String): Boolean {
        val note = findExact(titleRaw) ?: return false
        val addition = textRaw.trim()
        if (addition.isBlank() || note.body.length + addition.length + 1 > MAX_BODY) return false
        val notes = readAll().toMutableList()
        val index = notes.indexOfFirst { it.title.equals(note.title, ignoreCase = true) }
        if (index < 0) return false
        notes[index] = note.copy(body = note.body + "\n" + addition, updatedAt = System.currentTimeMillis())
        writeAll(notes)
        return true
    }

    @Synchronized
    fun findExact(titleRaw: String): LocalNote? {
        val query = titleRaw.trim()
        return readAll().firstOrNull { it.title.equals(query, ignoreCase = true) }
    }

    @Synchronized
    fun search(queryRaw: String): List<LocalNote> {
        val query = queryRaw.trim().lowercase(Locale.ROOT)
        if (query.isBlank()) return emptyList()
        return readAll().filter {
            it.title.lowercase(Locale.ROOT).contains(query) ||
                it.body.lowercase(Locale.ROOT).contains(query)
        }.take(10)
    }

    @Synchronized
    fun list(): List<LocalNote> = readAll().sortedByDescending { it.updatedAt }

    @Synchronized
    fun delete(titleRaw: String): Boolean {
        val title = titleRaw.trim()
        val notes = readAll().toMutableList()
        val removed = notes.removeAll { it.title.equals(title, ignoreCase = true) }
        if (removed) writeAll(notes)
        return removed
    }

    fun requestDelete(title: String) {
        prefs.edit()
            .putString(KEY_PENDING_TITLE, title.trim())
            .putLong(KEY_PENDING_AT, System.currentTimeMillis())
            .apply()
    }

    fun confirmPendingDelete(title: String): Boolean {
        val pending = prefs.getString(KEY_PENDING_TITLE, null)
        val requestedAt = prefs.getLong(KEY_PENDING_AT, 0L)
        val valid = !pending.isNullOrBlank() &&
            pending.equals(title.trim(), ignoreCase = true) &&
            System.currentTimeMillis() - requestedAt <= DELETE_CONFIRM_WINDOW_MS
        clearPendingDelete()
        return valid && delete(title)
    }

    fun clearPendingDelete() {
        prefs.edit().remove(KEY_PENDING_TITLE).remove(KEY_PENDING_AT).apply()
    }

    private fun readAll(): List<LocalNote> = runCatching {
        val array = JSONArray(prefs.getString(KEY_NOTES, "[]") ?: "[]")
        (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            val title = item.optString("title").trim()
            val body = item.optString("body")
            if (title.isBlank()) null
            else LocalNote(title, body, item.optLong("updatedAt", 0L))
        }
    }.getOrDefault(emptyList())

    private fun writeAll(notes: List<LocalNote>) {
        val array = JSONArray()
        notes.forEach { note ->
            array.put(JSONObject()
                .put("title", note.title)
                .put("body", note.body)
                .put("updatedAt", note.updatedAt))
        }
        prefs.edit().putString(KEY_NOTES, array.toString()).apply()
    }

    companion object {
        private const val PREFS = "baz_local_notes"
        private const val KEY_NOTES = "notes_json"
        private const val KEY_PENDING_TITLE = "pending_delete_title"
        private const val KEY_PENDING_AT = "pending_delete_at"
        private const val MAX_TITLE = 64
        private const val MAX_BODY = 4_000
        private const val MAX_NOTES = 100
        private const val DELETE_CONFIRM_WINDOW_MS = 60_000L
    }
}
