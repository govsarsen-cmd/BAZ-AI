package com.bazassistant.app.ai

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiPrivacyTest {
    @Test
    fun detectsGoogleAndOtherProviderApiKeys() {
        assertTrue(AiPrivacy.looksSensitive("AIza12345678901234567890123456789012"))
        assertTrue(AiPrivacy.looksSensitive("AQ.abcdefghijklmnopqrstuvwx"))
        assertTrue(AiPrivacy.looksSensitive("gsk_abcdefghijklmnopqrstuvwx"))
        assertTrue(AiPrivacy.looksSensitive("sk-or-v1-abcdefghijklmnopqrstuv"))
        assertTrue(AiPrivacy.looksSensitive("github_pat_abcdefghijklmnopqrstuv"))
    }

    @Test
    fun detectsApiKeyAssignmentsWithCommonSeparators() {
        assertTrue(AiPrivacy.looksSensitive("api_key=abcdef123456"))
        assertTrue(AiPrivacy.looksSensitive("api-key: abcdef123456"))
        assertTrue(AiPrivacy.looksSensitive("API KEY = abcdef123456"))
        assertTrue(AiPrivacy.looksSensitive("мой пароль: test-secret-123"))
    }

    @Test
    fun detectsSensitivePersonalDataCategoriesInRussian() {
        assertTrue(AiPrivacy.looksSensitive("номер карты 1234"))
        assertTrue(AiPrivacy.looksSensitive("у меня медицинский диагноз"))
        assertTrue(AiPrivacy.looksSensitive("мои симптомы усилились"))
        assertTrue(AiPrivacy.looksSensitive("банковский счёт"))
    }

    @Test
    fun doesNotFlagOrdinaryQuestionsOrApiTerminology() {
        assertFalse(AiPrivacy.looksSensitive("Привет, какая сегодня погода?"))
        assertFalse(AiPrivacy.looksSensitive("Как работает API key rotation?"))
        assertFalse(AiPrivacy.looksSensitive("Как работает искусственный интеллект?"))
    }
}
