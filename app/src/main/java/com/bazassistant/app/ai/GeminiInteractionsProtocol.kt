package com.bazassistant.app.ai

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl

/**
 * URL construction for the streaming Gemini Interactions REST API.
 * The alt=sse query parameter selects Server-Sent Events on the REST endpoint.
 */
internal object GeminiInteractionsProtocol {
    private const val HTTPS_ENDPOINT =
        "https://generativelanguage.googleapis.com/v1beta/interactions"

    fun streamingUrl(): HttpUrl =
        HTTPS_ENDPOINT.toHttpUrl()
            .newBuilder()
            .addQueryParameter("alt", "sse")
            .build()
}
