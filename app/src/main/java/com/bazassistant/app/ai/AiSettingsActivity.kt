package com.bazassistant.app.ai

import android.app.Activity
import com.bazassistant.app.BazAppearance
import com.bazassistant.app.BazPalette
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import okhttp3.Call

class AiSettingsActivity : Activity() {
    private val palette: BazPalette by lazy { BazAppearance.palette(this) }
    private lateinit var credentialStore: AiCredentialStore
    private lateinit var client: AiProviderClient
    private lateinit var providerSpinner: Spinner
    private lateinit var modelSpinner: Spinner
    private lateinit var keyInput: EditText
    private lateinit var accountIdInput: EditText
    private lateinit var accountIdLabel: TextView
    private lateinit var status: TextView
    private lateinit var bezmezhauDnsCheckBox: CheckBox
    private lateinit var geminiGoogleSearchCheckBox: CheckBox
    private var testCall: Call? = null
    private var testGeneration = 0L
    private var updatingModels = false
    private var selectedProvider: AiProvider = AiProvider.GROQ

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        BazAppearance.applySystemBars(this)
        credentialStore = AiCredentialStore(this)
        client = AiProviderClient(this)
        title = "BAZ · Провайдеры ИИ"

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(22), dp(20), dp(24))
            setBackgroundColor(palette.background)
        }

        root.addView(text("BAZ AI · MULTI-PROVIDER", 13f, true))
        root.addView(text("Провайдер", 18f, true, 16))
        providerSpinner = Spinner(this)
        providerSpinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_item,
            AiProvider.values().map { it.displayName }
        ).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        root.addView(providerSpinner, params(6))

        root.addView(text("Модель", 18f, true, 14))
        modelSpinner = Spinner(this)
        root.addView(modelSpinner, params(6))

        root.addView(text(
            "API-ключ каждого провайдера хранится отдельно и шифруется AES-GCM ключом Android Keystore. " +
                "Ключи не записываются в исходники и журналы.",
            13f, false, 12
        ))

        keyInput = EditText(this).apply {
            hint = "Вставь API-ключ"
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setTextColor(palette.primary)
            setHintTextColor(palette.muted)
            setBackgroundColor(palette.surface)
        }
        root.addView(keyInput, params(8))

        accountIdLabel = text("Cloudflare Account ID", 14f, true, 8)
        root.addView(accountIdLabel)
        accountIdInput = EditText(this).apply {
            hint = "32 символа из Cloudflare Dashboard"
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT
            setTextColor(palette.primary)
            setHintTextColor(palette.muted)
            setBackgroundColor(palette.surface)
        }
        root.addView(accountIdInput, params(4))
        root.addView(text(
            "Облачные модели могут тарифицироваться по числу входных и выходных токенов. Особенно проверь цены и лимиты Groq и Cloudflare Workers AI в своём аккаунте; наличие модели в списке не означает бесплатное использование.",
            11f, false, 4
        ))

        val cloudConsent = CheckBox(this).apply {
            setTextColor(palette.primary)
            buttonTintList = android.content.res.ColorStateList.valueOf(palette.accent)
            text = "Разрешаю отправлять выбранному облачному ИИ только текст моих несекретных вопросов (введённый вручную или распознанный из речи) и ограниченную историю диалога (до 12 сообщений). Аудио не отправляется в чатовые модели; Gemini Live передаёт микрофон Google только после отдельного нажатия «Начать». Локальные команды, Telegram-уведомления и API-ключи не отправляются. Отключение действует для новых запросов; уже переданный запрос отозвать нельзя."
            isChecked = AiPrivacy.isCloudTextAllowed(this@AiSettingsActivity)
            setOnCheckedChangeListener { _, checked ->
                AiPrivacy.setCloudTextAllowed(this@AiSettingsActivity, checked)
                if (!checked) {
                    testGeneration++
                    testCall?.cancel()
                    testCall = null
                    status.text = "Согласие отключено. Новые облачные запросы заблокированы; уже отправленные запросы отозвать нельзя."
                }
            }
        }
        root.addView(cloudConsent, params(12))
        root.addView(text(
            "Автоматический фильтр распознаёт известные шаблоны секретов и чувствительных данных, но не может гарантированно выявить всё. Не отправляй пароли, API-ключи, платёжные данные и другие личные сведения.",
            11f, false, 4
        ))

        root.addView(text("Сетевое подключение", 18f, true, 18))
        bezmezhauDnsCheckBox = CheckBox(this).apply {
            setTextColor(palette.primary)
            buttonTintList = android.content.res.ColorStateList.valueOf(palette.accent)
            text = "Использовать Bezmezhau DNS-over-HTTPS для запросов ИИ"
            isChecked = AiProviderSettings.isBezmezhauDnsEnabled(this@AiSettingsActivity)
            setOnCheckedChangeListener { _, checked ->
                AiProviderSettings.setBezmezhauDnsEnabled(this@AiSettingsActivity, checked)
                status.text = if (checked) {
                    "Bezmezhau DNS включён для новых сетевых запросов БАЗ."
                } else {
                    "Используется системный DNS для новых сетевых запросов БАЗ."
                }
            }
        }
        root.addView(bezmezhauDnsCheckBox, params(4))
        root.addView(text(
            "DNS-сервер: https://dns.bezmezhau.com/dns-query. Настройка действует только на облачные запросы БАЗ; системный DNS телефона не меняется. DNS не меняет внешний IP и не гарантирует обход региональных ограничений.",
            12f, false, 2
        ))

        root.addView(text("Интернет-поиск Gemini", 18f, true, 18))
        geminiGoogleSearchCheckBox = CheckBox(this).apply {
            setTextColor(palette.primary)
            buttonTintList = android.content.res.ColorStateList.valueOf(palette.accent)
            text = "Разрешить Gemini искать актуальную информацию через Google Search"
            isChecked = AiProviderSettings.isGeminiGoogleSearchEnabled(this@AiSettingsActivity)
            visibility = if (selectedProvider == AiProvider.GEMINI) View.VISIBLE else View.GONE
            setOnCheckedChangeListener { _, checked ->
                AiProviderSettings.setGeminiGoogleSearchEnabled(this@AiSettingsActivity, checked)
                status.text = if (checked) {
                    "Google Search включён. Текст вопроса и поисковые запросы могут обрабатываться Google Search."
                } else {
                    "Google Search выключен. Gemini будет отвечать без встроенного веб-поиска."
                }
            }
        }
        root.addView(geminiGoogleSearchCheckBox, params(4))
        root.addView(text(
            "Для получения ссылок на источники БАЗ временно сохраняет взаимодействие в Google, затем сразу запрашивает его удаление. Удаление выполняется по возможности и не гарантируется; если запрос на удаление не сработает, Google применяет свои сроки хранения (до 1 дня на бесплатном тарифе и до 55 дней на платном). Передавай только несекретные вопросы. Поиск выключен по умолчанию и может расходовать отдельную квоту Google Search.",
            12f, false, 2
        ))

        root.addView(text(
            "Важно: Google Search grounding для Gemini 3.x через API недоступен на бесплатном уровне и возвращает HTTP 429. Используй этот переключатель только для проекта с уже разрешённым платным доступом; поисковые запросы могут тарифицироваться отдельно от токенов модели.",
            12f, false, 2
        ))

        root.addView(makeButton("СОХРАНИТЬ ДАННЫЕ ПРОВАЙДЕРА") {
            saveCredentials()
        }, params(10))

        root.addView(makeButton("ПРОВЕРИТЬ ПОДКЛЮЧЕНИЕ · 1 ЗАПРОС") {
            testConnection()
        }, params(8))

        root.addView(makeButton("УДАЛИТЬ ДАННЫЕ ЭТОГО ПРОВАЙДЕРА") {
            testGeneration++
            testCall?.cancel()
            testCall = null
            credentialStore.clear(selectedProvider)
            keyInput.text?.clear()
            accountIdInput.text?.clear()
            status.text = "Данные ${selectedProvider.displayName} удалены."
            updateCredentialStatus()
        }, params(8))

        status = text("Выбери провайдера и сохрани его API-ключ.", 14f, false, 16)
        root.addView(status)
        root.addView(text(
            "Groq: api.groq.com · Gemini: generativelanguage.googleapis.com · " +
                "Cloudflare: Workers AI (нужны Account ID и токен с разрешением Workers AI Read; Edit для этого API не требуется) · " +
                "OpenRouter оставлен для совместимости. BAZ не переключает провайдера автоматически.",
            12f, false, 14
        ))
        root.addView(makeButton("ЗАКРЫТЬ") { finish() }, params(12))

        providerSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit

            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                val provider = AiProvider.values().getOrElse(position) { AiProvider.GROQ }
                if (provider == selectedProvider) return
                testGeneration++
                testCall?.cancel()
                testCall = null
                selectedProvider = provider
                AiProviderSettings.setProvider(this@AiSettingsActivity, provider)
                updateModels(provider)
                loadCredentialHints(provider)
                updateCredentialStatus()
            }
        }

        modelSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit

            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (updatingModels) return
                val model = selectedProvider.models.getOrNull(position) ?: return
                AiProviderSettings.setModel(this@AiSettingsActivity, selectedProvider, model)
            }
        }

        val initial = AiProviderSettings.selection(this)
        selectedProvider = initial.provider
        providerSpinner.setSelection(AiProvider.values().indexOf(initial.provider), false)
        updateModels(initial.provider, initial.model)
        loadCredentialHints(initial.provider)
        setContentView(ScrollView(this).apply { addView(root) })
        updateCredentialStatus()
    }

    private fun updateModels(provider: AiProvider, preferredModel: String? = null) {
        updatingModels = true
        modelSpinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_item,
            provider.models
        ).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        val model = preferredModel?.takeIf { it in provider.models }
            ?: AiProviderSettings.selection(this).takeIf { it.provider == provider }?.model
            ?: provider.defaultModel
        modelSpinner.setSelection(provider.models.indexOf(model).coerceAtLeast(0), false)
        updatingModels = false
    }

    private fun loadCredentialHints(provider: AiProvider) {
        keyInput.text?.clear()
        keyInput.hint = if (credentialStore.read(provider) != null) {
            "Ключ уже сохранён · введи новый для замены"
        } else {
            "Вставь API-ключ ${provider.displayName}"
        }
        val needsAccount = provider.requiresAccountId
        accountIdLabel.visibility = if (needsAccount) View.VISIBLE else View.GONE
        accountIdInput.visibility = if (needsAccount) View.VISIBLE else View.GONE
        accountIdInput.text?.clear()
        geminiGoogleSearchCheckBox.visibility = if (provider == AiProvider.GEMINI) View.VISIBLE else View.GONE
        if (needsAccount) {
            accountIdInput.setText(credentialStore.read(provider)?.accountId.orEmpty())
        }
    }

    private fun saveCredentials() {
        testGeneration++
        testCall?.cancel()
        testCall = null
        val existing = credentialStore.read(selectedProvider)
        val key = keyInput.text?.toString()?.trim().orEmpty().ifBlank { existing?.apiKey.orEmpty() }
        val accountId = if (selectedProvider.requiresAccountId) {
            accountIdInput.text?.toString()?.trim().orEmpty().ifBlank { existing?.accountId.orEmpty() }
        } else null

        try {
            credentialStore.save(selectedProvider, key, accountId)
            keyInput.text?.clear()
            keyInput.hint = "Ключ сохранён · введи новый для замены"
            status.text = "Данные ${selectedProvider.displayName} сохранены в зашифрованном виде."
            updateCredentialStatus()
        } catch (error: Exception) {
            status.text = error.message ?: "Не удалось сохранить данные провайдера."
        }
    }

    private fun testConnection() {
        if (!AiPrivacy.isCloudTextAllowed(this)) {
            status.text = "Проверка отправит тестовый текст выбранному облачному провайдеру. Сначала явно разреши отправку текста в настройках приватности."
            return
        }

        val targetProvider = selectedProvider
        val credentials = credentialStore.read(targetProvider)
        if (credentials == null) {
            status.text = "Сначала сохрани API-ключ ${targetProvider.displayName}."
            return
        }
        val selection = AiProviderSettings.selection(this)
        if (selection.provider != targetProvider) {
            status.text = "Провайдер изменился. Повтори проверку."
            return
        }
        val quota = OpenRouterQuota.reserve(this)
        if (!quota.allowed) {
            status.text = quota.message
            return
        }

        testCall?.cancel()
        val currentTestGeneration = ++testGeneration
        val answer = StringBuffer()
        val searchEnabled = targetProvider == AiProvider.GEMINI &&
            AiProviderSettings.isGeminiGoogleSearchEnabled(this)
        status.text = "Проверяю ${targetProvider.displayName} · ${quota.usedToday} запросов сегодня…"
        testCall = try {
            client.stream(
                provider = targetProvider,
                model = selection.model,
                credentials = credentials,
                history = emptyList(),
                userMessage = if (searchEnabled) {
                    "Используй Google Search, чтобы найти актуальную официальную информацию о последнем выпуске Android. Кратко ответь и опирайся на найденные источники."
                } else {
                    "Ответь одной короткой фразой: подключение BAZ работает."
                },
                listener = object : AiProviderStreamListener {
                    override fun onDelta(text: String) {
                        answer.append(text)
                        val snapshot = answer.toString()
                        runOnUiThread {
                            if (isCurrentTest(currentTestGeneration, targetProvider)) {
                                status.text = snapshot
                            }
                        }
                    }

                    override fun onGrounding(
                        sources: List<AiGroundingSource>,
                        searchQueries: List<String>,
                        searchSuggestionsHtml: String?
                    ) {
                        val snapshot = answer.toString()
                        runOnUiThread {
                            if (isCurrentTest(currentTestGeneration, targetProvider)) {
                                status.text = "Google Search: найдено запросов ${searchQueries.size}, источников ${sources.size}.\n$snapshot"
                            }
                        }
                    }

                    override fun onComplete() {
                        val completedAnswer = answer.toString().trim()
                        runOnUiThread {
                            if (!isCurrentTest(currentTestGeneration, targetProvider)) return@runOnUiThread
                            status.text = "Подключение ${targetProvider.displayName} работает. Ответ: $completedAnswer\n${if (searchEnabled) "Google Search был включён для этой проверки." else "Google Search не использовался."}\n${OpenRouterQuota.status(this@AiSettingsActivity)}"
                            testCall = null
                        }
                    }

                    override fun onError(message: String) {
                        runOnUiThread {
                            if (!isCurrentTest(currentTestGeneration, targetProvider)) return@runOnUiThread
                            status.text = "$message\nАвтоматический повтор не выполнялся."
                            testCall = null
                        }
                    }
                }
            )
        } catch (error: Exception) {
            if (isCurrentTest(currentTestGeneration, targetProvider)) {
                status.text = error.message ?: "Не удалось начать проверку подключения."
            }
            null
        }
    }

    private fun isCurrentTest(generation: Long, provider: AiProvider): Boolean =
        generation == testGeneration &&
            selectedProvider == provider &&
            !isFinishing &&
            !isDestroyed

    private fun updateCredentialStatus() {
        val saved = credentialStore.read(selectedProvider) != null
        val quota = OpenRouterQuota.status(this)
        val searchStatus = if (selectedProvider == AiProvider.GEMINI) {
            "\nGoogle Search: ${if (AiProviderSettings.isGeminiGoogleSearchEnabled(this)) "включён" else "выключен"}"
        } else ""
        status.text = "Провайдер: ${selectedProvider.displayName}\nУчётные данные: ${if (saved) "сохранены" else "не заданы"}$searchStatus\nЛимит BAZ: $quota"
    }

    override fun onDestroy() {
        testGeneration++
        testCall?.cancel()
        client.shutdown()
        super.onDestroy()
    }

    private fun makeButton(label: String, action: () -> Unit): Button = Button(this).apply {
        text = label
        isAllCaps = false
        setOnClickListener { action() }
        minHeight = dp(48)
        setTextColor(android.graphics.Color.BLACK)
        background = android.graphics.drawable.GradientDrawable().apply {
            setColor(palette.accent)
            cornerRadius = dp(14).toFloat()
        }
    }

    private fun text(value: String, size: Float, bold: Boolean, top: Int = 0): TextView = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(if (bold) palette.primary else palette.muted)
        if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
        setPadding(0, dp(top), 0, dp(4))
    }

    private fun params(top: Int) = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT
    ).apply { topMargin = dp(top) }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
