package com.bazassistant.app.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    fun sanitizesGoogleSuggestionsAndOnlyKeepsGoogleSearchLinks() {
        val html = """
            <div onclick="alert(1)">
              <a href="https://www.google.com/search?q=android" onmouseover="evil()">Android</a>
              <a href="javascript:alert(1)">unsafe</a>
              <a href="https://evil.example/search?q=android">external</a>
              <a href="https://google.com:444/search?q=android">wrong-port</a>
              <a href="https://evil.example@google.com/search?q=android">userinfo</a>
              <script>stealCookies()</script>
              <img src="https://evil.example/tracker.png">
            </div>
        """.trimIndent()

        val safe = AiGroundingFormatter.sanitizeSearchSuggestionsHtml(html).orEmpty()

        assertTrue(safe.contains("<a href="))
        assertTrue(safe.contains("https://www.google.com/search?q=android"))
        assertTrue(safe.contains("Android"))
        assertTrue(safe.contains("unsafe"))
        assertTrue(safe.contains("external"))
        assertTrue(safe.contains("wrong-port"))
        assertTrue(safe.contains("userinfo"))
        assertFalse(safe.contains("google.com:444"))
        assertFalse(safe.contains("evil.example@"))
        assertFalse(safe.contains("onclick"))
        assertFalse(safe.contains("onmouseover"))
        assertFalse(safe.contains("javascript:"))
        assertFalse(safe.contains("evil.example"))
        assertFalse(safe.contains("stealCookies"))
        assertFalse(safe.contains("<script"))
        assertFalse(safe.contains("<img"))
    }

    @Test
    fun rejectsOversizedOrEmptySuggestionMarkup() {
        assertEquals(null, AiGroundingFormatter.sanitizeSearchSuggestionsHtml(" "))
        assertEquals(null, AiGroundingFormatter.sanitizeSearchSuggestionsHtml("x".repeat(8_001)))
    }

    @Test
    fun appendsGoogleSearchSourcesAsPlainTextForVoiceSurfaces() {
        val result = AiGroundingFormatter.appendToAnswerPlainText(
            "Краткий ответ.",
            listOf(
                AiGroundingSource("Официальный источник", "https://example.com/page"),
                AiGroundingSource("Unsafe", "javascript:alert(1)")
            ),
            listOf("актуальная информация Android")
        )

        assertTrue(result.startsWith("Краткий ответ."))
        assertTrue(result.contains("Источники:"))
        assertTrue(result.contains("• Официальный источник — https://example.com/page"))
        assertTrue(result.contains("https://www.google.com/search?q="))
        assertFalse(result.contains("javascript:"))
        assertFalse(result.contains("**Источники:**"))
    }

    @Test
    fun returnsPlainAnswerWhenNoGroundingMetadataExists() {
        assertEquals(
            "Обычный ответ",
            AiGroundingFormatter.appendToAnswer("Обычный ответ", emptyList(), emptyList())
        )
    }
}
