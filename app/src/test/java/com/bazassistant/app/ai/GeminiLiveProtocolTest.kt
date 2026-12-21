package com.bazassistant.app.ai

import okhttp3.HttpUrl.Companion.toHttpUrl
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
        val websocketUrl = GeminiLiveProtocol.websocketUrl(key)

        assertTrue(websocketUrl.startsWith("wss://"))
        val parsedUrl = websocketUrl.replaceFirst("wss://", "https://").toHttpUrl()
        assertEquals("generativelanguage.googleapis.com", parsedUrl.host)
        assertTrue(parsedUrl.encodedPath.endsWith("GenerativeService.BidiGenerateContent"))
        assertEquals(key, parsedUrl.queryParameter("key"))
        assertFalse(websocketUrl.contains(key))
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
