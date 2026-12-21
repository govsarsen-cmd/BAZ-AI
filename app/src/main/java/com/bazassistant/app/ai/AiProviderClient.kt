package com.bazassistant.app.ai

import android.content.Context
import android.content.SharedPreferences
import java.util.concurrent.ConcurrentHashMap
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
 * and OpenRouter. Requests are never retried or silently rerouted.
 */
class AiProviderClient(context: Context? = null) {
    private val appContext = context?.applicationContext
    private val executor = Executors.newCachedThreadPool()
    private val activeCalls = ConcurrentHashMap<Call, AiProviderStreamListener>()
    private val privacyPreferences: SharedPreferences? = appContext?.getSharedPreferences(
        AiPrivacy.PREFS,
        Context.MODE_PRIVATE
    )
    private val privacyListener = SharedPreferences.OnSharedPreferenceChangeListener { prefs, key ->
        if (key == AiPrivacy.KEY_ALLOW_CLOUD_TEXT && !prefs.getBoolean(key, false)) {
            // Consent can be revoked while a stream is active, not only before it starts.
            activeCalls.entries.toList().forEach { (call, callback) ->
                if (activeCalls.remove(call, callback)) {
                    call.cancel()
                    callback.onError("Согласие на облачную обработку отключено. Запрос остановлен.")
                }
            }
        }
    }

    init {
        privacyPreferences?.registerOnSharedPreferenceChangeListener(privacyListener)
    }

    // Re-check the preference for every new request so settings changes take effect
    // without requiring the Activity or voice controller to be recreated.
    @Volatile private var configuredDnsEnabled: Boolean? = null
    @Volatile private var httpClient: OkHttpClient? = null

    @Synchronized
    private fun getHttpClient(): OkHttpClient {
        val dnsEnabled = appContext?.let { AiProviderSettings.isBezmezhauDnsEnabled(it) } ?: false
        val current = httpClient
        if (current != null && configuredDnsEnabled == dnsEnabled) return current

        // Evict idle connections. In-flight requests may finish with the old resolver;
        // every new request will use the new setting. Do not silently cancel user requests.
        current?.connectionPool?.evictAll()

        val builder = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .callTimeout(90, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)

        if (dnsEnabled) {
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

        return builder.build().also {
            configuredDnsEnabled = dnsEnabled
            httpClient = it
        }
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
        val privacyContext = requireNotNull(appContext) {
            "Для облачных запросов нужен контекст приложения и явное согласие пользователя."
        }
        require(AiPrivacy.isCloudTextAllowed(privacyContext)) {
            "Облачные ответы выключены. Разреши отправку текста в настройках приватности."
        }
        require(model in provider.models) { "Выбранная модель не поддерживается настройками БАЗ." }
        require(credentials.apiKey.length >= 12 && '\r' !in credentials.apiKey && '\n' !in credentials.apiKey) {
            "API-ключ отсутствует или содержит недопустимые символы."
        }
        if (provider.requiresAccountId) {
            require(credentials.accountId?.matches(CLOUDFLARE_ACCOUNT_ID) == true) {
                "Cloudflare Account ID должен содержать 32 шестнадцатеричных символа."
            }
        }
        require(!AiPrivacy.looksSensitive(userMessage)) {
            "Запрос содержит возможные личные или секретные данные; отправка заблокирована."
        }
        val resolvedSystemPrompt = systemPrompt ?: (
            appContext?.let { AiPersonaSettings.systemPrompt(it) }
                ?: AiPersonaSettings.defaultSystemPrompt()
        )
        require(!AiPrivacy.looksSensitive(resolvedSystemPrompt)) {
            "Настройки персонажа содержат возможные личные или секретные данные; очисти их."
        }
        val safeHistory = AiPrivacy.safeHistory(history)
        if (provider.requiresAccountId && credentials.accountId.isNullOrBlank()) {
            throw IllegalArgumentException("Для Cloudflare нужен Account ID.")
        }

        val messages = JSONArray()
        // Groq's current reasoning-model guidance recommends putting instructions
        // in the user message rather than sending a system-role message.
        if (provider != AiProvider.GROQ) {
            messages.put(
                JSONObject()
                    .put("role", "system")
                    .put("content", resolvedSystemPrompt)
            )
        }
        safeHistory.forEach { item ->
            if (item.role == "user" || item.role == "assistant") {
                messages.put(JSONObject().put("role", item.role).put("content", item.content))
            }
        }
        val finalUserMessage = if (provider == AiProvider.GROQ) {
            "Инструкции ассистента:\n$resolvedSystemPrompt\n\nСообщение пользователя:\n$userMessage"
        } else {
            userMessage
        }
        messages.put(JSONObject().put("role", "user").put("content", finalUserMessage))

        val payload = JSONObject()
            .put("model", model)
            .put("stream", true)
            .put("temperature", 0.65)
            .put(
                if (provider == AiProvider.GROQ) "max_completion_tokens" else "max_tokens",
                maxTokens.coerceIn(128, 4096)
            )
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

        // Gemini's OpenAI-compatible endpoint expects the API key as a Bearer token.
        // x-goog-api-key is used by the native Gemini REST endpoints, not this route.
        requestBuilder.header("Authorization", "Bearer ${credentials.apiKey}")

        if (provider == AiProvider.OPENROUTER) {
            requestBuilder
                .header("HTTP-Referer", "https://github.com/govsarsen-cmd/BAZ-AI")
                .header("X-Title", "BAZ AI")
        }

        val call = getHttpClient().newCall(requestBuilder.build())
        activeCalls[call] = listener
        executor.execute {
            try {
                if (call.isCanceled()) {
                    activeCalls.remove(call)
                    return@execute
                }
                if (!AiPrivacy.isCloudTextAllowed(privacyContext)) {
                    if (activeCalls.remove(call) != null) {
                        listener.onError("Облачное согласие отключено до отправки запроса. Ничего не отправлено.")
                    }
                    return@execute
                }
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
                            if (!call.isCanceled() && AiPrivacy.isCloudTextAllowed(privacyContext)) {
                                listener.onDelta(content)
                            }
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
                activeCalls.remove(call)
                if (!call.isCanceled() && AiPrivacy.isCloudTextAllowed(privacyContext)) listener.onComplete()
            } catch (error: Exception) {
                if (!call.isCanceled() && AiPrivacy.isCloudTextAllowed(privacyContext)) {
                    activeCalls.remove(call)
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
            } finally {
                activeCalls.remove(call)
            }
        }
        return call
    }

    fun shutdown() {
        privacyPreferences?.unregisterOnSharedPreferenceChangeListener(privacyListener)
        activeCalls.keys.toList().forEach { it.cancel() }
        activeCalls.clear()
        executor.shutdownNow()
        synchronized(this) {
            httpClient?.dispatcher?.cancelAll()
            httpClient?.connectionPool?.evictAll()
            httpClient = null
            configuredDnsEnabled = null
        }
    }

    private companion object {
        val CLOUDFLARE_ACCOUNT_ID = Regex("(?i)^[0-9a-f]{32}$")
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
