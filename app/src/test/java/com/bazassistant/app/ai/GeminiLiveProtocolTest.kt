package com.bazassistant.app.ai

import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GeminiLiveProtocolTest {
    @Test
    fun usesCurrentlyRecommendedGeminiLiveModel() {
        assertEquals("models/gemini-live-1", GeminiLiveProtocol.MODEL)
    }

    @Test
    fun websocketUsesGoogleLiveEndpointAndQueryParameterAuthentication() {
        val key = "test+key/with?reserved=chars"
        val request = Request.Builder().url(GeminiLiveProtocol.websocketUrl(key)).build()
        val url = request.url

        // OkHttp's newWebSocket performs the WSS upgrade from an HTTPS request URL.
        assertEquals("https", url.scheme)
        assertEquals("generativelanguage.googleapis.com", url.host)
        assertTrue(url.encodedPath.endsWith("GenerativeService.BidiGenerateContent"))
        assertEquals(key, url.queryParameter("key"))
        assertFalse(url.toString().contains(key))
    }

    @Test
    fun redactsLiteralAndUrlEncodedApiKeysFromDiagnostics() {
        val key = "test+key/with?reserved=chars"
        val encoded = GeminiLiveProtocol.websocketUrl(key).substringAfter("?key=")
        val message = "Handshake failed: ${GeminiLiveProtocol.websocketUrl(key)}"

        val redacted = GeminiLiveProtocol.redactApiKey(message, key)

        assertTrue(redacted.contains("[API-ключ скрыт]"))
        assertFalse(redacted.contains(key))
        assertFalse(redacted.contains(encoded))
    }

    @Test
    fun audioWireFormatMatchesLiveApiRequirements() {
        assertEquals(16_000, GeminiLiveProtocol.INPUT_RATE)
        assertEquals(24_000, GeminiLiveProtocol.OUTPUT_RATE)
        assertEquals(320, GeminiLiveProtocol.INPUT_CHUNK_SAMPLES)
        assertEquals("audio/pcm;rate=16000", GeminiLiveProtocol.INPUT_AUDIO_MIME_TYPE)
    }

    @Test(expected = IllegalArgumentException::class)
    fun blankApiKeyIsRejectedBeforeOpeningSocket() {
        GeminiLiveProtocol.websocketUrl(" ")
    }
}
