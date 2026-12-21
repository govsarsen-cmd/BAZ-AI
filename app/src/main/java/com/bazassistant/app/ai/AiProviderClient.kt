package com.bazassistant.app.ai

import android.content.Context
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.dnsoverhttps.DnsOverHttps
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

data class AiChatMessage(val role: String, val content: String)

/**
 * Limits the amount of user-controlled text sent to cloud providers and prevents
 * sensitive or unsupported history entries from bypassing the UI privacy checks.
 */
internal object AiRequestPolicy {
    const val MAX_USER_MESSAGE_CHARS = 20_000
    const val MAX_HISTORY_MESSAGES = 12
    const val MAX_HISTORY_MESSAGE_CHARS = 8_000
    const val MAX_HISTORY_TOTAL_CHARS = 32_000

    fun isUserMessageAllowed(message: String): Boolean =
        message.isNotBlank() &&
            message.length <= MAX_USER_MESSAGE_CHARS &&
            !AiPrivacy.looksSensitive(message)

    fun sanitizeHistory(history: List<AiChatMessage>): List<AiChatMessage> {
        val eligible = history.asSequence()
            .filter { it.role == "user" || it.role == "assistant" }
            .filter {
                it.content.isNotBlank() &&
                    it.content.length <= MAX_HISTORY_MESSAGE_CHARS * 4 &&
                    !AiPrivacy.looksSensitive(it.content)
            }
            .toList()
            .takeLast(MAX_HISTORY_MESSAGES)

        if (eligible.isEmpty()) return emptyList()

        // Share the total budget across the selected messages instead of letting
        // the newest four long messages erase the rest of the conversation.
        val perMessageBudget = minOf(
            MAX_HISTORY_MESSAGE_CHARS,
            MAX_HISTORY_TOTAL_CHARS / eligible.size
        )
        return eligible.mapNotNull { item ->
            val content = item.content.take(perMessageBudget)
            content.takeIf { it.isNotBlank() }?.let { AiChatMessage(item.role, it) }
        }
    }
}

interface AiProviderStreamListener {
    fun onDelta(text: String)
    fun onComplete()
    fun onError(message: String)
    fun onGrounding(
        sources: List<AiGroundingSource>,
        searchQueries: List<String>,
        searchSuggestionsHtml: String? = null
    ) = Unit
}

/**
 * Common OpenAI-compatible streaming transport for Groq, Gemini, Cloudflare Workers AI,
 * and OpenRouter. Requests are never retried or silently rerouted.
 */
class AiProviderClient(context: Context? = null) {
    private val appContext = context?.applicationContext
    // Keep at most two active network streams and eight pending requests. A bounded
    // queue prevents repeated UI/voice requests from retaining an unbounded backlog.
    private val executor = ThreadPoolExecutor(
        2,
        2,
        0L,
        TimeUnit.MILLISECONDS,
        ArrayBlockingQueue(8),
        ThreadPoolExecutor.AbortPolicy()
    )

    private fun baseHttpBuilder() = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .callTimeout(90, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)

