package com.bazassistant.app.ai

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

 data class AiQuotaDecision(
    val allowed: Boolean,
    val message: String,
    val usedToday: Int,
    val dailyLimit: Int
)

object OpenRouterQuota {
    const val DAILY_SOFT_LIMIT = 45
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

        if (usedToday >= DAILY_SOFT_LIMIT) {
            prefs.edit().putString("day", savedDay).putInt("used_today", usedToday).apply()
            return AiQuotaDecision(false, "Достигнут дневной лимит BAZ: $DAILY_SOFT_LIMIT запросов. Лимит обновится завтра.", usedToday, DAILY_SOFT_LIMIT)
        }
        if (usedThisMinute >= MINUTE_LIMIT) {
            return AiQuotaDecision(false, "Слишком много запросов подряд. Подожди около минуты.", usedToday, DAILY_SOFT_LIMIT)
        }

        usedToday += 1
        usedThisMinute += 1
        prefs.edit()
            .putString("day", savedDay)
            .putInt("used_today", usedToday)
            .putLong("minute_bucket", minuteBucket)
            .putInt("used_minute", usedThisMinute)
            .apply()
        return AiQuotaDecision(true, "Запрос зарезервирован.", usedToday, DAILY_SOFT_LIMIT)
    }

    fun status(context: Context): String {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val used = if (prefs.getString("day", "") == today) prefs.getInt("used_today", 0) else 0
        return "$used/$DAILY_SOFT_LIMIT запросов"
    }
}