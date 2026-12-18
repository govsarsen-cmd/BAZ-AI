package com.bazassistant.app.ai

import android.content.Context

object OpenRouterPrivacy {
    private const val PREFS = "baz_openrouter_privacy"
    private const val KEY_ALLOW_CLOUD_TEXT = "allow_cloud_text"
    private val secretPatterns = listOf(
        Regex("(?i)sk-or-v1-[A-Za-z0-9_-]{10,}"),
        Regex("(?i)\\b(api[- ]?ключ|пароль|токен|секретный ключ)\\b\\s*[:=]\\s*\\S+"),
        Regex("(?i)\\b(номер карты|банковский сч[её]т|cvv|cvc|паспорт|снилс)\\b"),
        Regex("(?i)\\b(диагноз|болезнь|лекарств|медицин|результат анализов|симптомы)\\b")
    )

    fun isCloudTextAllowed(context: Context): Boolean = context.applicationContext
        .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        .getBoolean(KEY_ALLOW_CLOUD_TEXT, false)

    fun setCloudTextAllowed(context: Context, allowed: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_ALLOW_CLOUD_TEXT, allowed).apply()
    }

    fun looksSensitive(text: String): Boolean = secretPatterns.any { it.containsMatchIn(text) }
}