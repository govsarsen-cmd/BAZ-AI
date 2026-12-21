package com.bazassistant.app.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiRequestPolicyTest {
    @Test
    fun rejectsBlankSensitiveAndOversizedCurrentMessages() {
        assertFalse(AiRequestPolicy.isUserMessageAllowed(" "))
        assertFalse(AiRequestPolicy.isUserMessageAllowed("AQ.abcdefghijklmnopqrstuvwx"))
        assertFalse(
            AiRequestPolicy.isUserMessageAllowed(
                "x".repeat(AiRequestPolicy.MAX_USER_MESSAGE_CHARS + 1)
            )
        )
        assertTrue(AiRequestPolicy.isUserMessageAllowed("Объясни, как работает Android."))
    }

    @Test
    fun filtersSecretsAndUnsupportedRolesFromHistory() {
        val safe = AiRequestPolicy.sanitizeHistory(
            listOf(
                AiChatMessage("system", "Не передавать"),
                AiChatMessage("user", "Обычный вопрос"),
                AiChatMessage("assistant", "Ответ"),
                AiChatMessage("user", "мой пароль: very-secret-value")
            )
        )

        assertEquals(
            listOf(
                AiChatMessage("user", "Обычный вопрос"),
                AiChatMessage("assistant", "Ответ")
            ),
            safe
        )
    }

    @Test
    fun prioritizesRecentHistoryAndEnforcesCountAndCharacterBudgets() {
        val history = (0..20).map { AiChatMessage("user", "[$it]" + "x".repeat(100)) }

        val safe = AiRequestPolicy.sanitizeHistory(history)

        assertEquals(AiRequestPolicy.MAX_HISTORY_MESSAGES, safe.size)
        assertTrue(safe.all { it.content.length <= AiRequestPolicy.MAX_HISTORY_MESSAGE_CHARS })
        assertTrue(safe.sumOf { it.content.length } <= AiRequestPolicy.MAX_HISTORY_TOTAL_CHARS)
        assertTrue(safe.first().content.startsWith("[9]"))
        assertTrue(safe.last().content.startsWith("[20]"))
    }

    @Test
    fun dropsOversizedHistoryEntriesBeforeSensitivePatternScanning() {
        val history = listOf(
            AiChatMessage("user", "safe"),
            AiChatMessage("assistant", "x".repeat(AiRequestPolicy.MAX_HISTORY_MESSAGE_CHARS * 4 + 1))
        )

        val safe = AiRequestPolicy.sanitizeHistory(history)

        assertEquals(listOf(AiChatMessage("user", "safe")), safe)
    }

    @Test
    fun keepsLatestMessagesWhenTotalHistoryBudgetIsExhausted() {
        val history = (0..7).map { index ->
            AiChatMessage(if (index % 2 == 0) "user" else "assistant", "[$index]" + "x".repeat(10_000))
        }

        val safe = AiRequestPolicy.sanitizeHistory(history)

        assertEquals(8, safe.size)
        assertTrue(safe.first().content.startsWith("[0]"))
        assertTrue(safe.last().content.startsWith("[7]"))
        assertTrue(safe.all { it.content.length <= AiRequestPolicy.MAX_HISTORY_TOTAL_CHARS / 8 })
        assertTrue(safe.sumOf { it.content.length } <= AiRequestPolicy.MAX_HISTORY_TOTAL_CHARS)
    }
}
