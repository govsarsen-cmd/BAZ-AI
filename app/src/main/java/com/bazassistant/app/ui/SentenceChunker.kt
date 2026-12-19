package com.bazassistant.app.ui

/** Splits generated text into speakable sentence chunks without losing punctuation. */
object SentenceChunker {
    fun split(text: String): List<String> {
        val normalized = text.replace(Regex("\\s+"), " ").trim()
        if (normalized.isEmpty()) return emptyList()
        val parts = Regex("(?<=[.!?…])\\s+").split(normalized)
            .map(String::trim).filter(String::isNotEmpty)
        return if (parts.isEmpty()) listOf(normalized) else parts
    }
}
