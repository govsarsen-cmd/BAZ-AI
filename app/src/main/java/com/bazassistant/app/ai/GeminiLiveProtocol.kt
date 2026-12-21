package com.bazassistant.app.ai

import okhttp3.HttpUrl.Companion.toHttpUrl

/**
 * Wire-level constants for Gemini Developer API Live over OkHttp.
 * OkHttp represents the TLS WebSocket handshake with an HTTPS HttpUrl and performs
 * the WebSocket upgrade in newWebSocket(); the API key is the "key" query parameter.
 */
internal object GeminiLiveProtocol {
    const val MODEL = "models/gemini-live-1"
    const val INPUT_RATE = 16_000
    const val OUTPUT_RATE = 24_000
    const val INPUT_CHUNK_SAMPLES = 320
    const val INPUT_AUDIO_MIME_TYPE = "audio/pcm;rate=16000"

    private const val HTTPS_ENDPOINT =
        "https://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"

    fun websocketUrl(apiKey: String): String {
        require(apiKey.isNotBlank()) { "Для Gemini Live нужен API-ключ." }
        return HTTPS_ENDPOINT.toHttpUrl()
            .newBuilder()
            .addQueryParameter("key", apiKey)
            .build()
            .toString()
    }

    /** Redact both the literal key and the percent-encoded query parameter form. */
    fun redactApiKey(value: String, apiKey: String): String {
        if (apiKey.isBlank()) return value
        val encoded = runCatching { websocketUrl(apiKey).substringAfter("?key=") }
            .getOrDefault("")
        var redacted = value.replace(apiKey, "[API-ключ скрыт]")
        if (encoded.isNotBlank() && encoded != apiKey) {
            redacted = redacted.replace(encoded, "[API-ключ скрыт]")
        }
        return redacted
    }
}
