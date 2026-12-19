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
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

data class AiChatMessage(val role: String, val content: String)

interface AiProviderStreamListener {
    fun onDelta(text: String)
    fun onComplete()
    fun onError(message: String)
}

/**
 * Common OpenAI-compatible streaming transport for Groq, Gemini, Cloudflare Workers AI,
 * and the existing OpenRouter route. Requests are never retried or silently rerouted.
 */
class AiProviderClient(context: Context? = null) {
    private val appContext = context?.applicationContext
    private val executor = Executors.newCachedThreadPool()

    // Lazy construction means a DNS preference changed in settings is read when
    // the first request is made, not when the activity creates this client.
    private val httpDelegate = lazy {
        val builder = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .callTimeout(90, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)

        if (appContext != null && AiProviderSettings.isBezmezhauDnsEnabled(appContext)) {
            // Bootstrap DoH with Android's system resolver to resolve the DoH hostname.
            // The main provider client then resolves provider hosts through Bezmezhau.
            val bootstrapClient = OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .callTimeout(20, TimeUnit.SECONDS)
                .retryOnConnectionFailure(false)
                .build()
            val doh = DnsOverHttps.Builder()
                .client(bootstrapClient)
                .url("https://dns.bezmezhau.com/dns-query".toHttpUrl())
                .build()
            builder.dns(doh)
        }
        builder.build()
    }
    private val http: OkHttpClient by httpDelegate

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
        require(model in provider.models) { "Выбранная модель не поддерживается настройками BAZ." }
        if (provider.requiresAccountId && credentials.accountId.isNullOrBlank()) {
            throw IllegalArgumentException("Для Cloudflare нужен Account ID.")
        }

        val messages = JSONArray()
        messages.put(
            JSONObject()
                .put("role", "system")
                .put(
                    "content",
                    systemPrompt ?: (
                        "Ты — голосовой помощник БАЗ. Отвечай естественно и кратко на русском языке, обычно 1–3 предложения. " +
                            "Не используй Markdown, таблицы и длинные вступления. Не утверждай, что выполнил системное действие: " +
                            "ты не управляешь Android напрямую. Не проси пароли, API-ключи, финансовые, медицинские и другие " +
                            "секретные данные. Если запрос требует действия на телефоне, объясни, что пока можешь только подсказать. " +
                            "Telegram-сообщения и личные данные тебе не передаются."
                    )
                )
        )
        history.takeLast(12).forEach { item ->
            if (item.role == "user" || item.role == "assistant") {
                messages.put(JSONObject().put("role", item.role).put("content", item.content))
            }
        }
        messages.put(JSONObject().put("role", "user").put("content", userMessage))

        val payload = JSONObject()
            .put("model", model)
            .put("stream", true)
            .put("temperature", 0.65)
            .put("max_tokens", maxTokens.coerceIn(128, 4096))
            .put("messages", messages)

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

        // Google AI Studio authorization keys (AQ.*) must be sent as API keys,
        // not as OAuth Bearer tokens. Other OpenAI-compatible providers use Bearer.
        if (provider == AiProvider.GEMINI) {
            requestBuilder.header("x-goog-api-key", credentials.apiKey)
        } else {
            requestBuilder.header("Authorization", "Bearer ${credentials.apiKey}")
        }

        if (provider == AiProvider.OPENROUTER) {
            requestBuilder
                .header("HTTP-Referer", "https://github.com/govsarsen-cmd/BAZ-AI")
                .header("X-Title", "BAZ AI")
        }

        val call = http.newCall(requestBuilder.build())
        executor.execute {
            try {
                call.execute().use { response ->
                    if (!response.isSuccessful) {
                        // Read the provider's error response so the UI can show the actual API reason.
                        val errorBody = response.body?.string()?.take(1200).orEmpty()
                        throw IOException(
                            httpError(
                                provider,
                                response.code,
                                response.header("Retry-After"),
                                errorBody
                            )
                        )
                    }
                    val source = response.body?.source()
                        ?: throw IOException("${provider.displayName} вернул пустой ответ.")
                    var receivedText = false
                    while (!call.isCanceled()) {
                        val line = source.readUtf8Line() ?: break
                        if (!line.startsWith("data:")) continue
                        val data = line.removePrefix("data:").trim()
                        if (data.isEmpty()) continue
                        if (data == "[DONE]") break
                        val json = try {
                            JSONObject(data)
                        } catch (_: Exception) {
                            continue
                        }
                        if (json.has("error")) {
                            throw IOException("${provider.displayName} сообщил об ошибке потока.")
                        }
                        val delta = json.optJSONArray("choices")?.optJSONObject(0)
                            ?.optJSONObject("delta") ?: continue
                        val content = extractContent(delta.opt("content"))
                        if (content.isNotEmpty()) {
                            receivedText = true
                            listener.onDelta(content)
                        }
                    }
                    if (call.isCanceled()) return@execute
                    if (!receivedText) throw IOException("${provider.displayName} не прислал текстовый ответ.")
                }
                if (!call.isCanceled()) listener.onComplete()
            } catch (error: Exception) {
                if (!call.isCanceled()) {
                    val message = when (error) {
                        is java.net.SocketTimeoutException, is java.net.UnknownHostException ->
                            friendlyError(provider, error)
                        else -> error.message ?: friendlyError(provider, error)
                    }
                    listener.onError(message)
                }
            }
        }
        return call
    }

    fun shutdown() {
        executor.shutdownNow()
        if (httpDelegate.isInitialized()) {
            http.dispatcher.cancelAll()
            http.connectionPool.evictAll()
        }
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
        errorBody: String
    ): String {
        val name = provider.displayName
        val details = errorBody.ifBlank { "Подробности не предоставлены сервером." }
        return when (code) {
            400 -> "$name отклонил запрос (HTTP 400). Причина от сервера: $details"
            401, 403 -> "$name отклонил ключ или доступ (HTTP $code). $details"
            404 -> "$name не нашёл endpoint или модель (HTTP 404). $details"
            402 -> "$name требует оплату или доступный баланс (HTTP 402). $details"
            429 -> {
                val wait = retryAfter?.takeIf { it.isNotBlank() }
                if (wait != null) "$name ограничил частоту запросов (HTTP 429). Retry-After: $wait. Автоповтора не будет."
                else "$name ограничил частоту запросов (HTTP 429). Подожди и повтори вручную."
            }
            in 500..599 -> "$name временно недоступен (HTTP $code). Автоматический повтор отключён."
            else -> "$name вернул HTTP $code. $details"
        }
    }

    private fun friendlyError(provider: AiProvider, error: Exception): String = when (error) {
        is java.net.SocketTimeoutException -> "Истекло время ожидания ответа ${provider.displayName}."
        is java.net.UnknownHostException -> "Нет соединения с интернетом или не найден сервер ${provider.displayName}."
        else -> "Не удалось выполнить запрос к ${provider.displayName}."
    }
}
