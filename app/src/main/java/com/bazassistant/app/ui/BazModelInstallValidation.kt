package com.bazassistant.app.ui

import java.io.File

/** Shared, bounded readiness checks for the three offline recognition assets. */
object BazModelInstallValidation {
    const val MODEL_NAME = "model.int8.onnx"
    const val MODEL_MIN_BYTES = 100_000_000L
    const val MODEL_MAX_BYTES = 2_000_000_000L

    const val TOKENS_NAME = "tokens.txt"
    const val TOKENS_MIN_BYTES = 100L
    const val TOKENS_MAX_BYTES = 20_000_000L

    const val VAD_NAME = "silero_vad.int8.onnx"
    const val VAD_MIN_BYTES = 50_000L
    const val VAD_MAX_BYTES = 5_000_000L

    fun isValidSize(size: Long, minBytes: Long, maxBytes: Long): Boolean =
        size in minBytes..maxBytes

    fun isModelReady(file: File): Boolean =
        file.isFile && isValidSize(file.length(), MODEL_MIN_BYTES, MODEL_MAX_BYTES)

    fun isTokensReady(file: File): Boolean =
        file.isFile && isValidSize(file.length(), TOKENS_MIN_BYTES, TOKENS_MAX_BYTES)

    fun isVadReady(file: File): Boolean =
        file.isFile && isValidSize(file.length(), VAD_MIN_BYTES, VAD_MAX_BYTES)
}
