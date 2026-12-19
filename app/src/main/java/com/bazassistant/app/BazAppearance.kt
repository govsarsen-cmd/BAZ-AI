package com.bazassistant.app

import android.app.Activity
import android.graphics.Color
import android.view.View

data class BazPalette(
    val background: Int,
    val surface: Int,
    val raised: Int,
    val accent: Int,
    val primary: Int,
    val muted: Int,
    val nav: Int,
    val isLight: Boolean
)

/** Shared appearance preferences for the consumer UI and supporting activities. */
object BazAppearance {
    const val PREFS = "baz_interface_preferences"
    const val KEY_THEME = "appearance_theme"
    const val KEY_ACCENT = "accent_color"
    const val KEY_OPACITY = "card_opacity"
    const val KEY_GLOW = "glow_intensity"
    const val KEY_WALLPAPER = "wallpaper_uri"

    private val themes = mapOf(
        "emerald" to BazPalette(Color.rgb(8, 12, 10), Color.rgb(18, 25, 21), Color.rgb(24, 34, 28), Color.rgb(72, 166, 119), Color.rgb(239, 245, 241), Color.rgb(151, 167, 157), Color.rgb(12, 17, 14), false),
        "graphite" to BazPalette(Color.rgb(12, 13, 16), Color.rgb(25, 27, 32), Color.rgb(35, 38, 44), Color.rgb(155, 166, 181), Color.rgb(244, 246, 249), Color.rgb(160, 166, 176), Color.rgb(18, 20, 24), false),
        "midnight" to BazPalette(Color.rgb(7, 10, 22), Color.rgb(16, 22, 39), Color.rgb(24, 32, 54), Color.rgb(112, 145, 224), Color.rgb(239, 243, 255), Color.rgb(153, 165, 194), Color.rgb(11, 15, 29), false),
        "light" to BazPalette(Color.rgb(244, 247, 245), Color.WHITE, Color.rgb(230, 237, 232), Color.rgb(36, 125, 82), Color.rgb(25, 36, 29), Color.rgb(92, 108, 97), Color.rgb(235, 241, 237), true)
    )

    fun palette(activity: Activity): BazPalette = palette(activity as android.content.Context)

    fun palette(context: android.content.Context): BazPalette {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
        val theme = prefs.getString(KEY_THEME, "emerald") ?: "emerald"
        return paletteForTheme(context, theme)
    }

    fun paletteForTheme(context: android.content.Context, theme: String): BazPalette {
        val base = themes[theme] ?: themes.getValue("emerald")
        val customAccent = context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
            .getInt(KEY_ACCENT, 0)
        return if (customAccent != 0) base.copy(accent = customAccent) else base
    }

    fun applySystemBars(activity: Activity) {
        val palette = palette(activity)
        activity.window.statusBarColor = palette.background
        activity.window.navigationBarColor = palette.nav
        @Suppress("DEPRECATION")
        activity.window.decorView.systemUiVisibility =
            if (palette.isLight) View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR else 0
    }

    fun cardColor(context: android.content.Context, palette: BazPalette): Int {
        val opacity = context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
            .getInt(KEY_OPACITY, 92).coerceIn(35, 100) / 100f
        return blend(palette.background, palette.surface, opacity)
    }

    fun glow(context: android.content.Context): Float =
        context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
            .getInt(KEY_GLOW, 55).coerceIn(0, 100) / 100f

    fun blend(background: Int, foreground: Int, amount: Float): Int {
        val t = amount.coerceIn(0f, 1f)
        return Color.rgb(
            (Color.red(background) * (1f - t) + Color.red(foreground) * t).toInt(),
            (Color.green(background) * (1f - t) + Color.green(foreground) * t).toInt(),
            (Color.blue(background) * (1f - t) + Color.blue(foreground) * t).toInt()
        )
    }

    fun dp(context: android.content.Context, value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()
}
