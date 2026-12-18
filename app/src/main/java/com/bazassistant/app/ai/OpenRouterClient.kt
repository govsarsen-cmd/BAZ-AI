package com.bazassistant.app.ai

import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

 data class AiChatMessage(val role: String, val content: String)

interface OpenRouterStreamListener {
    fun onDelta(text: String)
    fun onComplete()
    fun onError(message: String)
}

/** OpenRouter chat-completions client using Server-Sent Events. */
class OpenRouterClient {
    private val executor = Executors.newCachedThreadPool()
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .callTimeout(90, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .build()

    fun stream(
        apiKey: String,
        history: List<AiChatMessage>,
        userMessage: String,
        listener: OpenRouterStreamListener
    ): Call {
        val messages = JSONArray()
        messages.put(JSONObject()
            .put("role", "system")
            .put("content", "Ты — голосовой помощник БАЗ. Отвечай естественно и кратко на русском языке, обычно 1–3 предложения. Не используй Markdown, таблицы и длинные вступления. Не утверждай, что выполнил системное действие: ты не управляешь Android напрямую. Не проси пароли, API-ключи, финансовые, медицинские и другие секретные данные. Если запрос требует действия на телефоне, объясни, что пока можешь только подсказать. Telegram-сообщения и личные данные тебе не передаются.")
        )
        history.takeLast(12).forEach { item ->
            if (item.role == "user" || item.role == "assistant") {
                messages.put(JSONObject().put("role", item.role).put("content", item.content))
            }
        }
        messages.put(JSONObject().put("role", "user").put("content", userMessage))

        val payload = JSONObject()
            .put("model", "openrouter/free")
            .put("stream", true)
            .put("temperature", 0.65)
            .put("max_tokens", 512)
            .put("messages", messages)
        val body = payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
        val request = Request.Builder()
            .url("https://openrouter.ai/api/v1/chat/completions")
            .header("Authorization", "Bearer $apiKey")
            .header("Content-Type", "application/json")
            .header("Accept", "text/event-stream")
            .header("HTTP-Referer", "https://github.com/govsarsen-cmd/BAZ-AI")
            .header("X-Title", "BAZ AI")
            .post(body)
            .build()
        val call = http.newCall(request)

        executor.execute {
            try {
                call.execute().use { response ->
                    if (!response.isSuccessful) {
                        val code = response.code
                        val bodyText = response.body?.string().orEmpty()
                        throw IOException(errorMessage(code, bodyText))
                    }
                    val source = response.body?.source() ?: throw IOException("OpenRouter вернул пустой ответ.")
                    var receivedText = false
                    while (!call.isCanceled()) {
                        val line = source.readUtf8Line() ?: break
                        if (!line.startsWith("data:")) continue
                        val data = line.removePrefix("data:").trim()
                        if (data.isEmpty()) continue
                        if (data == "[DONE]") break
                        val json = try { JSONObject(data) } catch (_: Exception) { continue }
                        if (json.has("error")) {
                            throw IOException("OpenRouter сообщил об ошибке потока.")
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
                    if (!receivedText) throw IOException("Модель не прислала текстовый ответ.")
                }
                if (!call.isCanceled()) listener.onComplete()
            } catch (error: Exception) {
                if (!call.isCanceled()) {
                    val message = when (error) {
                        is java.net.SocketTimeoutException, is java.net.UnknownHostException -> friendlyError(error)
                        else -> error.message ?: friendlyError(error)
                    }
                    listener.onError(message)
                }
            }
        }
        return call
    }

    fun shutdown() {
        executor.shutdownNow()
        http.dispatcher.cancelAll()
        http.connectionPool.evictAll()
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

    private fun errorMessage(code: Int, body: String): String = when (code) {
        401, 403 -> "OpenRouter отклонил API-ключ ($code). Проверь ключ в настройках BAZ."
        402 -> "Для выбранного маршрута OpenRouter требует доступный баланс или другую модель."
        429 -> "OpenRouter ограничил запрос: возможно, исчерпана бесплатная квота или лимит провайдера."
        in 500..599 -> "Сервис OpenRouter или выбранный провайдер временно недоступен ($code)."
        else -> "OpenRouter вернул ошибку HTTP $code. Проверь модель и настройки аккаунта."
    }

    private fun friendlyError(error: Exception): String = when (error) {
        is java.net.SocketTimeoutException -> "Истекло время ожидания ответа OpenRouter."
        is java.net.UnknownHostException -> "Нет соединения с интернетом или не найден сервер OpenRouter."
        else -> "Не удалось выполнить запрос OpenRouter."
    }
}