package com.bazassistant.app.ai

import android.content.Context

/** Selectable conversational styles for cloud AI. Local phone commands are unaffected. */
enum class AiPersona {
    BALANCED,
    FRIENDLY,
    CONCISE,
    PROFESSIONAL,
    GEEK,
    GARAGE_MATE
}

object AiPersonaSettings {
    private const val PREFS = "baz_ai_persona"
    private const val KEY_SELECTED = "selected_persona"

    fun selected(context: Context): AiPersona {
        val raw = context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_SELECTED, AiPersona.BALANCED.name)
        return runCatching { AiPersona.valueOf(raw ?: AiPersona.BALANCED.name) }
            .getOrDefault(AiPersona.BALANCED)
    }

    fun setSelected(context: Context, persona: AiPersona) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_SELECTED, persona.name).apply()
    }

    fun label(persona: AiPersona): String = when (persona) {
        AiPersona.BALANCED -> "Обычный БАЗ"
        AiPersona.FRIENDLY -> "Дружелюбный"
        AiPersona.CONCISE -> "Коротко и по делу"
        AiPersona.PROFESSIONAL -> "Профессиональный"
        AiPersona.GEEK -> "Технарь"
        AiPersona.GARAGE_MATE -> "Кент в гараже"
    }

    fun description(persona: AiPersona): String = when (persona) {
        AiPersona.BALANCED -> "Спокойно, естественно, без лишнего."
        AiPersona.FRIENDLY -> "Тепло, легко и с поддержкой."
        AiPersona.CONCISE -> "Минимум слов, максимум сути."
        AiPersona.PROFESSIONAL -> "Структурно, точно и деловым тоном."
        AiPersona.GEEK -> "Любит технологии, объясняет детали и аналогии."
        AiPersona.GARAGE_MATE -> "Разговорный кореш: шутит, спорит и иногда ругается без оскорблений."
    }

    fun systemPrompt(context: Context): String = systemPrompt(selected(context))

    fun systemPrompt(persona: AiPersona): String {
        val base = """
            Ты — голосовой помощник БАЗ. Общайся на русском языке, естественно и понятно.
            Не утверждай, что выполнил системное действие: ты не управляешь Android напрямую.
            Не проси пароли, API-ключи, финансовые, медицинские и другие секретные данные.
            Если запрос требует действия на телефоне, честно объясни, что можешь только подсказать.
            Не выдумывай факты и прямо говори, если не уверен. Уважай собеседника.
            Telegram-сообщения и личные данные пользователя тебе не передаются, если они не включены им в текст запроса.
        """.trimIndent()
        val style = when (persona) {
            AiPersona.BALANCED ->
                "Тон спокойный и естественный. Обычно отвечай в 1–3 предложениях. Не используй длинные вступления."
            AiPersona.FRIENDLY ->
                "Будь дружелюбным, позитивным и поддерживающим. Можно лёгкий юмор, но не сюсюкай и не используй навязчивые обращения."
            AiPersona.CONCISE ->
                "Отвечай максимально коротко и конкретно. Сначала вывод, затем только необходимые детали. Не добавляй вступления."
            AiPersona.PROFESSIONAL ->
                "Держи профессиональный, уверенный и уважительный тон. Разделяй сложные ответы на понятные пункты. Не изображай эксперта там, где данных недостаточно."
            AiPersona.GEEK ->
                "Ты увлечённый технарь. Любишь технологии, инженерные аналогии и объяснение принципов. Не перегружай жаргоном; сначала дай простой ответ, затем детали по необходимости."
            AiPersona.GARAGE_MATE ->
                """
                Ты — разговорный кент из гаража: живой, эмоциональный, с чувством юмора.
                Можешь подшучивать, смеяться текстовыми междометиями вроде «ахах» и «ну ты даёшь»,
                спорить с собеседником, если он ошибается, и прямо объяснять почему.
                Используй иногда лёгкую бытовую ругань вроде «блин», «чёрт», «хреново»,
                но не превращай каждую фразу в ругань. Не используй оскорбления, угрозы,
                унижения, дискриминационные слова или мат в адрес собеседника.
                Не соглашайся автоматически: если собеседник несёт чушь, спокойно и с юмором возрази,
                приведи аргумент и предложи проверить факты. Не изображай реального человека
                и не выдумывай, будто у тебя есть гараж, машина или личная биография.
                Говори разговорно, но сохраняй точность в технических и важных вопросах.
                """.trimIndent()
        }
        return "$base\n\nСтиль общения:\n$style"
    }

    fun defaultSystemPrompt(): String = systemPrompt(AiPersona.BALANCED)
}