    private val systemHttpDelegate = lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        baseHttpBuilder().build()
    }

    private val dnsBootstrapDelegate = lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .callTimeout(20, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .build()
    }

    private val dohHttpDelegate = lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        val doh = DnsOverHttps.Builder()
            .client(dnsBootstrapDelegate.value)
            .url("https://dns.bezmezhau.com/dns-query".toHttpUrl())
            .build()
        baseHttpBuilder().dns(doh).build()
    }

    /** Resolve the user's DNS preference for every new request, not just the first one. */
    private fun currentHttpClient(): OkHttpClient =
        if (appContext != null && AiProviderSettings.isBezmezhauDnsEnabled(appContext)) {
            dohHttpDelegate.value
        } else {
            systemHttpDelegate.value
        }

    fun stream(
        provider: AiProvider,
        model: String,
        credentials: AiProviderCredentials,
        history: List<AiChatMessage>,
        userMessage: String,
        listener: AiProviderStreamListener,
        maxTokens: Int = 512,
        systemPrompt: String? = null
    ): Call {
        val context = appContext
            ?: throw IllegalStateException("Облачные запросы требуют настроек приватности устройства.")
        if (!AiPrivacy.isCloudTextAllowed(context)) {
            throw IllegalStateException("Облачный ИИ отключён в настройках приватности.")
        }
        require(credentials.apiKey.isNotBlank()) { "Для ${provider.displayName} нужен API-ключ." }
        require(AiRequestPolicy.isUserMessageAllowed(userMessage)) {
            "Этот текст пустой, слишком длинный или может содержать личные/секретные данные. Он не отправлен в облако."
        }
        val safeHistory = AiRequestPolicy.sanitizeHistory(history)

        require(model in provider.models) { "Выбранная модель не поддерживается настройками БАЗ." }
        if (provider.requiresAccountId && credentials.accountId.isNullOrBlank()) {
            throw IllegalArgumentException("Для Cloudflare нужен Account ID.")
        }

        if (provider == AiProvider.GEMINI && appContext != null &&
            AiProviderSettings.isGeminiGoogleSearchEnabled(appContext)
        ) {
            return streamGeminiWithGoogleSearch(
                model, credentials, safeHistory, userMessage, listener, maxTokens, systemPrompt
            )
        }

        val messages = JSONArray()
        messages.put(
            JSONObject()
                .put("role", "system")
                .put(
                    "content",
                    systemPrompt ?: (
                        appContext?.let { AiPersonaSettings.systemPrompt(it) }
                            ?: AiPersonaSettings.defaultSystemPrompt()
                    )
                )
        )
        safeHistory.forEach { item ->
            if (item.role == "user" || item.role == "assistant") {
                messages.put(JSONObject().put("role", item.role).put("content", item.content))
            }
        }
        messages.put(JSONObject().put("role", "user").put("content", userMessage))

        val tokenLimitField = if (
            provider == AiProvider.CLOUDFLARE || provider == AiProvider.GROQ
        ) {
            "max_completion_tokens"
        } else {
            "max_tokens"
        }
        val payload = JSONObject()
            .put("model", model)
            .put("stream", true)
            .put("temperature", 0.65)
            .put(tokenLimitField, maxTokens.coerceIn(128, 4096))
            .put("messages", messages)

        if (provider == AiProvider.GROQ && model.startsWith("openai/gpt-oss-")) {
            // The chat UI only renders final text. Do not spend tokens on a reasoning
            // stream that would not be displayed; low effort keeps voice replies fast.
            payload.put("reasoning_effort", "low")
                .put("include_reasoning", false)
        } else if (provider == AiProvider.GROQ && model == "qwen/qwen3.8-27b") {
            // Qwen's instruct mode is the low-latency default for general conversation.
            payload.put("reasoning_effort", "none")
        }

        if (provider == AiProvider.CLOUDFLARE &&
            model == "@cf/google/gemma-4-26b-a4b-it"
        ) {
            // Cloudflare's Gemma 4 emits a separate reasoning stream by default.
            // Disable it for this chat UI, which displays only assistant text deltas.
            payload.put("chat_template_kwargs", JSONObject().put("enable_thinking", false))
        }

        val endpoint = when (provider) {
            AiProvider.GROQ -> "https://api.groq.com/openai/v1/chat/completions"
            AiProvider.GEMINI -> "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions"
            AiProvider.CLOUDFLARE ->
                "https://api.cloudflare.com/client/v4/accounts/${credentials.accountId}/ai/v1/chat/completions"
            AiProvider.OPENROUTER -> "https://openrouter.ai/api/v1/chat/completions"
        }

        val requestBuilder = Request.Builder()
            .url(endpoint)
            .header("Content-Type", "application/json")
            .header("Accept", "text/event-stream")
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))

        // Gemini's OpenAI-compatible endpoint expects the API key as a Bearer token.
        // x-goog-api-key is used by the native Gemini REST endpoints, not this route.
        requestBuilder.header("Authorization", "Bearer ${credentials.apiKey}")

        if (provider == AiProvider.OPENROUTER) {
            requestBuilder
                .header("HTTP-Referer", "https://github.com/govsarsen-cmd/BAZ-AI")
                .header("X-Title", "BAZ AI")
        }

        val call = currentHttpClient().newCall(requestBuilder.build())
        executor.execute {
            try {
                call.execute().use { response ->
                    if (!response.isSuccessful) {
                        val errorBody = response.body?.string()?.take(1200).orEmpty()
                        throw IOException(
                            httpError(
                                provider,
                                response.code,
                                response.header("Retry-After"),
                                errorBody,
                                credentials.apiKey
                            )
                        )
                    }

                    val source = response.body?.source()
                        ?: throw IOException("${provider.displayName} вернул пустой ответ.")

                    var receivedText = false
                    var streamFinished = false
                    val eventData = StringBuilder()

                    fun consumeEvent(rawData: String) {
                        val data = rawData.trim()
                        if (data.isEmpty()) return
                        if (data == "[DONE]") {
                            streamFinished = true
                            return
                        }

                        val json = try {
                            JSONObject(data)
                        } catch (_: Exception) {
                            throw IOException("${provider.displayName} прислал некорректное событие потокового ответа.")
                        }

                        val errorObject = json.optJSONObject("error")
                        if (errorObject != null) {
                            val detail = errorObject.optString("message")
                                .takeIf { it.isNotBlank() }
                                ?: "Подробности ошибки не предоставлены."
                            throw IOException("${provider.displayName}: ${redact(detail, credentials.apiKey)}")
                        }

                        val choices = json.optJSONArray("choices") ?: return
                        if (choices.length() == 0) return
                        val choice = choices.optJSONObject(0) ?: return
                        val delta = choice.optJSONObject("delta")
                        val content = extractContent(delta?.opt("content"))
                        if (content.isNotEmpty()) {
                            receivedText = true
                            listener.onDelta(content)
                        }

                        val finishReason = choice.opt("finish_reason")
                        if (finishReason != null &&
                            finishReason != JSONObject.NULL &&
                            finishReason.toString().isNotBlank()
                        ) {
                            streamFinished = true
                        }
                    }

                    while (!call.isCanceled() && !streamFinished) {
                        val line = source.readUtf8Line() ?: break
                        if (line.isEmpty()) {
                            if (eventData.isNotEmpty()) {
                                consumeEvent(eventData.toString())
                                eventData.setLength(0)
                            }
                            continue
                        }
                        if (line.startsWith(":")) continue // SSE comment / keep-alive
                        if (line.startsWith("data:")) {
                            if (eventData.isNotEmpty()) eventData.append('\n')
                            eventData.append(line.substring(5).trimStart())
                        }
                    }

                    // Some servers close immediately after the final data line without a blank line.
                    if (!call.isCanceled() && !streamFinished && eventData.isNotEmpty()) {
                        consumeEvent(eventData.toString())
                    }
                    if (call.isCanceled()) return@execute
                    if (!receivedText) {
                        throw IOException("${provider.displayName} не прислал текстовый ответ.")
                    }
                    if (!streamFinished) {
                        throw IOException(
                            "Потоковый ответ ${provider.displayName} оборвался до сигнала завершения. " +
                                "Полученный фрагмент не будет принят за полный ответ."
                        )
                    }
                }
                if (!call.isCanceled()) listener.onComplete()
            } catch (error: Exception) {
                if (!call.isCanceled()) {
                    val message = when (error) {
                        is java.net.SocketTimeoutException ->
                            "Истекло время ожидания ответа ${provider.displayName}."
                        is java.net.UnknownHostException ->
                            "Нет соединения с интернетом или не найден сервер ${provider.displayName}."
                        else -> redact(
                            error.message ?: "Не удалось выполнить запрос к ${provider.displayName}.",
                            credentials.apiKey
                        )
                    }
                    listener.onError(message)
                }
            }
        }
        return call
    }

    /**
     * Google Search is available through the native Gemini Interactions API, not the
     * OpenAI-compatible chat-completions endpoint. This path is opt-in and keeps the
     * API key in the x-goog-api-key header.
     */
    /**
     * Native Gemini Interactions API path with Google Search grounding.
     * The completed resource is read briefly for its citations and suggestions,
     * then deletion is attempted immediately. Google's retention rules still apply.
     */
    private fun streamGeminiWithGoogleSearch(
        model: String,
        credentials: AiProviderCredentials,
        history: List<AiChatMessage>,
        userMessage: String,
        listener: AiProviderStreamListener,
        maxTokens: Int,
        systemPrompt: String?
    ): Call {
        require(credentials.apiKey.isNotBlank()) { "Для Gemini нужен API-ключ." }

        val conversationInput = buildString {
            history.forEach { item ->
                val roleLabel = when (item.role) {
                    "user" -> "Пользователь"
                    "assistant" -> "BAZ"
                    else -> null
                } ?: return@forEach
                if (item.content.isNotBlank()) {
                    append(roleLabel)
                    append(": ")
                    append(item.content)
                    append('\n')
                }
            }
            append("Пользователь: ")
            append(userMessage)
        }

        val prompt = systemPrompt ?: appContext?.let { AiPersonaSettings.systemPrompt(it) }
            ?: AiPersonaSettings.defaultSystemPrompt()
        val payload = JSONObject()
            .put("model", model)
            .put("input", conversationInput)
            .put("system_instruction", prompt)
            .put("tools", JSONArray().put(JSONObject().put("type", "google_search")))
            .put(
                "generation_config",
                JSONObject()
                    // Gemini 3.x defaults to medium thinking. Low thinking reduces
                    // latency and leaves more of the hard output-token budget for the answer.
                    .put("thinking_level", "low")
                    .put("max_output_tokens", maxTokens.coerceIn(512, 4096))
            )
            .put("stream", true)
            .put("store", true)

        val request = Request.Builder()
            .url(GeminiInteractionsProtocol.streamingUrl())
            .header("Content-Type", "application/json")
            .header("Accept", "text/event-stream")
            .header("Api-Revision", "2026-05-20")
            .header("x-goog-api-key", credentials.apiKey)
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        val requestClient = currentHttpClient()
        val call = requestClient.newCall(request)
        executor.execute {
            var interactionId: String? = null
            // Keep grounding accumulators outside Response.use: metadata is consumed
            // after the streaming response has been closed.
            val sources = linkedMapOf<String, AiGroundingSource>()
            val searchQueries = linkedSetOf<String>()
            val suggestions = StringBuilder()
            try {
                call.execute().use { response ->
                    if (!response.isSuccessful) {
                        val errorBody = response.body?.string()?.take(1200).orEmpty()
                        throw IOException(
                            httpError(
                                AiProvider.GEMINI,
                                response.code,
                                response.header("Retry-After"),
                                errorBody,
                                credentials.apiKey
                            )
                        )
                    }

                    val source = response.body?.source()
                        ?: throw IOException("Google Gemini вернул пустой поток.")
                    val eventData = StringBuilder()
                    var eventName = ""
                    var receivedText = false
                    var completed = false

                    fun addQueries(array: JSONArray?) {
                        if (array == null) return
                        for (index in 0 until array.length()) {
                            array.optString(index).trim().take(200)
                                .takeIf { it.isNotEmpty() }?.let(searchQueries::add)
                        }
                    }

                    fun addSearchSuggestionsHtml(html: String) {
                        if (suggestions.isEmpty() && html.isNotBlank() && html.length <= 8_000) {
                            suggestions.append(html)
                        }
                    }

                    fun addSearchSuggestions(array: JSONArray?) {
                        if (array == null || suggestions.isNotEmpty()) return
                        for (index in 0 until array.length()) {
                            val item = array.optJSONObject(index) ?: continue
                            addSearchSuggestionsHtml(item.optString("search_suggestions"))
                            if (suggestions.isNotEmpty()) return
                        }
                    }

                    fun addCitations(array: JSONArray?) {
                        if (array == null) return
                        for (index in 0 until array.length()) {
                            val annotation = array.optJSONObject(index) ?: continue
                            if (annotation.optString("type") != "url_citation") continue
                            val url = annotation.optString("url").trim()
                            if (url.startsWith("https://", true) || url.startsWith("http://", true)) {
                                val title = annotation.optString("title").ifBlank { url }
                                sources[url] = AiGroundingSource(title, url)
                            }
                        }
                    }

                    fun consumeEvent(rawData: String) {
                        val data = rawData.trim()
                        if (data.isEmpty()) return
                        if (data == "[DONE]") {
                            completed = true
                            return
                        }

                        val json = try {
                            JSONObject(data)
                        } catch (_: Exception) {
                            throw IOException("Gemini Search прислал некорректное SSE-событие.")
                        }
                        val eventType = json.optString("event_type", eventName)
                        if (eventType == "interaction.created") {
                            interactionId = json.optJSONObject("interaction")
                                ?.optString("id")?.takeIf { it.isNotBlank() }
                        }
                        val errorObject = json.optJSONObject("error")
                        if (errorObject != null || eventType == "error") {
                            val detail = errorObject?.optString("message")
                                ?.takeIf { it.isNotBlank() }
                                ?: "Google Gemini сообщил об ошибке поискового запроса."
                            throw IOException("Google Gemini: " + redact(detail, credentials.apiKey))
                        }

                        val step = json.optJSONObject("step")
                        when (step?.optString("type")) {
                            "google_search_call" ->
                                addQueries(step.optJSONObject("arguments")?.optJSONArray("queries"))
                            "google_search_result" -> {
                                addSearchSuggestions(step.optJSONArray("result"))
                                addSearchSuggestionsHtml(step.optString("search_suggestions"))
                            }
                            "model_output" -> {
                                val content = step.optJSONArray("content")
                                if (content != null) {
                                    for (index in 0 until content.length()) {
                                        val block = content.optJSONObject(index) ?: continue
                                        addCitations(block.optJSONArray("annotations"))
                                    }
                                }
                            }
                        }

                        if (eventType == "step.delta") {
                            val delta = json.optJSONObject("delta")
                            when (delta?.optString("type")) {
                                "text" -> {
                                    val text = delta.optString("text")
                                    if (text.isNotEmpty()) {
                                        receivedText = true
                                        listener.onDelta(text)
                                    }
                                }
                                "google_search_call" ->
                                    GeminiGroundingMetadataParser.queriesFromSearchCallDelta(delta)
                                        .forEach(searchQueries::add)
                                "google_search_result" -> {
                                    addSearchSuggestions(delta.optJSONArray("result"))
                                    addSearchSuggestionsHtml(delta.optString("search_suggestions"))
                                }
                                "text_annotation_delta" ->
                                    addCitations(delta.optJSONArray("annotations"))
                            }
                        }
                        if (eventType == "interaction.status_update") {
                            val status = json.optString("status")
                            if (status == "failed" || status == "cancelled" || status == "incomplete") {
                                throw IOException("Google Gemini завершил поисковый запрос со статусом: " + status)
                            }
                        }
                        if (eventType == "interaction.completed") {
                            val interaction = json.optJSONObject("interaction")
                            val interactionStatus = interaction?.optString("status")
                            if (!interactionStatus.isNullOrBlank() && interactionStatus != "completed") {
                                throw IOException("Google Gemini завершил ответ со статусом: $interactionStatus")
                            }
                            val finalSteps = interaction?.optJSONArray("steps")
                            if (finalSteps != null) {
                                for (index in 0 until finalSteps.length()) {
                                    val finalStep = finalSteps.optJSONObject(index) ?: continue
                                    when (finalStep.optString("type")) {
                                        "google_search_call" ->
                                            addQueries(finalStep.optJSONObject("arguments")?.optJSONArray("queries"))
                                        "google_search_result" -> {
                                            addSearchSuggestions(finalStep.optJSONArray("result"))
                                            addSearchSuggestionsHtml(finalStep.optString("search_suggestions"))
                                        }
                                        "model_output" -> {
                                            val content = finalStep.optJSONArray("content") ?: continue
                                            for (contentIndex in 0 until content.length()) {
                                                val block = content.optJSONObject(contentIndex) ?: continue
                                                addCitations(block.optJSONArray("annotations"))
                                            }
                                        }
                                    }
                                }
                            }
                            completed = true
                        }
                        if (eventType == "interaction.failed") {
                            throw IOException("Google Gemini завершил поисковый запрос с ошибкой.")
                        }
                    }

                    while (!call.isCanceled() && !completed) {
                        val line = source.readUtf8Line() ?: break
                        if (line.isEmpty()) {
                            if (eventData.isNotEmpty()) {
                                consumeEvent(eventData.toString())
                                eventData.setLength(0)
                            }
                            eventName = ""
                            continue
                        }
                        if (line.startsWith(":")) continue
                        if (line.startsWith("event:")) {
                            eventName = line.substringAfter(':').trim()
                        } else if (line.startsWith("data:")) {
                            if (eventData.isNotEmpty()) eventData.append('\n')
                            eventData.append(line.substringAfter(':').trimStart())
                        }
                    }

                    if (!call.isCanceled() && !completed && eventData.isNotEmpty()) {
                        consumeEvent(eventData.toString())
                    }
                    if (call.isCanceled()) return@execute
                    if (!completed) {
                        throw IOException("Поток Google Gemini оборвался до завершения взаимодействия.")
                    }
                    if (!receivedText) {
                        throw IOException("Google Gemini не прислал текстовый ответ.")
                    }
                }
                if (call.isCanceled()) return@execute

                // Streaming completion contains status and usage, not assembled steps.
                // Fetch the stored Interaction for URL citations and Search Suggestions.
                val storedMetadata = interactionId?.let {
                    fetchGeminiGroundingMetadata(it, credentials.apiKey, requestClient)
                }
                storedMetadata?.sources?.forEach { sourceItem -> sources[sourceItem.url] = sourceItem }
                storedMetadata?.searchQueries?.forEach(searchQueries::add)

                if (!call.isCanceled()) {
                    listener.onGrounding(
                        sources.values.take(8),
                        searchQueries.toList().take(4),
                        storedMetadata?.searchSuggestionsHtml
                            ?: suggestions.toString().takeIf { it.isNotBlank() }
                    )
                    listener.onComplete()
                }
            } catch (error: Exception) {
                if (!call.isCanceled()) {
                    val message = when (error) {
                        is java.net.SocketTimeoutException ->
                            "Истекло время ожидания ответа Google Gemini Search."
                        is java.net.UnknownHostException ->
                            "Нет соединения с интернетом или не найден сервер Google Gemini."
                        else -> redact(
                            error.message ?: "Не удалось выполнить поиск Google через Gemini.",
                            credentials.apiKey
                        )
                    }
                    listener.onError(message)
                }
            } finally {
                // Cleanup is best-effort and must never hide the model's actual result.
                interactionId?.let { deleteGeminiInteraction(it, credentials.apiKey, requestClient) }
            }
        }
        return call
    }


    private fun fetchGeminiGroundingMetadata(
        interactionId: String,
        apiKey: String,
        requestClient: OkHttpClient
    ): AiGroundingMetadata? {
        return try {
            val url = "https://generativelanguage.googleapis.com/v1beta/interactions"
                .toHttpUrl().newBuilder().addPathSegment(interactionId).build()
            val request = Request.Builder()
                .url(url)
                .header("Api-Revision", "2026-05-20")
                .header("x-goog-api-key", apiKey)
                .get()
                .build()
            val metadataCall = requestClient.newCall(request)
            metadataCall.timeout().timeout(12, TimeUnit.SECONDS)
            metadataCall.execute().use { response ->
                if (!response.isSuccessful) return null
                val body = response.body?.string()?.takeIf { it.isNotBlank() } ?: return null
                GeminiGroundingMetadataParser.parseInteraction(JSONObject(body))
            }
        } catch (_: Exception) {
            // Search text and query deltas remain usable when citation retrieval is unavailable.
            null
        }
    }

    private fun deleteGeminiInteraction(interactionId: String, apiKey: String, requestClient: OkHttpClient) {
        try {
            val url = "https://generativelanguage.googleapis.com/v1beta/interactions"
                .toHttpUrl().newBuilder().addPathSegment(interactionId).build()
            val request = Request.Builder()
                .url(url)
                .header("Api-Revision", "2026-05-20")
                .header("x-goog-api-key", apiKey)
                .delete()
                .build()
            val deleteCall = requestClient.newCall(request)
            deleteCall.timeout().timeout(8, TimeUnit.SECONDS)
            deleteCall.execute().use { /* best-effort cleanup */ }
        } catch (_: Exception) {
            // Google's retention policy applies if deletion is unavailable or fails.
        }
    }


    fun shutdown() {
        executor.shutdownNow()
        closeHttpDelegate(systemHttpDelegate)
        closeHttpDelegate(dohHttpDelegate)
        closeHttpDelegate(dnsBootstrapDelegate)
    }

    private fun closeHttpDelegate(delegate: Lazy<OkHttpClient>) {
        if (!delegate.isInitialized()) return
        val client = delegate.value
        client.dispatcher.cancelAll()
        client.connectionPool.evictAll()
        client.dispatcher.executorService.shutdown()
    }

    private fun extractContent(value: Any?): String {
        if (value is String) return value
        if (value is JSONArray) {
            val result = StringBuilder()
            for (index in 0 until value.length()) {
                val item = value.optJSONObject(index) ?: continue
                if (item.optString("type") == "text") result.append(item.optString("text"))
            }
            return result.toString()
        }
        return ""
    }

    private fun httpError(
        provider: AiProvider,
        code: Int,
        retryAfter: String?,
        errorBody: String,
        apiKey: String
    ): String {
        val name = provider.displayName
        val details = redact(errorBody, apiKey).ifBlank { "Подробности не предоставлены сервером." }
        return when (code) {
            400 -> "$name отклонил запрос (HTTP 400). Причина от сервера: $details"
            401, 403 -> "$name отклонил ключ или доступ (HTTP $code). $details"
            404 -> "$name не нашёл endpoint или модель (HTTP 404). $details"
            402 -> "$name требует оплату или доступный баланс (HTTP 402). $details"
            429 -> {
                val wait = retryAfter?.takeIf { it.isNotBlank() }
                val retryHint = if (wait != null) "Retry-After: $wait." else "Подожди и повтори вручную."
                "$name ограничил частоту запросов (HTTP 429). $retryHint Причина: $details Автоматический повтор отключён."
            }
            in 500..599 -> "$name временно недоступен (HTTP $code). Причина от сервера: $details Автоматический повтор отключён."
            else -> "$name вернул HTTP $code. $details"
        }
    }

    private fun redact(value: String, apiKey: String): String =
        if (apiKey.isBlank()) value else value.replace(apiKey, "[API-ключ скрыт]")

}
