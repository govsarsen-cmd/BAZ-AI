package com.bazassistant.app.ai

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GeminiLiveFrameDecoderTest {
    @Test
    fun decodesBinarySetupCompleteJsonEnvelope() {
        val payload = """{"setupComplete":{"sessionId":"session-123"}}"""

        val decoded = GeminiLiveFrameDecoder.decodeBinaryJsonFrame(payload.toByteArray(Charsets.UTF_8))

        assertEquals(payload, decoded)
        assertTrue(JSONObject(checkNotNull(decoded)).has("setupComplete"))
    }

    @Test
    fun decodesBinaryServerContentWithBase64AudioWithoutTreatingItAsRawPcm() {
        val payload = """{"serverContent":{"modelTurn":{"parts":[{"inlineData":{"mimeType":"audio/pcm;rate=24000","data":"AAECAwQ="}}]}}}"""

        val decoded = GeminiLiveFrameDecoder.decodeBinaryJsonFrame(payload.toByteArray(Charsets.UTF_8))

        assertEquals(payload, decoded)
        val audio = JSONObject(checkNotNull(decoded))
            .getJSONObject("serverContent")
            .getJSONObject("modelTurn")
            .getJSONArray("parts")
            .getJSONObject(0)
            .getJSONObject("inlineData")
        assertEquals("audio/pcm;rate=24000", audio.getString("mimeType"))
        assertEquals("AAECAwQ=", audio.getString("data"))
    }

    @Test
    fun acceptsUtf8BomAndWhitespaceAroundJson() {
        val payload = "\uFEFF  {\"setupComplete\":{}}  "

        val decoded = GeminiLiveFrameDecoder.decodeBinaryJsonFrame(payload.toByteArray(Charsets.UTF_8))

        assertEquals("{\"setupComplete\":{}}", decoded)
    }

    @Test
    fun rejectsRawPcmBecauseItHasNoJsonEnvelope() {
        val rawPcm = byteArrayOf(0, 0, 1, 0, 2, 0, 3, 0)

        assertNull(GeminiLiveFrameDecoder.decodeBinaryJsonFrame(rawPcm))
    }

    @Test
    fun rejectsInvalidUtf8() {
        val invalidUtf8 = byteArrayOf(0xC3.toByte(), 0x28)

        assertNull(GeminiLiveFrameDecoder.decodeBinaryJsonFrame(invalidUtf8))
    }

    @Test
    fun rejectsMalformedJsonAndNonObjectPayloads() {
        assertNull(GeminiLiveFrameDecoder.decodeBinaryJsonFrame("{not-json}".toByteArray()))
        assertNull(GeminiLiveFrameDecoder.decodeBinaryJsonFrame("[1,2,3]".toByteArray()))
        assertNull(GeminiLiveFrameDecoder.decodeBinaryJsonFrame("not-json".toByteArray()))
    }

    @Test
    fun rejectsEmptyAndOversizedFramesBeforeDecoding() {
        assertNull(GeminiLiveFrameDecoder.decodeBinaryJsonFrame(byteArrayOf()))
        val oversized = ByteArray(GeminiLiveFrameDecoder.MAX_FRAME_BYTES + 1)
        assertNull(GeminiLiveFrameDecoder.decodeBinaryJsonFrame(oversized))
    }
}
