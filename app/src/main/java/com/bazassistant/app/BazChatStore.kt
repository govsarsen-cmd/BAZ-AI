package com.bazassistant.app

import android.content.Context
import com.bazassistant.app.ai.AiGroundingFormatter
import com.bazassistant.app.ai.AiPrivacy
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
    private const val MAX_MESSAGE_CHARS = 20_000
    private const val MAX_TITLE_CHARS = 36
    private const val MAX_CONVERSATIONS = 20
    private const val MAX_MESSAGES_PER_CONVERSATION = 60
    private const val REDACTED_MESSAGE =
        "[Сообщение скрыто: обнаружены потенциальные личные или секретные данные]"

    fun load(context: Context): MutableList<BazChatConversation> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_CONVERSATIONS, null) ?: return mutableListOf()
        return try {
            var needsRewrite = false
            val array = JSONArray(raw)
            if (array.length() > 20) needsRewrite = true
            val parsed = MutableList(array.length()) { index ->
                val item = array.getJSONObject(index)
                val messagesJson = item.optJSONArray("messages") ?: JSONArray()
                if (messagesJson.length() > 60) needsRewrite = true
                val messages = MutableList(messagesJson.length()) { messageIndex ->
                    val message = messagesJson.getJSONObject(messageIndex)
                    val rawContent = message.optString("content", "")
                    val boundedContent = rawContent.take(MAX_MESSAGE_CHARS)
                    if (boundedContent != rawContent) needsRewrite = true
                    val safeContent = if (AiPrivacy.looksSensitive(boundedContent)) {
                        needsRewrite = true
                        REDACTED_MESSAGE
                    } else {
                        boundedContent
                    }

                    val rawSuggestions = message.optString("searchSuggestionsHtml")
                    val suggestions = rawSuggestions
                        .takeIf { it.isNotBlank() }
                        ?.let(AiGroundingFormatter::sanitizeSearchSuggestionsHtml)
                    if (rawSuggestions.isNotBlank() && suggestions != rawSuggestions) {
                        needsRewrite = true
                    }

                    val rawRole = message.optString("role", "assistant")
                    val safeRole = rawRole.takeIf { it == "user" || it == "assistant" } ?: "assistant"
                    if (safeRole != rawRole) needsRewrite = true

                    BazChatMessage(
                        role = safeRole,
                        content = safeContent,
                        timestamp = message.optLong("timestamp", System.currentTimeMillis()),
                        searchSuggestionsHtml = suggestions
                    )
                }

                val rawTitle = item.optString("title", "Новый диалог")
                val boundedTitle = rawTitle.replace(Regex("\\s+"), " ").take(MAX_TITLE_CHARS)
                val safeTitle = if (AiPrivacy.looksSensitive(boundedTitle)) {
                    "Локальный запрос"
                } else {
                    boundedTitle.ifBlank { "Новый диалог" }
                }
                if (safeTitle != rawTitle) needsRewrite = true

                BazChatConversation(
                    id = item.optString("id", UUID.randomUUID().toString()),
                    title = safeTitle,
                    updatedAt = item.optLong("updatedAt", System.currentTimeMillis()),
                    messages = messages
                )
            }.filter { it.messages.isNotEmpty() }.toMutableList()

            if (parsed.size != array.length()) needsRewrite = true
            if (needsRewrite) {
                val currentActive = activeId(context)?.takeIf { id -> parsed.any { it.id == id } }
                save(context, parsed, currentActive)
            }
            parsed
        } catch (_: Exception) {
            mutableListOf()
        }
    }

    fun save(context: Context, conversations: List<BazChatConversation>, activeId: String?) {
        val array = JSONArray()
        conversations.sortedByDescending { it.updatedAt }.take(MAX_CONVERSATIONS).forEach { conversation ->
            val messages = JSONArray()
            val recentMessages = conversation.messages.takeLast(MAX_MESSAGES_PER_CONVERSATION)
            recentMessages.forEachIndexed { messageIndex, message ->
                messages.put(
                    JSONObject()
                        .put("role", message.role)
                        .put(
                            "content",
                            if (AiPrivacy.looksSensitive(message.content)) REDACTED_MESSAGE
                            else message.content.take(MAX_MESSAGE_CHARS)
                        )
                        .put("timestamp", message.timestamp)
                        .put(
                            "searchSuggestionsHtml",
                            if (messageIndex == recentMessages.lastIndex) {
                                message.searchSuggestionsHtml
                                    ?.let(AiGroundingFormatter::sanitizeSearchSuggestionsHtml)
                                    .orEmpty()
                            } else ""
                        )
                )
            }
            array.put(
                JSONObject()
                    .put("id", conversation.id)
                    .put(
                        "title",
                        conversation.title.take(MAX_TITLE_CHARS)
                            .let { if (AiPrivacy.looksSensitive(it)) "Локальный запрос" else it }
                    )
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
