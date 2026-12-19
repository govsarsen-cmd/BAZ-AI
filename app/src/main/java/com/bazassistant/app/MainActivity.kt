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

/**
 * BAZ consumer shell. Keeps the existing voice/command engines in their own activities
 * and provides persistent navigation, appearance preferences and a separate developer entry.
 */
class MainActivity : Activity() {
    private data class Palette(
        val background: Int,
        val surface: Int,
        val raised: Int,
        val accent: Int,
        val primary: Int,
        val muted: Int,
        val nav: Int
    )

    private val palettes = mapOf(
        "emerald" to Palette(Color.rgb(8, 12, 10), Color.rgb(18, 25, 21), Color.rgb(24, 34, 28), Color.rgb(72, 166, 119), Color.rgb(239, 245, 241), Color.rgb(151, 167, 157), Color.rgb(12, 17, 14)),
        "graphite" to Palette(Color.rgb(12, 13, 16), Color.rgb(25, 27, 32), Color.rgb(35, 38, 44), Color.rgb(155, 166, 181), Color.rgb(244, 246, 249), Color.rgb(160, 166, 176), Color.rgb(18, 20, 24)),
        "midnight" to Palette(Color.rgb(7, 10, 22), Color.rgb(16, 22, 39), Color.rgb(24, 32, 54), Color.rgb(112, 145, 224), Color.rgb(239, 243, 255), Color.rgb(153, 165, 194), Color.rgb(11, 15, 29)),
        "light" to Palette(Color.rgb(244, 247, 245), Color.WHITE, Color.rgb(230, 237, 232), Color.rgb(36, 125, 82), Color.rgb(25, 36, 29), Color.rgb(92, 108, 97), Color.rgb(235, 241, 237))
    )

    private val themeNames = mapOf(
        "emerald" to "Изумрудная",
        "graphite" to "Графит",
        "midnight" to "Полночь",
        "light" to "Светлая"
    )

