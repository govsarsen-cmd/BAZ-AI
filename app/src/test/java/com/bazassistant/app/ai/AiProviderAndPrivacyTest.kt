package com.bazassistant.app.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiProviderTest {
    @Test
    fun everyProviderDefaultModelIsSelectable() {
        AiProvider.values().forEach { provider ->
            assertTrue(
                "${provider.displayName} default model must be in its selectable model list",
                provider.defaultModel in provider.models
            )
        }
    }

    @Test
    fun providerIdsRoundTrip() {
        AiProvider.values().forEach { provider ->
            assertEquals(provider, AiProvider.fromId(provider.id))
        }
    }

    @Test
    fun unknownProviderIdFallsBackToGroq() {
        assertEquals(AiProvider.GROQ, AiProvider.fromId("not-a-provider"))
        assertEquals(AiProvider.GROQ, AiProvider.fromId(null))
    }

    @Test
    fun onlyCloudflareRequiresAccountId() {
        assertTrue(AiProvider.CLOUDFLARE.requiresAccountId)
        assertFalse(AiProvider.GROQ.requiresAccountId)
        assertFalse(AiProvider.GEMINI.requiresAccountId)
        assertFalse(AiProvider.OPENROUTER.requiresAccountId)
    }
}

class AiPrivacyTest {
    @Test
    fun detectsKnownProviderApiKeyFormats() {
        assertTrue(AiPrivacy.looksSensitive("sk-or-v1-abcdefghijklmnopqrstuv"))
        assertTrue(AiPrivacy.looksSensitive("gsk_abcdefghijklmnopqrstuvwx"))
        assertTrue(AiPrivacy.looksSensitive("AIza12345678901234567890123456789012"))
    }

    @Test
    fun detectsExplicitSecretAssignments() {
        assertTrue(AiPrivacy.looksSensitive("мой пароль: test-secret-123"))
        assertTrue(AiPrivacy.looksSensitive("api_key=abcdef123456"))
    }

    @Test
    fun detectsSensitivePersonalDataCategories() {
        assertTrue(AiPrivacy.looksSensitive("номер карты 1234"))
        assertTrue(AiPrivacy.looksSensitive("у меня медицинский диагноз"))
    }

    @Test
    fun ordinaryQuestionsAreNotFlagged() {
        assertFalse(AiPrivacy.looksSensitive("Привет, какая сегодня погода?"))
        assertFalse(AiPrivacy.looksSensitive("Открой Telegram и поставь таймер на 5 минут"))
        assertFalse(AiPrivacy.looksSensitive("Как работает искусственный интеллект?"))
    }
}
