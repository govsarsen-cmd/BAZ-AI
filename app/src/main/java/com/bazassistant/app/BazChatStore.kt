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

        var needsRewrite = false
        val loaded = try {
            val array = JSONArray(raw)
            if (array.length() > MAX_CONVERSATIONS) needsRewrite = true

            // save() sorts newest first, so keep the first bounded page of legacy data.
            val conversationEnd = minOf(array.length(), MAX_CONVERSATIONS)
            val conversations = mutableListOf<BazChatConversation>()

            for (index in 0 until conversationEnd) {
                val item = array.optJSONObject(index)
                if (item == null) {
                    needsRewrite = true
                    continue
                }

                val messagesJson = item.optJSONArray("messages") ?: JSONArray().also {
                    needsRewrite = true
                }
                if (messagesJson.length() > MAX_MESSAGES_PER_CONVERSATION) needsRewrite = true

                val messageStart = (messagesJson.length() - MAX_MESSAGES_PER_CONVERSATION)
                    .coerceAtLeast(0)
                val messages = mutableListOf<BazChatMessage>()

                for (messageIndex in messageStart until messagesJson.length()) {
                    val message = messagesJson.optJSONObject(messageIndex)
                    if (message == null) {
                        needsRewrite = true
                        continue
                    }

                    val originalContent = message.optString("content", "")
                    val boundedContent = originalContent.take(MAX_MESSAGE_CHARS)
                    val safeContent = if (AiPrivacy.looksSensitive(boundedContent)) {
                        REDACTED_MESSAGE
                    } else {
                        boundedContent
                    }
                    if (safeContent != originalContent) needsRewrite = true

                    val originalSuggestions = message.optString("searchSuggestionsHtml")
                    val safeSuggestions = originalSuggestions.takeIf { it.isNotBlank() }
                        ?.let(AiGroundingFormatter::sanitizeSearchSuggestionsHtml).orEmpty()
                    if (safeSuggestions != originalSuggestions) needsRewrite = true

                    val originalRole = message.optString("role", "assistant")
                    val safeRole = originalRole.takeIf { it == "user" || it == "assistant" } ?: "assistant"
                    if (safeRole != originalRole) needsRewrite = true

                    messages += BazChatMessage(
                        role = safeRole,
                        content = safeContent,
                        timestamp = message.optLong("timestamp", System.currentTimeMillis()),
                        searchSuggestionsHtml = safeSuggestions.takeIf { it.isNotBlank() }
                    )
                }

                if (messages.isEmpty()) {
                    needsRewrite = true
                    continue
                }

                val originalTitle = item.optString("title", "Новый диалог")
                val safeTitle = originalTitle
                    .replace(Regex("""\s+"""), " ")
                    .take(MAX_TITLE_CHARS)
                    .let { if (AiPrivacy.looksSensitive(it)) "Локальный запрос" else it }
                    .ifBlank { "Новый диалог" }
                if (safeTitle != originalTitle) needsRewrite = true

                val originalId = item.optString("id", "")
                val safeId = originalId.ifBlank {
                    needsRewrite = true
                    UUID.randomUUID().toString()
                }

                conversations += BazChatConversation(
                    id = safeId,
                    title = safeTitle,
                    updatedAt = item.optLong("updatedAt", System.currentTimeMillis()),
                    messages = messages
                )
            }

            conversations.sortedByDescending { it.updatedAt }.toMutableList()
        } catch (_: Exception) {
            return mutableListOf()
        }

        // Rewrite redactions, size limits and sanitized remote markup back to disk.
        if (needsRewrite) {
            val safeActiveId = activeId(context)?.takeIf { id -> loaded.any { it.id == id } }
            save(context, loaded, safeActiveId)
        }
        return loaded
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
