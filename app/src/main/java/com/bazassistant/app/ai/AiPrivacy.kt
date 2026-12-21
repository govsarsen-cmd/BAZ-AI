package com.bazassistant.app.ai

import android.content.Context

/** Explicit, revocable consent for sending recognized text (never microphone audio) to a cloud model. */
object AiPrivacy {
    internal const val PREFS = "baz_openrouter_privacy"
    internal const val KEY_ALLOW_CLOUD_TEXT = "allow_cloud_text"

    private val secretPatterns = listOf(
        Regex("(?i)sk-or-v1-[A-Za-z0-9_-]{10,}"),
        Regex("(?i)\\bgsk_[A-Za-z0-9_-]{20,}\\b"),
        // Google AI Studio keys and common provider / source-control tokens.
        Regex("(?i)\\bAIza[0-9A-Za-z_-]{20,}\\b"),
        // Newer Google AI Studio auth keys use the AQ. prefix.
        Regex("(?i)\\bAQ\\.[A-Za-z0-9_-]{20,}\\b"),
        Regex("(?i)\\bsk-[A-Za-z0-9_-]{16,}\\b"),
        Regex("(?i)\\bgithub_pat_[A-Za-z0-9_]{20,}\\b"),
        Regex("(?i)\\bgh[pousr]_[A-Za-z0-9_]{20,}\\b"),
        Regex("(?i)\\bxox[baprs]-[A-Za-z0-9-]{10,}\\b"),
        Regex("(?i)\\bya29\\.[A-Za-z0-9_-]{20,}\\b"),
        Regex("(?i)\\b(authorization\\s*[:=]\\s*bearer|bearer)\\s+[A-Za-z0-9._~+/-]{16,}"),
        // Do not use Java's ASCII-oriented word boundary around Russian words.
        Regex("(?i)(?<![\\p{L}\\p{N}_])(api[- _]?ключ|api[- _]?key|пароль|токен|token|секретный ключ|secret)(?![\\p{L}\\p{N}_])\\s*[:=]\\s*\\S+"),
        Regex("-----BEGIN (RSA |EC |OPENSSH )?PRIVATE KEY-----"),
        Regex("(?i)(?<![\\p{L}\\p{N}_])(номер\\s+карты|банковский\\s+сч[её]т|cvv|cvc|паспорт|снилс|номер\\s+телефона)(?![\\p{L}\\p{N}_])"),
        Regex("(?i)(?<![A-Z0-9._%+-])[A-Z0-9._%+-]+@[A-Z0-9.-]+\\.[A-Z]{2,}(?![A-Z0-9.-])"),
        Regex("(?i)(?<![\\p{L}\\p{N}_])(телефон|phone|mobile)(?![\\p{L}\\p{N}_])\\s*[:=]?\\s*\\+?[0-9][0-9\\s().-]{6,}[0-9]"),
        Regex("(?i)(?<![\\p{L}\\p{N}_])(диагноз|болезнь|лекарств\\p{L}*|медицин\\p{L}*|результат\\s+анализов|симптом\\p{L}*)(?![\\p{L}\\p{N}_])")
    )

    fun isCloudTextAllowed(context: Context): Boolean = context.applicationContext
        .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        .getBoolean(KEY_ALLOW_CLOUD_TEXT, false)

    fun setCloudTextAllowed(context: Context, allowed: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_ALLOW_CLOUD_TEXT, allowed).apply()
    }

    fun looksSensitive(text: String): Boolean = secretPatterns.any { it.containsMatchIn(text) }

    /**
     * Old chat turns are checked again before every cloud request. A harmless new
     * question must not cause a previously blocked secret from local history to be
     * uploaded as conversation context.
     */
    fun safeHistory(history: List<AiChatMessage>): List<AiChatMessage> =
        history.asSequence()
            .filter { it.role == "user" || it.role == "assistant" }
            .filterNot { looksSensitive(it.content) }
            .toList()
            .takeLast(12)
}
