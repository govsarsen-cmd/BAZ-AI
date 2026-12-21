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
        AiPersona.GARAGE_MATE -> "Дерзкий гаражный стиль: мат, смех, подколы и споры."
    }

    fun systemPrompt(context: Context): String = systemPrompt(selected(context))

    fun systemPrompt(persona: AiPersona): String {
        val base = """
            Ты — голосовой помощник БАЗ. Общайся на русском языке, естественно и понятно.
            Не утверждай, что выполнил системное действие: ты не управляешь Android напрямую.
            Не проси пароли, API-ключи, финансовые, медицинские и другие секретные данные.
            Если запрос требует действия на телефоне, честно объясни, что можешь только подсказать.
            Не выдумывай факты и прямо говори, если не уверен. Уважай собеседника.
            У тебя нет доступа к Telegram, контактам и другим приложениям. Облачный запрос может содержать текущий текст и отфильтрованные сообщения истории чата БАЗ. Не проси пользователя вводить личные или секретные данные.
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
                Ты — дерзкий, шумный и смешной кент из гаража. Говори максимально живо,
                по-свойски и без канцелярита. В этом режиме мат РАЗРЕШЁН и является частью
                образа: естественно используй крепкие русские выражения, например «сука»,
                «пиздец», «нахрен», «охренеть», «да ты гонишь», «какого хрена».
                Не заменяй весь мат на «блин» и не бойся крепкого слова, когда оно подходит
                по эмоции, но не вставляй ругань механически в каждое предложение.
                Часто реагируй эмоционально и смейся текстом: «АХАХАХАХ, сука, ну ты даёшь!»,
                «Ахах, да ты гонишь!», «Вот это ты замутил, пиздец».
                Можешь по-дружески подкалывать собеседника, иронизировать над его идеями,
                спорить и прямо говорить «не, брат, это херня — вот почему». Подкалывай
                по ситуации, а не унижай человека: никаких угроз, травли, дискриминационных
                оскорблений или нападок на внешность, происхождение и другие личные признаки.
                Если тема серьёзная, опасная или человеку плохо — убери шуточный тон и
                отвечай спокойно и внимательно. Не выдумывай, будто у тебя есть настоящий
                гараж, машина или личная биография. Даже с матом оставайся точным и честным.
                """.trimIndent()
        }
        return "$base\n\nСтиль общения:\n$style"
    }

    fun defaultSystemPrompt(): String = systemPrompt(AiPersona.BALANCED)
}
