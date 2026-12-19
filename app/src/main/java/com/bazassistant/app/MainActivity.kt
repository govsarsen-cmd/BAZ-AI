package com.bazassistant.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import com.bazassistant.app.ai.AiSettingsActivity

/** Minimalist consumer interface. The original diagnostic screen lives in DeveloperActivity. */
class MainActivity : Activity() {
    private val bg = Color.rgb(8, 12, 10)
    private val surface = Color.rgb(18, 25, 21)
    private val surface2 = Color.rgb(24, 34, 28)
    private val green = Color.rgb(72, 166, 119)
    private val textMain = Color.rgb(239, 245, 241)
    private val textMuted = Color.rgb(151, 167, 157)
    private lateinit var contentHost: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = bg
        window.navigationBarColor = bg
        buildShell()
        showHome()
    }

    private fun buildShell() {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(bg) }
        contentHost = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        root.addView(contentHost)
        val nav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(8), dp(12), dp(12))
            setBackgroundColor(Color.rgb(12, 17, 14))
        }
        nav.addView(navButton("Главная") { showHome() }, weightedParams())
        nav.addView(navButton("Команды") { open(CustomCommandsActivity::class.java) }, weightedParams())
        nav.addView(navButton("Настройки") { showSettings() }, weightedParams())
        root.addView(nav)
        setContentView(root)
    }

    private fun showHome() {
        contentHost.removeAllViews()
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(22), dp(28), dp(22), dp(24)) }
        page.addView(label("BAZ", 31f, textMain, true))
        page.addView(label("Твой голосовой помощник", 15f, textMuted, false, 3))
        val hero = card().apply { gravity = Gravity.CENTER }
        hero.addView(label("ГОТОВ К РАБОТЕ", 11f, green, true))
        hero.addView(label("Чем могу помочь?", 23f, textMain, true, 12))
        hero.addView(label("Запускай голосовой режим или управляй своими командами.", 14f, textMuted, false, 8).apply { gravity = Gravity.CENTER })
        hero.addView(actionButton("Начать разговор", green) { open(VoiceLoopActivity::class.java) }, params(22))
        page.addView(hero, params(28))
        page.addView(label("БЫСТРЫЙ ДОСТУП", 11f, textMuted, true, 26))
        page.addView(actionButton("Мои голосовые команды", surface2) { open(CustomCommandsActivity::class.java) }, params(10))
        page.addView(actionButton("Управление телефоном", surface2) { open(SystemControlCenterActivity::class.java) }, params(9))
        page.addView(actionButton("Настройки искусственного интеллекта", surface2) { open(AiSettingsActivity::class.java) }, params(9))
        page.addView(label("Локальные команды могут работать без интернета. Для облачных ответов требуется подключение и настроенный провайдер.", 12f, textMuted, false, 20))
        contentHost.addView(ScrollView(this).apply { isFillViewport = true; addView(page) })
    }

    private fun showSettings() {
        contentHost.removeAllViews()
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(22), dp(28), dp(22), dp(24)) }
        page.addView(label("Настройки", 28f, textMain, true))
        page.addView(label("Внешний вид и дополнительные возможности BAZ", 14f, textMuted, false, 5))
        val themeCard = card()
        themeCard.addView(label("ТЕМА ПРИЛОЖЕНИЯ", 11f, green, true))
        themeCard.addView(label("Изумрудная · AMOLED", 17f, textMain, true, 9))
        themeCard.addView(label("Чёрный фон, графитовые поверхности и спокойный зелёный акцент.", 13f, textMuted, false, 5))
        page.addView(themeCard, params(22))
        val aiCard = card()
        aiCard.addView(label("ИСКУССТВЕННЫЙ ИНТЕЛЛЕКТ", 11f, green, true))
        aiCard.addView(label("Облачные провайдеры", 17f, textMain, true, 8))
        aiCard.addView(actionButton("Открыть настройки ИИ", surface2) { open(AiSettingsActivity::class.java) }, params(12))
        page.addView(aiCard, params(12))
        val devCard = card()
        devCard.addView(label("ДЛЯ РАЗРАБОТЧИКА", 11f, green, true))
        devCard.addView(label("Старый технический интерфейс", 17f, textMain, true, 8))
        devCard.addView(label("Включи режим разработчика, чтобы открыть прежнюю панель тестирования, журналов и диагностики.", 13f, textMuted, false, 5))
        val devSwitch = Switch(this).apply {
            text = "Режим разработчика"
            textSize = 14f
            setTextColor(textMain)
            isChecked = getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(KEY_DEV_MODE, false)
            setOnCheckedChangeListener { _, checked ->
                getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_DEV_MODE, checked).apply()
                updateDeveloperButton(devCard, checked)
            }
        }
        devCard.addView(devSwitch, params(14))
        val developerButton = actionButton("Открыть старый интерфейс разработчика", surface2) {
            if (getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(KEY_DEV_MODE, false)) open(DeveloperActivity::class.java)
            else AlertDialog.Builder(this).setMessage("Сначала включи режим разработчика.").setPositiveButton("Хорошо", null).show()
        }
        developerButton.tag = "developer-entry"
        devCard.addView(developerButton, params(8))
        developerButton.visibility = if (devSwitch.isChecked) View.VISIBLE else View.GONE
        page.addView(devCard, params(12))
        page.addView(label("Переключение интерфейса не меняет настройки распознавания, голосовой движок или сохранённые команды.", 12f, textMuted, false, 18))
        contentHost.addView(ScrollView(this).apply { isFillViewport = true; addView(page) })
    }

    private fun updateDeveloperButton(card: LinearLayout, enabled: Boolean) {
        for (i in 0 until card.childCount) {
            val child = card.getChildAt(i)
            if (child.tag == "developer-entry") child.visibility = if (enabled) View.VISIBLE else View.GONE
        }
    }

    private fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(18), dp(18), dp(18), dp(18))
        background = rounded(surface, 20)
    }

    private fun open(target: Class<*>) { startActivity(Intent(this, target)) }

    private fun navButton(value: String, click: () -> Unit) = Button(this).apply {
        text = value; isAllCaps = false; textSize = 12f; setTextColor(textMuted)
        background = rounded(Color.TRANSPARENT, 12); minHeight = dp(44); setOnClickListener { click() }
    }

    private fun actionButton(value: String, color: Int, click: () -> Unit) = Button(this).apply {
        text = value; isAllCaps = false; textSize = 14f
        setTextColor(if (color == green) Color.BLACK else textMain)
        background = rounded(color, 14); minHeight = dp(50); setOnClickListener { click() }
    }

    private fun label(value: String, size: Float, color: Int, bold: Boolean, top: Int = 0) = TextView(this).apply {
        text = value; textSize = size; setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
        setLineSpacing(dp(3).toFloat(), 1f); layoutParams = params(top)
    }

    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(radius).toFloat() }
    private fun params(top: Int) = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(top) }
    private fun weightedParams() = LinearLayout.LayoutParams(0, dp(48), 1f)
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val PREFS = "baz_interface_preferences"
        private const val KEY_DEV_MODE = "developer_mode_enabled"
    }
}
