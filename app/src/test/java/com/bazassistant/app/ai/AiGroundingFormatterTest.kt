package com.bazassistant.app.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AiGroundingFormatterTest {
    @Test
    fun appendsGoogleSearchQueriesAndSourceLinks() {
        val result = AiGroundingFormatter.appendToAnswer(
            "Краткий ответ.",
            listOf(AiGroundingSource("Официальный источник", "https://example.com/page")),
            listOf("последние новости Android")
        )

        assertTrue(result.startsWith("Краткий ответ."))
        assertTrue(result.contains("https://www.google.com/search?q="))
        assertTrue(result.contains("Официальный источник — https://example.com/page"))
    }

    @Test
    fun removesUnsafeAndDuplicateSourceUrls() {
        val result = AiGroundingFormatter.appendToAnswer(
            "Ответ",
            listOf(
                AiGroundingSource("Unsafe", "javascript:alert(1)"),
                AiGroundingSource("First", "https://example.com"),
                AiGroundingSource("Duplicate", "https://example.com")
            ),
            emptyList()
        )

        assertTrue(result.contains("First — https://example.com"))
        assertTrue(!result.contains("javascript:"))
        assertEquals(1, Regex("https://example.com").findAll(result).count())
    }

    @Test
    fun returnsPlainAnswerWhenNoGroundingMetadataExists() {
        assertEquals(
            "Обычный ответ",
            AiGroundingFormatter.appendToAnswer("Обычный ответ", emptyList(), emptyList())
        )
    }
}
