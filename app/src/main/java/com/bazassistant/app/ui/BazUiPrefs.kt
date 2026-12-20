package com.bazassistant.app.ui

import android.content.Context

enum class BazStyle { AUTO, CLEAN, MATERIAL }

object BazUiPrefs {
    private const val PREFS = "baz_ui_prefs"
    private const val KEY_STYLE = "style"
    private const val KEY_DARK = "dark_mode"
    private const val KEY_REDUCE_MOTION = "reduce_motion"
    private const val KEY_ONBOARDING_DONE = "onboarding_done"

    fun style(context: Context): BazStyle =
        runCatching {
            BazStyle.valueOf(
                context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .getString(KEY_STYLE, BazStyle.AUTO.name) ?: BazStyle.AUTO.name
            )
        }.getOrDefault(BazStyle.AUTO)

    fun darkMode(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_DARK, false)

    fun reduceMotion(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_REDUCE_MOTION, false)

    fun onboardingDone(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ONBOARDING_DONE, false)

    fun saveStyle(context: Context, value: BazStyle) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_STYLE, value.name).apply()
    }

    fun saveDarkMode(context: Context, value: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_DARK, value).apply()
    }

    fun saveReduceMotion(context: Context, value: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_REDUCE_MOTION, value).apply()
    }

    fun completeOnboarding(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ONBOARDING_DONE, true).apply()
    }
}