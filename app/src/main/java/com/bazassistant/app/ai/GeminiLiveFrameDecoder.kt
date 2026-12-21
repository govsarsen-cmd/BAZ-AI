package com.bazassistant.app.ai

import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

/**
 * Decodes Gemini Live server messages that arrive with a WebSocket binary opcode.
 *
 * The binary opcode does not mean that the payload is raw PCM: the server message
 * envelope is UTF-8 JSON, and generated audio remains Base64 inside inlineData.data.
 * Unknown/non-JSON frames are rejected rather than being played as untyped audio.
 */
internal object GeminiLiveFrameDecoder {
    const val MAX_FRAME_BYTES = 4 * 1024 * 1024

    fun decodeBinaryJsonFrame(frame: ByteArray): String? {
        if (frame.isEmpty() || frame.size > MAX_FRAME_BYTES) return null

        val decoded = try {
            StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(frame))
                .toString()
        } catch (_: Exception) {
            return null
        }

        val jsonText = decoded.removePrefix("\uFEFF").trim()
        if (!jsonText.startsWith("{") || !jsonText.endsWith("}")) return null

        return try {
            JSONObject(jsonText)
            jsonText
        } catch (_: Exception) {
            null
        }
    }
}
