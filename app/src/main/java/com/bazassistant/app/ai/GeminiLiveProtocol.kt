package com.bazassistant.app.ai

import okhttp3.HttpUrl.Companion.toHttpUrl

/**
 * Wire-level constants for the Gemini Developer API Live WebSocket.
 * The Developer API requires the API key as the "key" URL query parameter.
 */
internal object GeminiLiveProtocol {
    const val MODEL = "models/gemini-live-1"
    const val INPUT_RATE = 16_000
    const val OUTPUT_RATE = 24_000
    const val INPUT_CHUNK_SAMPLES = 320
    const val INPUT_AUDIO_MIME_TYPE = "audio/pcm;rate=16000"

    // OkHttp HttpUrl accepts HTTP(S), not WS(S). Build/encode the URL as HTTPS,
    // then switch only the scheme for the WebSocket request.
    private const val HTTPS_ENDPOINT =
        "https://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"

    fun websocketUrl(apiKey: String): String {
        require(apiKey.isNotBlank()) { "Для Gemini Live нужен API-ключ." }
        val httpsUrl = HTTPS_ENDPOINT.toHttpUrl()
            .newBuilder()
            .addQueryParameter("key", apiKey)
            .build()
            .toString()
        return httpsUrl.replaceFirst("https://", "wss://")
    }
}
