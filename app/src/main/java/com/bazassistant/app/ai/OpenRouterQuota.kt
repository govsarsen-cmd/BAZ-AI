package com.bazassistant.app.ai

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class AiQuotaDecision(
    val allowed: Boolean,
    val message: String,
    val usedToday: Int
)

object OpenRouterQuota {
    // Daily BAZ request cap is disabled. Provider-side limits still apply.
    private const val MINUTE_LIMIT = 20
    private const val PREFS = "baz_openrouter_quota"

    @Synchronized
    fun reserve(context: Context): AiQuotaDecision {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        var savedDay = prefs.getString("day", "") ?: ""
        var usedToday = prefs.getInt("used_today", 0)
        if (savedDay != today) {
            savedDay = today
            usedToday = 0
        }
        val minuteBucket = System.currentTimeMillis() / 60_000L
        val savedMinute = prefs.getLong("minute_bucket", -1L)
        var usedThisMinute = if (savedMinute == minuteBucket) prefs.getInt("used_minute", 0) else 0

        // Keep only a short burst guard; there is no app-imposed daily cap.
        if (usedThisMinute >= MINUTE_LIMIT) {
            return AiQuotaDecision(false, "Слишком много запросов подряд. Подожди около минуты.", usedToday)
        }

        usedToday += 1
        usedThisMinute += 1
        prefs.edit()
            .putString("day", savedDay)
            .putInt("used_today", usedToday)
            .putLong("minute_bucket", minuteBucket)
            .putInt("used_minute", usedThisMinute)
            .apply()
        return AiQuotaDecision(true, "Запрос зарезервирован.", usedToday)
    }

    fun status(context: Context): String {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val used = if (prefs.getString("day", "") == today) prefs.getInt("used_today", 0) else 0
        return "$used запросов сегодня · дневной лимит отключён"
    }
}