    private lateinit var palette: Palette
    private lateinit var contentHost: LinearLayout
    private lateinit var navButtons: List<Button>
    private var selectedTab = TAB_HOME

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        selectedTab = getSharedPreferences(PREFS, MODE_PRIVATE).getInt(KEY_TAB, TAB_HOME).coerceIn(TAB_HOME, TAB_SETTINGS)
        applyPalette()
        buildShell()
        showTab(selectedTab)
    }

    override fun onResume() {
        super.onResume()
        applyPalette()
        if (::contentHost.isInitialized) showTab(selectedTab)
    }

    private fun applyPalette() {
        val key = getSharedPreferences(PREFS, MODE_PRIVATE).getString(KEY_THEME, "emerald") ?: "emerald"
        palette = palettes[key] ?: palettes.getValue("emerald")
        window.statusBarColor = palette.background
        window.navigationBarColor = palette.background
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = if (key == "light") View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR else 0
    }

    private fun buildShell() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(palette.background)
        }
        contentHost = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        root.addView(contentHost)
        val nav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(7), dp(10), dp(9))
            setBackgroundColor(palette.nav)
        }
        navButtons = listOf(
            navButton("Главная", TAB_HOME),
            navButton("Команды", TAB_COMMANDS),
            navButton("Настройки", TAB_SETTINGS)
        )
        navButtons.forEach { nav.addView(it, weightedParams()) }
        root.addView(nav)
        setContentView(root)
        updateNavigation()
    }

    private fun showTab(tab: Int) {
        selectedTab = tab.coerceIn(TAB_HOME, TAB_SETTINGS)
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putInt(KEY_TAB, selectedTab).apply()
        updateNavigation()
        when (selectedTab) {
            TAB_HOME -> showHome()
            TAB_COMMANDS -> showCommands()
            else -> showSettings()
        }
    }

    private fun updateNavigation() {
        if (!::navButtons.isInitialized) return
        navButtons.forEachIndexed { index, button ->
            val selected = index == selectedTab
            button.setTextColor(if (selected) palette.accent else palette.muted)
            button.background = rounded(if (selected) palette.raised else Color.TRANSPARENT, 12)
        }
    }

    private fun showHome() {
        contentHost.removeAllViews()
        val page = page()
        page.addView(label("BAZ", 31f, palette.primary, true))
        page.addView(label("Твой голосовой помощник", 15f, palette.muted, false, 3))
        val hero = card().apply { gravity = Gravity.CENTER }
        hero.addView(label("ГОТОВ К РАБОТЕ", 11f, palette.accent, true))
        hero.addView(label("Чем могу помочь?", 23f, palette.primary, true, 12))
        hero.addView(label("Запускай голосовой режим или управляй своими командами.", 14f, palette.muted, false, 8).apply { gravity = Gravity.CENTER })
        hero.addView(actionButton("Начать разговор", palette.accent, true) { open(VoiceLoopActivity::class.java) }, params(22))
        page.addView(hero, params(28))
        page.addView(label("БЫСТРЫЙ ДОСТУП", 11f, palette.muted, true, 26))
        page.addView(actionButton("Мои голосовые команды", palette.raised) { showTab(TAB_COMMANDS) }, params(10))
        page.addView(actionButton("Управление телефоном", palette.raised) { open(SystemControlCenterActivity::class.java) }, params(9))
        page.addView(actionButton("Настройки искусственного интеллекта", palette.raised) { open(AiSettingsActivity::class.java) }, params(9))
        page.addView(label("Локальные команды доступны без интернета. Облачные ответы требуют подключения и настроенного провайдера.", 12f, palette.muted, false, 20))
        contentHost.addView(ScrollView(this).apply { isFillViewport = true; addView(page) })
    }

    private fun showCommands() {
        contentHost.removeAllViews()
        val page = page()
        page.addView(label("Команды", 28f, palette.primary, true))
        page.addView(label("Твои голосовые сценарии", 14f, palette.muted, false, 5))
        val commandCard = card()
        commandCard.addView(label("ЛОКАЛЬНЫЕ КОМАНДЫ", 11f, palette.accent, true))
        commandCard.addView(label("Создавай собственные фразы и связывай их с разрешёнными действиями телефона. Выполнение локальных команд не требует облачного ИИ.", 14f, palette.muted, false, 9))
        commandCard.addView(actionButton("Открыть редактор команд", palette.raised) { open(CustomCommandsActivity::class.java) }, params(16))
        page.addView(commandCard, params(20))
        val controlCard = card()
        controlCard.addView(label("УПРАВЛЕНИЕ УСТРОЙСТВОМ", 11f, palette.accent, true))
        controlCard.addView(label("Отдельный центр системных настроек и быстрых переходов Android.", 14f, palette.muted, false, 9))
        controlCard.addView(actionButton("Открыть центр управления", palette.raised) { open(SystemControlCenterActivity::class.java) }, params(16))
        page.addView(controlCard, params(12))
        contentHost.addView(ScrollView(this).apply { isFillViewport = true; addView(page) })
    }

    private fun showSettings() {
        contentHost.removeAllViews()
        val page = page()
        page.addView(label("Настройки", 28f, palette.primary, true))
        page.addView(label("Внешний вид и дополнительные возможности BAZ", 14f, palette.muted, false, 5))

        val themeCard = card()
        themeCard.addView(label("ВНЕШНИЙ ВИД", 11f, palette.accent, true))
        val currentTheme = getSharedPreferences(PREFS, MODE_PRIVATE).getString(KEY_THEME, "emerald") ?: "emerald"
        themeCard.addView(label("Тема: ${themeNames[currentTheme] ?: themeNames.getValue("emerald")}", 16f, palette.primary, true, 9))
        themeCard.addView(label("Выбор сохраняется и применяется ко всем экранам главного интерфейса.", 13f, palette.muted, false, 5))
        themeCard.addView(actionButton("Выбрать тему", palette.raised) { chooseTheme() }, params(12))
        page.addView(themeCard, params(20))

        val aiCard = card()
        aiCard.addView(label("ИСКУССТВЕННЫЙ ИНТЕЛЛЕКТ", 11f, palette.accent, true))
        aiCard.addView(label("Облачные провайдеры", 17f, palette.primary, true, 8))
        aiCard.addView(actionButton("Открыть настройки ИИ", palette.raised) { open(AiSettingsActivity::class.java) }, params(12))
        page.addView(aiCard, params(12))

        val devCard = card()
        devCard.addView(label("ДЛЯ РАЗРАБОТЧИКА", 11f, palette.accent, true))
        devCard.addView(label("Старая техническая панель", 17f, palette.primary, true, 8))
        devCard.addView(label("Диагностика, журналы, тест микрофона и GigaAM остаются отдельно от обычного интерфейса.", 13f, palette.muted, false, 5))
        val devSwitch = Switch(this).apply {
            text = "Режим разработчика"
            textSize = 14f
            setTextColor(palette.primary)
            isChecked = getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(KEY_DEV_MODE, false)
            setOnCheckedChangeListener { _, checked ->
                getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_DEV_MODE, checked).apply()
                developerButtonVisibility(devCard, checked)
            }
        }
        devCard.addView(devSwitch, params(14))
        val developerButton = actionButton("Открыть панель разработчика", palette.raised) {
            if (getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(KEY_DEV_MODE, false)) open(DeveloperActivity::class.java)
            else AlertDialog.Builder(this).setMessage("Сначала включи режим разработчика.").setPositiveButton("Хорошо", null).show()
        }
        developerButton.tag = DEV_ENTRY_TAG
        devCard.addView(developerButton, params(8))
        developerButton.visibility = if (devSwitch.isChecked) View.VISIBLE else View.GONE
        page.addView(devCard, params(12))
        page.addView(label("Переключение темы и интерфейса не меняет настройки распознавания, голосовой движок или сохранённые команды.", 12f, palette.muted, false, 18))
        contentHost.addView(ScrollView(this).apply { isFillViewport = true; addView(page) })
    }

    private fun chooseTheme() {
        val keys = themeNames.keys.toList()
        val labels = keys.map { themeNames.getValue(it) }.toTypedArray()
        val current = getSharedPreferences(PREFS, MODE_PRIVATE).getString(KEY_THEME, "emerald")
        val checked = keys.indexOf(current).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle("Тема BAZ")
            .setSingleChoiceItems(labels, checked) { dialog, which ->
                getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(KEY_THEME, keys[which]).apply()
                dialog.dismiss()
                applyPalette()
                buildShell()
                showTab(TAB_SETTINGS)
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun developerButtonVisibility(card: LinearLayout, enabled: Boolean) {
        for (i in 0 until card.childCount) {
            val child = card.getChildAt(i)
            if (child.tag == DEV_ENTRY_TAG) child.visibility = if (enabled) View.VISIBLE else View.GONE
        }
    }

    private fun page() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(22), dp(28), dp(22), dp(24))
        setBackgroundColor(palette.background)
    }

    private fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(18), dp(18), dp(18), dp(18))
        background = rounded(palette.surface, 20)
    }

    private fun open(target: Class<*>) { startActivity(Intent(this, target)) }

    private fun navButton(value: String, tab: Int) = Button(this).apply {
        text = value
        isAllCaps = false
        textSize = 12f
        minHeight = dp(44)
        setOnClickListener { showTab(tab) }
    }

    private fun actionButton(value: String, color: Int, primary: Boolean = false, click: () -> Unit) = Button(this).apply {
        text = value
        isAllCaps = false
        textSize = 14f
        setTextColor(if (primary) Color.BLACK else palette.primary)
        background = rounded(color, 14)
        minHeight = dp(50)
        setOnClickListener { click() }
    }

    private fun label(value: String, size: Float, color: Int, bold: Boolean, top: Int = 0) = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
        setLineSpacing(dp(3).toFloat(), 1f)
        layoutParams = params(top)
    }

    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }

    private fun params(top: Int) = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
    ).apply { topMargin = dp(top) }

    private fun weightedParams() = LinearLayout.LayoutParams(0, dp(48), 1f)
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val PREFS = "baz_interface_preferences"
        private const val KEY_DEV_MODE = "developer_mode_enabled"
        private const val KEY_THEME = "appearance_theme"
        private const val KEY_TAB = "selected_tab"
        private const val DEV_ENTRY_TAG = "developer-entry"
        private const val TAB_HOME = 0
        private const val TAB_COMMANDS = 1
        private const val TAB_SETTINGS = 2
    }
}
