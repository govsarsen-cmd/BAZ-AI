package com.bazassistant.app

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.bazassistant.app.commands.CustomVoiceCommand
import com.bazassistant.app.commands.CustomVoiceCommandStore
import com.bazassistant.app.commands.LocalCommandEngine

/** UI for creating, editing and deleting personal voice shortcuts. */
class CustomCommandsActivity : Activity() {
    private val palette: BazPalette by lazy { BazAppearance.palette(this) }
    private lateinit var store: CustomVoiceCommandStore
    private lateinit var engine: LocalCommandEngine
    private lateinit var phraseInput: EditText
    private lateinit var stepsInput: EditText
    private lateinit var listContainer: LinearLayout
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        BazAppearance.applySystemBars(this)
        title = "BAZ · Мои команды"
        store = CustomVoiceCommandStore(this)
        engine = LocalCommandEngine(this)
        buildScreen()
        refreshList()
    }

    private fun buildScreen() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(24))
            setBackgroundColor(palette.background)
        }
        root.addView(label("МОИ ГОЛОСОВЫЕ КОМАНДЫ", 22f, palette.primary, true))
        root.addView(label(
            "Придумай фразу и добавь до шести действий. Каждое действие — отдельная строка. " +
                "Команды сохраняются на этом телефоне и работают без интернета.",
            14f, palette.muted, false, 8
        ))

        root.addView(label("ФРАЗА ДЛЯ ЗАПУСКА", 12f, palette.accent, true, 20))
        phraseInput = EditText(this).apply {
            hint = "например: я дома"
            setTextColor(palette.primary)
            setHintTextColor(palette.muted)
            setSingleLine(true)
            textSize = 16f
            setPadding(dp(12), dp(10), dp(12), dp(10))
            setBackgroundColor(palette.raised)
        }
        root.addView(phraseInput, params(8))

        root.addView(label("ДЕЙСТВИЯ (КАЖДОЕ С НОВОЙ СТРОКИ)", 12f, palette.accent, true, 16))
        stepsInput = EditText(this).apply {
            hint = "включи фонарик\nоткрой настройки Wi-Fi"
            setTextColor(palette.primary)
            setHintTextColor(palette.muted)
            textSize = 15f
            minLines = 3
            maxLines = 6
            gravity = android.view.Gravity.TOP
            setPadding(dp(12), dp(10), dp(12), dp(10))
            setBackgroundColor(palette.raised)
        }
        root.addView(stepsInput, params(8))

        root.addView(label(
            "Разрешены только безопасные локальные команды БАЗ: фонарик, громкость, запуск приложений, " +
                "системные настройки, таймер, дата, время и простые вычисления. Удаление данных и отправка сообщений недоступны.",
            12f, palette.accent, false, 10
        ))
        root.addView(actionButton("СОХРАНИТЬ КОМАНДУ", palette.accent) { saveCommand() }, params(16))
        status = label("Команды хранятся только в приложении.", 13f, palette.muted, false, 12)
        root.addView(status)

        root.addView(label("СОЗДАННЫЕ КОМАНДЫ", 15f, palette.primary, true, 24))
        listContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(listContainer, params(8))

        root.addView(label(
            "Пример: фраза «я дома», действия «включи фонарик» и «открой настройки Wi-Fi». " +
                "Скажи: «Эй, Баз, я дома».",
            12f, palette.muted, false, 20
        ))
        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun saveCommand() {
        val phrase = phraseInput.text.toString().trim()
        val steps = stepsInput.text.toString().lines().map { it.trim() }.filter { it.isNotBlank() }
        if (phrase.length !in 3..72) {
            status.text = "Фраза должна содержать от 3 до 72 символов."
            return
        }
        if (steps.isEmpty() || steps.size > 6) {
            status.text = "Добавь от одного до шести действий."
            return
        }
        if (steps.any { it.length > 180 }) {
            status.text = "Каждая команда должна содержать не более 180 символов."
            return
        }
        val invalid = steps.firstOrNull { !engine.isAllowedCustomAction(it) }
        if (invalid != null) {
            status.text = "Не разрешено действие: «$invalid». Используй поддерживаемые локальные команды."
            return
        }
        if (!store.save(phrase, steps)) {
            status.text = "Не удалось сохранить. Лимит — 30 команд; проверь фразу."
            return
        }
        phraseInput.text.clear()
        stepsInput.text.clear()
        status.text = "Команда сохранена. Можно произнести её после «Эй, Баз»."
        refreshList()
    }

    private fun refreshList() {
        if (!::listContainer.isInitialized) return
        listContainer.removeAllViews()
        val commands = store.list()
        if (commands.isEmpty()) {
            listContainer.addView(label("Пока нет собственных команд.", 14f, palette.muted, false))
            return
        }
        commands.forEach { command ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(12), dp(12), dp(12))
                setBackgroundColor(palette.surface)
            }
            card.addView(label("«${command.phrase}»", 16f, palette.primary, true))
            card.addView(label(command.steps.mapIndexed { i, step -> "${i + 1}. $step" }.joinToString("\n"), 13f, palette.muted, false, 6))
            val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            buttons.addView(actionButton("ИЗМЕНИТЬ", palette.raised) {
                phraseInput.setText(command.phrase)
                stepsInput.setText(command.steps.joinToString("\n"))
                status.text = "Измени поля и нажми «Сохранить». Фраза с тем же названием будет обновлена."
                phraseInput.requestFocus()
            }, LinearLayout.LayoutParams(0, dp(44), 1f))
            buttons.addView(actionButton("УДАЛИТЬ", 0xFF8C3D46.toInt()) {
                AlertDialog.Builder(this)
                    .setTitle("Удалить команду?")
                    .setMessage("Команда «${command.phrase}» будет удалена.")
                    .setNegativeButton("Отмена", null)
                    .setPositiveButton("Удалить") { _, _ ->
                        store.delete(command.phrase)
                        refreshList()
                        status.text = "Команда удалена."
                    }
                    .show()
            }, LinearLayout.LayoutParams(0, dp(44), 1f))
            card.addView(buttons, params(8))
            listContainer.addView(card, params(8))
        }
    }

    override fun onDestroy() {
        engine.shutdown()
        super.onDestroy()
    }

    private fun label(value: String, size: Float, color: Int, bold: Boolean, top: Int = 0): TextView =
        TextView(this).apply {
            text = value
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
            setLineSpacing(dp(3).toFloat(), 1f)
            layoutParams = params(top)
        }

    private fun actionButton(value: String, color: Int, click: () -> Unit): Button =
        Button(this).apply {
            text = value
            textSize = 12f
            isAllCaps = false
            setTextColor(palette.primary)
            setBackgroundColor(color)
            minHeight = dp(44)
            setOnClickListener { click() }
        }

    private fun params(top: Int): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = dp(top) }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
