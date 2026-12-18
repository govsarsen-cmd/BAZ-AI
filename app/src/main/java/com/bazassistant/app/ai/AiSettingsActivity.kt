package com.bazassistant.app.ai

import android.app.Activity
import android.os.Bundle
import android.text.InputType
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import okhttp3.Call

class AiSettingsActivity : Activity() {
    private lateinit var keyStore: OpenRouterKeyStore
    private lateinit var client: OpenRouterClient
    private lateinit var status: TextView
    private var testCall: Call? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        keyStore = OpenRouterKeyStore(this)
        client = OpenRouterClient()
        title = "BAZ · Настройки ИИ"

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(22), dp(20), dp(24))
        }
        root.addView(text("OPENROUTER · STAGE 6", 13f, true))
        root.addView(text("Ключ API", 20f, true, 16))
        root.addView(text("Создай ключ в openrouter.ai/keys и вставь его сюда. Он будет зашифрован ключом Android Keystore и не попадёт в исходники или журналы.", 14f, false, 8))

        val cloudConsent = CheckBox(this).apply {
            text = "Разрешаю отправлять в OpenRouter распознанный текст моих несекретных вопросов и ограниченный контекст разговора. Аудио, API-ключи и Telegram-уведомления не отправляются. Согласие можно отключить здесь."
            isChecked = OpenRouterPrivacy.isCloudTextAllowed(this@AiSettingsActivity)
            setOnCheckedChangeListener { _, checked ->
                OpenRouterPrivacy.setCloudTextAllowed(this@AiSettingsActivity, checked)
            }
        }
        root.addView(cloudConsent, params(8))

        val keyInput = EditText(this).apply {
            hint = "sk-or-v1-…"
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        root.addView(keyInput, params(8))

        root.addView(makeButton("СОХРАНИТЬ КЛЮЧ") {
            try {
                keyStore.saveApiKey(keyInput.text?.toString().orEmpty())
                keyInput.text?.clear()
                status.text = "Ключ сохранён в Android Keystore. Значение не отображается."
                updateQuota(status)
            } catch (error: Exception) {
                status.text = error.message ?: "Не удалось сохранить ключ."
            }
        }, params(10))

        root.addView(makeButton("ПРОВЕРИТЬ OPENROUTER · 1 ЗАПРОС") {
            testConnection()
        }, params(8))

        root.addView(makeButton("УДАЛИТЬ СОХРАНЁННЫЙ КЛЮЧ") {
            testCall?.cancel()
            testCall = null
            keyStore.clearApiKey()
            status.text = "Ключ удалён."
            updateQuota(status)
        }, params(8))

        status = text("Ключ ещё не проверялся.", 14f, false, 16)
        root.addView(status)
        root.addView(text("Маршрут: openrouter/free. Бесплатные модели могут быть перегружены и иметь отдельные ограничения. BAZ использует локальный мягкий предел 45 запросов в сутки и 20 в минуту. Неудачные отправленные запросы тоже расходуют квоту.", 12f, false, 16))
        root.addView(text("В облако отправляется только распознанный текст текущего вопроса и ограниченный контекст диалога после твоего согласия. Аудио, ключи и Telegram-уведомления не отправляются. Очевидные секреты и медицинские/платёжные сведения блокируются локальным фильтром.", 12f, false, 10))
        root.addView(makeButton("ЗАКРЫТЬ") { finish() }, params(12))
        setContentView(ScrollView(this).apply { addView(root) })
        updateQuota(status)
    }

    private fun testConnection() {
        val key = try { keyStore.readApiKey() } catch (_: Exception) { null }
        if (key.isNullOrBlank()) {
            status.text = "Сначала сохрани API-ключ."
            return
        }
        testCall?.cancel()
        val quota = OpenRouterQuota.reserve(this)
        if (!quota.allowed) {
            status.text = quota.message
            return
        }
        val answer = StringBuilder()
        status.text = "Проверяю подключение… ${quota.usedToday}/${quota.dailyLimit} запросов сегодня."
        testCall = client.stream(key, emptyList(), "Ответь одной короткой фразой: подключение BAZ работает.", object : OpenRouterStreamListener {
            override fun onDelta(text: String) {
                answer.append(text)
                runOnUiThread { status.text = answer.toString() }
            }
            override fun onComplete() {
                runOnUiThread {
                    status.text = "Подключение работает. Ответ: ${answer.toString().trim()}\n${OpenRouterQuota.status(this@AiSettingsActivity)}"
                    testCall = null
                }
            }
            override fun onError(message: String) {
                runOnUiThread {
                    status.text = "$message\nЗапрос не повторялся автоматически."
                    testCall = null
                }
            }
        })
    }

    override fun onDestroy() {
        testCall?.cancel()
        client.shutdown()
        super.onDestroy()
    }

    private fun updateQuota(view: TextView) {
        val keyPresent = try { !keyStore.readApiKey().isNullOrBlank() } catch (_: Exception) { false }
        view.text = "API-ключ: ${if (keyPresent) "сохранён" else "не задан"}\n${OpenRouterQuota.status(this)}"
    }

    private fun makeButton(label: String, action: () -> Unit): Button = Button(this).apply {
        text = label
        isAllCaps = false
        setOnClickListener { action() }
        minHeight = dp(48)
    }

    private fun text(value: String, size: Float, bold: Boolean, top: Int = 0): TextView = TextView(this).apply {
        text = value
        textSize = size
        if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
        setPadding(0, dp(top), 0, dp(4))
    }

    private fun params(top: Int) = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT
    ).apply { topMargin = dp(top) }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}