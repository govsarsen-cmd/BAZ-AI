package com.bazassistant.app.ai

/** Cloud text providers supported by BAZ. No provider is selected as an automatic fallback. */
enum class AiProvider(
    val id: String,
    val displayName: String,
    val defaultModel: String,
    val models: List<String>,
    val requiresAccountId: Boolean = false
) {
    GROQ(
        id = "groq",
        displayName = "Groq",
        defaultModel = "openai/gpt-oss-20b",
        models = listOf("openai/gpt-oss-20b", "openai/gpt-oss-120b", "qwen/qwen3.8-27b")
    ),
    GEMINI(
        id = "gemini",
        displayName = "Google Gemini",
        defaultModel = "gemini-3.8-flash",
        // Gemini 2.5 Flash was retired from the Gemini Developer API on 2026-12-01.
        models = listOf("gemini-3.8-flash", "gemini-3.5-flash-lite")
    ),
    CLOUDFLARE(
        id = "cloudflare",
        displayName = "Cloudflare Workers AI",
        defaultModel = "@cf/zai-org/glm-4.7-flash",
        models = listOf("@cf/zai-org/glm-4.7-flash", "@cf/google/gemma-4-26b-a4b-it"),
        requiresAccountId = true
    ),
    OPENROUTER(
        id = "openrouter",
        displayName = "OpenRouter",
        defaultModel = "openrouter/free",
        models = listOf("openrouter/free")
    );

    companion object {
        fun fromId(value: String?): AiProvider =
            values().firstOrNull { it.id == value } ?: GROQ
    }
}

data class AiProviderSelection(
    val provider: AiProvider,
    val model: String
)

object AiProviderSettings {
    private const val PREFS = "baz_ai_provider_settings"
    private const val KEY_PROVIDER = "selected_provider"
    private const val KEY_BEZMEZHAU_DNS = "bezmezhau_dns_enabled"
    private const val KEY_GEMINI_GOOGLE_SEARCH = "gemini_google_search_enabled"

    fun selection(context: android.content.Context): AiProviderSelection {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
        val provider = AiProvider.fromId(prefs.getString(KEY_PROVIDER, AiProvider.GROQ.id))
        val model = prefs.getString(modelKey(provider), null)
            ?.takeIf { it in provider.models } ?: provider.defaultModel
        return AiProviderSelection(provider, model)
    }

    fun isBezmezhauDnsEnabled(context: android.content.Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
            .getBoolean(KEY_BEZMEZHAU_DNS, false)

    fun setBezmezhauDnsEnabled(context: android.content.Context, enabled: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_BEZMEZHAU_DNS, enabled).apply()
    }

    /** Google Search is a separate, opt-in data-sharing feature and is disabled by default. */
    fun isGeminiGoogleSearchEnabled(context: android.content.Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
            .getBoolean(KEY_GEMINI_GOOGLE_SEARCH, false)

    fun setGeminiGoogleSearchEnabled(context: android.content.Context, enabled: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_GEMINI_GOOGLE_SEARCH, enabled).apply()
    }

    fun setProvider(context: android.content.Context, provider: AiProvider) {
        context.applicationContext.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
            .edit().putString(KEY_PROVIDER, provider.id).apply()
    }

    fun setModel(context: android.content.Context, provider: AiProvider, model: String) {
        require(model in provider.models) { "Неизвестная модель для ${provider.displayName}." }
        context.applicationContext.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
            .edit().putString(modelKey(provider), model).apply()
    }

    private fun modelKey(provider: AiProvider) = "model_${provider.id}"
}
