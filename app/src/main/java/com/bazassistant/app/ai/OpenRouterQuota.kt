package com.bazassistant.app.ai

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

 data class AiQuotaDecision(
    val allowed: Boolean,
    val message: String,
    val usedToday: Int,
    val dailyLimit: Int,
    internal val reservationDay: String? = null,
    internal val reservationMinute: Long? = null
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
        return AiQuotaDecision(true, "Запрос зарезервирован.", usedToday, DAILY_SOFT_LIMIT, savedDay, minuteBucket)
    }

    /**
     * Refunds a reservation when a request fails or is cancelled before completion.
     * The day/minute stamps prevent a late callback from decrementing a newer period.
     */
    @Synchronized
    fun release(context: Context, reservation: AiQuotaDecision?) {
        if (reservation?.allowed != true) return
        val day = reservation.reservationDay ?: return
        val minute = reservation.reservationMinute ?: return
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val currentDay = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val editor = prefs.edit()
        if (prefs.getString("day", "") == day && currentDay == day) {
            editor.putInt("used_today", (prefs.getInt("used_today", 0) - 1).coerceAtLeast(0))
        }
        if (prefs.getLong("minute_bucket", -1L) == minute && System.currentTimeMillis() / 60_000L == minute) {
            editor.putInt("used_minute", (prefs.getInt("used_minute", 0) - 1).coerceAtLeast(0))
        }
        editor.commit()
    }

    /** Refunds a reservation on failure/cancellation without touching a newer day or minute. */
    @Synchronized
    fun release(context: Context, reservation: AiQuotaDecision?) {
        if (reservation?.allowed != true) return
        val day = reservation.reservationDay ?: return
        val minute = reservation.reservationMinute ?: return
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val currentDay = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val editor = prefs.edit()
        if (prefs.getString("day", "") == day && currentDay == day) {
            editor.putInt("used_today", (prefs.getInt("used_today", 0) - 1).coerceAtLeast(0))
        }
        if (prefs.getLong("minute_bucket", -1L) == minute && System.currentTimeMillis() / 60_000L == minute) {
            editor.putInt("used_minute", (prefs.getInt("used_minute", 0) - 1).coerceAtLeast(0))
        }
        editor.commit()
    }

    fun status(context: Context): String {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val used = if (prefs.getString("day", "") == today) prefs.getInt("used_today", 0) else 0
        return "$used/$DAILY_SOFT_LIMIT запросов"
    }
}