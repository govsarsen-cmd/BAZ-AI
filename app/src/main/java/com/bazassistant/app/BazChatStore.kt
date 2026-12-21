package com.bazassistant.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class BazChatMessage(
    val role: String,
    val content: String,
    val timestamp: Long = System.currentTimeMillis(),
    val searchSuggestionsHtml: String? = null
)

data class BazChatConversation(
    val id: String,
    var title: String,
    var updatedAt: Long,
    val messages: MutableList<BazChatMessage> = mutableListOf()
)

/** Small local chat archive. Messages stay in app-private SharedPreferences. */
object BazChatStore {
    private const val PREFS = "baz_chat_store"
    private const val KEY_CONVERSATIONS = "conversations"
    private const val KEY_ACTIVE = "active_conversation"

    fun load(context: Context): MutableList<BazChatConversation> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_CONVERSATIONS, null) ?: return mutableListOf()
        return try {
            val array = JSONArray(raw)
            MutableList(array.length()) { index ->
                val item = array.getJSONObject(index)
                val messagesJson = item.optJSONArray("messages") ?: JSONArray()
                val messages = MutableList(messagesJson.length()) { messageIndex ->
                    val message = messagesJson.getJSONObject(messageIndex)
                    BazChatMessage(
                        role = message.optString("role", "assistant"),
                        content = message.optString("content", ""),
                        timestamp = message.optLong("timestamp", System.currentTimeMillis()),
                        searchSuggestionsHtml = message.optString("searchSuggestionsHtml")
                            .takeIf { it.isNotBlank() }
                    )
                }
                BazChatConversation(
                    id = item.optString("id", UUID.randomUUID().toString()),
                    title = item.optString("title", "Новый диалог"),
                    updatedAt = item.optLong("updatedAt", System.currentTimeMillis()),
                    messages = messages
                )
            }.filter { it.messages.isNotEmpty() }.toMutableList()
        } catch (_: Exception) {
            mutableListOf()
        }
    }

    fun save(context: Context, conversations: List<BazChatConversation>, activeId: String?) {
        val array = JSONArray()
        conversations.sortedByDescending { it.updatedAt }.take(20).forEach { conversation ->
            val messages = JSONArray()
            val recentMessages = conversation.messages.takeLast(60)
            recentMessages.forEachIndexed { messageIndex, message ->
                messages.put(
                    JSONObject()
                        .put("role", message.role)
                        .put("content", message.content)
                        .put("timestamp", message.timestamp)
                        .put("searchSuggestionsHtml", if (messageIndex == recentMessages.lastIndex) message.searchSuggestionsHtml.orEmpty() else "")
                )
            }
            array.put(
                JSONObject()
                    .put("id", conversation.id)
                    .put("title", conversation.title)
                    .put("updatedAt", conversation.updatedAt)
                    .put("messages", messages)
            )
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_CONVERSATIONS, array.toString())
            .putString(KEY_ACTIVE, activeId)
            .apply()
    }

    fun activeId(context: Context): String? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_ACTIVE, null)

    fun newConversation(): BazChatConversation =
        BazChatConversation(UUID.randomUUID().toString(), "Новый диалог", System.currentTimeMillis())
}
