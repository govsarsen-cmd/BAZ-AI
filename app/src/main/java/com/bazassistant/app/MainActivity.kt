package com.bazassistant.app

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.Html
import android.text.style.BackgroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.text.util.Linkify
import android.text.method.LinkMovementMethod
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import android.animation.ValueAnimator
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import android.view.inputmethod.InputMethodManager
import android.content.Context
import android.text.InputType
import android.graphics.Rect
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import com.bazassistant.app.ai.AiChatMessage
import com.bazassistant.app.ai.AiCredentialStore
import com.bazassistant.app.ai.AiGroundingFormatter
import com.bazassistant.app.ai.AiGroundingSource
import com.bazassistant.app.ai.AiPrivacy
import com.bazassistant.app.ai.AiRequestPolicy
import com.bazassistant.app.ai.AiProviderClient
import com.bazassistant.app.ai.AiProviderSettings
import com.bazassistant.app.ai.AiProviderStreamListener
import com.bazassistant.app.ai.AiSettingsActivity
import com.bazassistant.app.ai.OpenRouterQuota
import com.bazassistant.app.commands.LocalCommandEngine
import com.bazassistant.app.voice.synthesis.AndroidSpeechOutput
import okhttp3.Call
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.min
import kotlin.math.sin

/**
 * BAZ consumer interface. Core ASR/VAD, local command handlers and provider code remain separate.
 * The chat reuses the established privacy gate, encrypted credential store and streaming client.
 */
class MainActivity : Activity() {

    private lateinit var palette: BazPalette
    private lateinit var rootFrame: FrameLayout
    private lateinit var contentHost: LinearLayout
    private lateinit var wallpaperView: ImageView
    private lateinit var navItems: List<LinearLayout>
    private lateinit var speechOutput: AndroidSpeechOutput
    private lateinit var aiProviderClient: AiProviderClient
    private lateinit var credentialStore: AiCredentialStore
    private lateinit var commandEngine: LocalCommandEngine

    private val conversations = mutableListOf<BazChatConversation>()
    private var activeChatId: String? = null
    private var selectedTab = TAB_HOME
    private var activeCall: Call? = null
    private val streamingStateLock = Any()
    private var streamingRequestGeneration = 0L
    private var activeStreamConversationId: String? = null
    private val streamingAnswer = StringBuilder()
    private var streamingBubble: TextView? = null
    private var chatInput: EditText? = null

    private fun beginStreaming(conversationId: String): Long =
        synchronized(streamingStateLock) {
            streamingRequestGeneration += 1
            activeStreamConversationId = conversationId
            streamingAnswer.setLength(0)
            streamingRequestGeneration
        }

    private fun streamingAnswerSnapshot(conversationId: String): String? =
        synchronized(streamingStateLock) {
            if (activeStreamConversationId == conversationId) streamingAnswer.toString() else null
        }

    private fun publishStreamingAnswer(generation: Long, conversationId: String, answer: String): Boolean =
        synchronized(streamingStateLock) {
            if (streamingRequestGeneration != generation || activeStreamConversationId != conversationId) false
            else {
                streamingAnswer.setLength(0)
                streamingAnswer.append(answer)
                true
            }
        }

    private fun isStreamingRequest(generation: Long, conversationId: String): Boolean =
        synchronized(streamingStateLock) {
            streamingRequestGeneration == generation && activeStreamConversationId == conversationId
        }

    private fun finishStreaming(generation: Long, conversationId: String): Boolean =
        synchronized(streamingStateLock) {
            if (streamingRequestGeneration != generation || activeStreamConversationId != conversationId) false
            else {
                activeStreamConversationId = null
                streamingAnswer.setLength(0)
                true
            }
        }

    private fun cancelCurrentStreaming(): String? =
        synchronized(streamingStateLock) {
            val conversationId = activeStreamConversationId
            streamingRequestGeneration += 1
            activeStreamConversationId = null
            streamingAnswer.setLength(0)
            conversationId
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        speechOutput = AndroidSpeechOutput(this)
        aiProviderClient = AiProviderClient(this)
        credentialStore = AiCredentialStore(this)
        commandEngine = LocalCommandEngine(this)

        conversations.addAll(BazChatStore.load(this))
        activeChatId = BazChatStore.activeId(this)
            ?.takeIf { id -> conversations.any { it.id == id } }
        selectedTab = getSharedPreferences(BazAppearance.PREFS, MODE_PRIVATE)
            .getInt(KEY_TAB, TAB_HOME).coerceIn(TAB_HOME, TAB_SETTINGS)

        applyPalette()
        buildShell()
        showTab(selectedTab)
    }

    override fun onResume() {
        super.onResume()
        applyPalette()
        if (::contentHost.isInitialized) {
            buildWallpaper()
            showTab(selectedTab)
        }
    }

    override fun onDestroy() {
        activeCall?.cancel()
        activeCall = null
        commandEngine.shutdown()
        aiProviderClient.shutdown()
        speechOutput.shutdown()
        super.onDestroy()
    }

    private fun applyPalette() {
        palette = BazAppearance.palette(this)
        BazAppearance.applySystemBars(this)
    }

    private fun buildShell() {
        rootFrame = FrameLayout(this).apply { setBackgroundColor(palette.background) }
        wallpaperView = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            alpha = 0.16f
            visibility = View.GONE
        }
        rootFrame.addView(
            wallpaperView,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )

        val shell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.TRANSPARENT)
        }
        contentHost = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
            setBackgroundColor(Color.TRANSPARENT)
        }
        shell.addView(contentHost)

        val navigation = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(7), dp(10), dp(7))
            setBackgroundColor(palette.nav)
        }
        navItems = listOf(
            navigationItem("⌂", "Главная", TAB_HOME),
            navigationItem("◷", "Чаты", TAB_CHATS),
            navigationItem("⚙", "Настройки", TAB_SETTINGS),
            navigationItem("♫", "Музыка", TAB_MUSIC)
        )
        navItems.forEach { navigation.addView(it, LinearLayout.LayoutParams(0, dp(58), 1f)) }
        shell.addView(navigation)

        rootFrame.addView(
            shell,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )
        setContentView(rootFrame)
        buildWallpaper()
        updateNavigation()
    }

    private fun buildWallpaper() {
        val raw = getSharedPreferences(BazAppearance.PREFS, MODE_PRIVATE)
            .getString(BazAppearance.KEY_WALLPAPER, null)
        if (raw.isNullOrBlank()) {
            wallpaperView.setImageDrawable(null)
            wallpaperView.visibility = View.GONE
            return
        }
        try {
            wallpaperView.setImageURI(Uri.parse(raw))
            wallpaperView.visibility = View.VISIBLE
        } catch (_: Exception) {
            wallpaperView.visibility = View.GONE
        }
    }

    private fun navigationItem(icon: String, title: String, tab: Int): LinearLayout {
        val item = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(4), dp(5), dp(4), dp(4))
            setOnClickListener { showTab(tab) }
        }
        val iconView = TextView(this).apply {
            text = icon
            textSize = 21f
            gravity = Gravity.CENTER
        }
        val titleView = TextView(this).apply {
            text = title
            textSize = 11f
            gravity = Gravity.CENTER
        }
        item.addView(iconView)
        item.addView(titleView, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(1) })
        item.tag = "nav-" + tab
        BazMotion.bindPressFeedback(item)
        return item
    }

    private fun updateNavigation() {
        if (!::navItems.isInitialized) return
        navItems.forEachIndexed { index, item ->
            val selected = index == selectedTab
            item.background = rounded(
                if (selected) BazAppearance.blend(palette.nav, palette.accent, 0.16f) else Color.TRANSPARENT,
                14
            )
            val icon = item.getChildAt(0) as TextView
            val label = item.getChildAt(1) as TextView
            BazMotion.animateTextColor(icon, if (selected) palette.accent else palette.muted)
            BazMotion.animateTextColor(label, if (selected) palette.primary else palette.muted)
            if (BazMotion.animationsEnabled()) {
                item.animate().cancel()
                item.animate()
                    .scaleX(if (selected) 1.025f else 1f)
                    .scaleY(if (selected) 1.025f else 1f)
                    .setDuration(BazMotion.duration(190L))
                    .setInterpolator(android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f))
                    .start()
            } else {
                item.scaleX = 1f
                item.scaleY = 1f
            }
        }
    }

    private fun showTab(tab: Int) {
        selectedTab = tab.coerceIn(TAB_HOME, TAB_MUSIC)
        if (selectedTab == TAB_MUSIC) {
            selectedTab = TAB_HOME
            open(com.bazassistant.app.music.MusicActivity::class.java)
        }
        getSharedPreferences(BazAppearance.PREFS, MODE_PRIVATE).edit()
            .putInt(KEY_TAB, selectedTab).apply()
        updateNavigation()
        when (selectedTab) {
            TAB_HOME -> showHome()
            TAB_CHATS -> {
                val conversation = findConversation(activeChatId)
                if (conversation == null) {
                    activeChatId = null
                    showChatList()
                } else {
                    showConversation(conversation)
                }
            }
            else -> showSettings()
        }
        BazMotion.enter(contentHost, offsetPx = dp(6).toFloat(), durationMs = 230L)
    }

    // -------------------------------------------------------------------------
    // Home
    // -------------------------------------------------------------------------

    private fun showHome() {
        contentHost.removeAllViews()
        val page = page()

        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val brand = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        brand.addView(label("BAZ", 29f, palette.primary, true))
        val statusRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        statusRow.addView(label("●", 9f, palette.accent, true))
        statusRow.addView(label("  Готов к работе", 13f, palette.muted, false))
        brand.addView(statusRow, topParams(2))
        top.addView(brand, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val settingsButton = iconButton("⚙") { showTab(TAB_SETTINGS) }
        top.addView(settingsButton, LinearLayout.LayoutParams(dp(46), dp(46)))
        page.addView(top)

        page.addView(label("Твой персональный голосовой помощник", 14f, palette.muted, false, 4))
        page.addView(space(12))

        val orb = BazMotionOrbView(this, palette).apply {
            setState(BazOrbState.IDLE)
            setOnClickListener { open(VoiceLoopActivity::class.java) }
            contentDescription = "Начать голосовое общение с BAZ"
        }
        page.addView(orb, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(250)
        ).apply { topMargin = dp(5) })

        page.addView(label("Всегда на связи по твоему запросу", 20f, palette.primary, true, 2).apply {
            gravity = Gravity.CENTER
        })
        page.addView(label(
            "Нажми на круг, чтобы открыть голосовой режим. Микрофон не работает в фоновом режиме без отдельного запуска.",
            13f, palette.muted, false, 7
        ).apply {
            gravity = Gravity.CENTER
            setPadding(dp(12), 0, dp(12), 0)
        })

        page.addView(actionButton("Начать голосовой разговор", palette.accent, true) {
            open(VoiceLoopActivity::class.java)
        }, topParams(22))

        page.addView(label("ИЛИ НАПИШИ СООБЩЕНИЕ", 10f, palette.muted, true, 25))
        val inputRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(palette.surface, 18)
            setPadding(dp(7), dp(5), dp(7), dp(5))
        }
        val homeInput = EditText(this).apply {
            hint = "Спроси что-нибудь у BAZ…"
            setTextColor(palette.primary)
            setHintTextColor(palette.muted)
            textSize = 15f
            maxLines = 2
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions = EditorInfo.IME_ACTION_SEND
            setBackgroundColor(Color.TRANSPARENT)
            setPadding(dp(11), dp(8), dp(6), dp(8))
        }
        homeInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                val text = homeInput.text.toString()
                homeInput.text.clear()
                openChatWithText(text)
                true
            } else false
        }
        inputRow.addView(homeInput, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        inputRow.addView(iconButton("↑") {
            val text = homeInput.text.toString()
            homeInput.text.clear()
            openChatWithText(text)
        }, LinearLayout.LayoutParams(dp(44), dp(44)))
        page.addView(inputRow, topParams(9))

        val latest = conversations.maxByOrNull { it.updatedAt }
        if (latest != null) {
            page.addView(textAction(
                "Продолжить: " + latest.title,
                palette.muted
            ) { setActiveConversation(latest.id) }, topParams(10))
        } else {
            page.addView(textAction("Открыть чаты", palette.muted) {
                activeChatId = null
                showTab(TAB_CHATS)
            }, topParams(10))
        }

        page.addView(divider(22))
        val shortcuts = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        shortcuts.addView(compactAction("Мои команды") {
            open(CustomCommandsActivity::class.java)
        }, LinearLayout.LayoutParams(0, dp(44), 1f))
        shortcuts.addView(spaceHorizontal(8))
        shortcuts.addView(compactAction("Управление телефоном") {
            open(SystemControlCenterActivity::class.java)
        }, LinearLayout.LayoutParams(0, dp(44), 1f))
        page.addView(shortcuts, topParams(6))

        contentHost.addView(ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            addView(page)
            setBackgroundColor(Color.TRANSPARENT)
        })
    }

    private fun openChatWithText(text: String) {
        if (text.isBlank()) {
            activeChatId = conversations.maxByOrNull { it.updatedAt }?.id
            showTab(TAB_CHATS)
            return
        }
        val conversation = conversations.maxByOrNull { it.updatedAt } ?: createConversation()
        activeChatId = conversation.id
        showTab(TAB_CHATS)
        sendChatMessage(text)
    }

    // -------------------------------------------------------------------------
    // Chats and conversation history
    // -------------------------------------------------------------------------

    private fun showChatList() {
        contentHost.removeAllViews()
        val page = page()
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val heading = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        heading.addView(label("Чаты", 28f, palette.primary, true))
        heading.addView(label("История разговоров с BAZ", 13f, palette.muted, false, 3))
        header.addView(heading, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(iconButton("+") { startNewConversation() }, LinearLayout.LayoutParams(dp(46), dp(46)))
        page.addView(header)
        page.addView(space(14))

        if (conversations.isEmpty()) {
            val empty = card()
            empty.addView(label("Пока нет диалогов", 19f, palette.primary, true))
            empty.addView(label(
                "Начни новый разговор текстом или перейди в голосовой режим. История будет храниться локально на этом устройстве.",
                14f, palette.muted, false, 8
            ))
            empty.addView(actionButton("Новый диалог", palette.accent, true) {
                startNewConversation()
            }, topParams(18))
            page.addView(empty)
        } else {
            conversations.sortedByDescending { it.updatedAt }.forEach { conversation ->
                val item = card()
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                info.addView(label(conversation.title, 16f, palette.primary, true))
                val last = conversation.messages.lastOrNull()?.content.orEmpty()
                info.addView(label(last.take(86), 12f, palette.muted, false, 5))
                info.addView(label(formatTime(conversation.updatedAt), 10f, palette.muted, false, 5))
                row.addView(info, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                row.addView(label("›", 27f, palette.muted, false))
                item.addView(row)
                item.setOnClickListener { setActiveConversation(conversation.id) }
                page.addView(item, topParams(10))
                BazMotion.enter(item, offsetPx = dp(5).toFloat(), delayMs = conversations.indexOf(conversation).coerceAtMost(5) * 18L)
            }
        }

        contentHost.addView(ScrollView(this).apply {
            isFillViewport = true
            addView(page)
            setBackgroundColor(Color.TRANSPARENT)
        })
    }

    private fun showConversation(conversation: BazChatConversation) {
        contentHost.removeAllViews()
        streamingBubble = null
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(10))
            setBackgroundColor(Color.TRANSPARENT)
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(iconButton("‹") {
            activeChatId = null
            persistConversations()
            showChatList()
        }, LinearLayout.LayoutParams(dp(42), dp(44)))
        val titleBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titleBox.addView(label(conversation.title, 17f, palette.primary, true))
        titleBox.addView(label("Личный диалог · хранится на устройстве", 10f, palette.muted, false, 1))
        header.addView(titleBox, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(iconButton("+") { startNewConversation() }, LinearLayout.LayoutParams(dp(42), dp(44)))
        root.addView(header)
        root.addView(divider(9))

        val messageColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(2), dp(10), dp(2), dp(14))
        }
        if (conversation.messages.isEmpty()) {
            messageColumn.addView(label("Привет! Я BAZ.", 21f, palette.primary, true, 18))
            messageColumn.addView(label(
                "Можешь задать вопрос, попросить объяснение или выполнить поддерживаемую локальную команду.",
                14f, palette.muted, false, 8
            ))
            val suggestions = listOf("Что ты умеешь?", "Сколько сейчас времени?", "Объясни, как работает ИИ")
            suggestions.forEach { suggestion ->
                messageColumn.addView(textAction("›  " + suggestion, palette.accent) {
                    sendChatMessage(suggestion)
                }, topParams(9))
            }
        } else {
            conversation.messages.forEachIndexed { index, message ->
                val row = messageBubble(conversation, message, index)
                messageColumn.addView(row)
                BazMotion.enter(row, offsetPx = dp(5).toFloat(), delayMs = index.coerceAtMost(5) * 18L)
            }
        }

        val liveAnswer = streamingAnswerSnapshot(conversation.id)
        if (liveAnswer != null) {
            val loading = messageBubbleContainer(false)
            loading.addView(label(
                if (liveAnswer.isEmpty()) "BAZ думает…" else liveAnswer,
                14f, palette.primary, false
            ).also {
                streamingBubble = it
                it.autoLinkMask = Linkify.WEB_URLS
                it.linksClickable = true
                it.movementMethod = LinkMovementMethod.getInstance()
            })
            messageColumn.addView(loading, topParams(8))
            BazMotion.enter(loading, offsetPx = dp(5).toFloat(), durationMs = 210L)
        }

        val scroll = ScrollView(this).apply {
            isFillViewport = false
            clipToPadding = false
            addView(messageColumn)
            setBackgroundColor(Color.TRANSPARENT)
        }
        root.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }

        val composer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
            background = rounded(palette.surface, 18)
            setPadding(dp(7), dp(5), dp(7), dp(5))
        }
        val more = iconButton("+") { showChatActions() }
        composer.addView(more, LinearLayout.LayoutParams(dp(42), dp(44)))
        val input = EditText(this).apply {
            hint = "Сообщение для BAZ…"
            setTextColor(palette.primary)
            setHintTextColor(palette.muted)
            textSize = 15f
            minLines = 1
            maxLines = 4
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            imeOptions = EditorInfo.IME_ACTION_SEND
            setBackgroundColor(Color.TRANSPARENT)
            setPadding(dp(5), dp(8), dp(5), dp(8))
            isEnabled = activeCall == null
        }
        input.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                val value = input.text.toString()
                input.text.clear()
                sendChatMessage(value)
                true
            } else false
        }
        chatInput = input
        composer.addView(input, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        composer.addView(iconButton("◉") {
            val voiceIntent = Intent(this, VoiceLoopActivity::class.java).apply {
                putExtra(VoiceLoopActivity.EXTRA_RETURN_TRANSCRIPT, true)
            }
            startActivityForResult(voiceIntent, REQUEST_CHAT_VOICE)
        }, LinearLayout.LayoutParams(dp(42), dp(44)))
        composer.addView(iconButton("↑") {
            val value = input.text.toString()
            input.text.clear()
            sendChatMessage(value)
        }, LinearLayout.LayoutParams(dp(42), dp(44)))
        root.addView(composer, topParams(8))

        if (activeCall != null) {
            root.addView(textAction("Отменить запрос", palette.muted) {
                activeCall?.cancel()
                activeCall = null
                val id = cancelCurrentStreaming()
                streamingBubble = null
                if (id != null) {
                    val current = findConversation(id)
                    current?.messages?.add(BazChatMessage("assistant", "Запрос отменён."))
                    current?.updatedAt = System.currentTimeMillis()
                    persistConversations()
                }
                showTab(TAB_CHATS)
            }, topParams(3))
        }

        contentHost.addView(root, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
    }

    private fun messageBubble(
        conversation: BazChatConversation,
        message: BazChatMessage,
        index: Int
    ): View {
        val isUser = message.role == "user"
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = if (isUser) Gravity.END else Gravity.START
            setPadding(0, dp(5), 0, dp(5))
        }
        val bubble = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(11), dp(14), dp(10))
            background = rounded(
                if (isUser) BazAppearance.blend(palette.surface, palette.accent, 0.20f)
                else BazAppearance.cardColor(this@MainActivity, palette),
                18
            )
        }
        if (!isUser) bubble.addView(label("BAZ", 10f, palette.accent, true))
        val body = TextView(this).apply {
            text = markdown(message.content)
            textSize = 15f
            setTextColor(palette.primary)
            setLineSpacing(dp(2).toFloat(), 1f)
            setTextIsSelectable(true)
            autoLinkMask = Linkify.WEB_URLS
            linksClickable = true
            movementMethod = LinkMovementMethod.getInstance()
        }
        bubble.addView(body, topParams(if (isUser) 0 else 5))
        if (!isUser && !message.searchSuggestionsHtml.isNullOrBlank()) {
            bubble.addView(searchSuggestionsView(message.searchSuggestionsHtml), topParams(8))
        }
        bubble.addView(label(formatTime(message.timestamp), 10f, palette.muted, false, 7))

        if (!isUser && index == conversation.messages.lastIndex) {
            val actions = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            actions.addView(smallAction("Копировать") { copyText(message.content) })
            actions.addView(spaceHorizontal(10))
            actions.addView(smallAction("Озвучить") { speechOutput.speak(message.content) })
            actions.addView(spaceHorizontal(10))
            actions.addView(smallAction("Повторить") {
                val lastQuestion = conversation.messages.lastOrNull { it.role == "user" }?.content
                if (!lastQuestion.isNullOrBlank()) retryChatMessage(lastQuestion)
            })
            bubble.addView(actions, topParams(8))
        }

        val maxWidth = (resources.displayMetrics.widthPixels * 0.84f).toInt()
        row.addView(bubble, LinearLayout.LayoutParams(
            maxWidth.coerceAtLeast(dp(190)), ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        return row
    }

    private fun searchSuggestionsView(html: String): View {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(9), dp(7), dp(9), dp(7))
            background = rounded(palette.raised, 12)
        }
        container.addView(label("Подсказки Google Search", 10f, palette.accent, true))
        val safeHtml = AiGroundingFormatter.sanitizeSearchSuggestionsHtml(html)
        if (safeHtml.isNullOrBlank()) {
            container.addView(label("Подсказки недоступны.", 12f, palette.muted, false, 4))
        } else {
            val suggestions = TextView(this).apply {
                text = Html.fromHtml(safeHtml, Html.FROM_HTML_MODE_COMPACT)
                textSize = 12f
                setTextColor(palette.primary)
                linksClickable = true
                movementMethod = LinkMovementMethod.getInstance()
                setPadding(0, dp(4), 0, 0)
            }
            container.addView(suggestions, topParams(2))
        }
        return container
    }

    private fun messageBubbleContainer(isUser: Boolean): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = if (isUser) Gravity.END else Gravity.START
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = rounded(BazAppearance.cardColor(this@MainActivity, palette), 18)
            layoutParams = LinearLayout.LayoutParams(
                (resources.displayMetrics.widthPixels * 0.84f).toInt(),
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

    private fun showChatActions() {
        val options = arrayOf("Мои голосовые команды", "Настройки ИИ и приватности", "Очистить этот диалог")
        dialogBuilder()
            .setTitle("Дополнительные действия")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> open(CustomCommandsActivity::class.java)
                    1 -> open(AiSettingsActivity::class.java)
                    2 -> confirmClearConversation()
                }
            }
            .setNegativeButton("Закрыть", null)
            .show()
    }

    private fun confirmClearConversation() {
        dialogBuilder()
            .setTitle("Очистить диалог?")
            .setMessage("Сообщения этого разговора будут удалены из локальной истории BAZ.")
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Очистить") { _, _ ->
                val conversation = findConversation(activeChatId)
                conversation?.messages?.clear()
                conversation?.title = "Новый диалог"
                conversation?.updatedAt = System.currentTimeMillis()
                persistConversations()
                showTab(TAB_CHATS)
            }
            .show()
    }

    private fun sendChatMessage(rawText: String, appendUser: Boolean = true) {
        val query = rawText.trim()
        if (query.isBlank()) return
        // Reject oversized input before scanning, saving it, or invoking local parsers.
        if (query.length > AiRequestPolicy.MAX_USER_MESSAGE_CHARS) {
            Toast.makeText(
                this,
                "Сообщение слишком длинное. Максимум ${AiRequestPolicy.MAX_USER_MESSAGE_CHARS} символов.",
                Toast.LENGTH_LONG
            ).show()
            return
        }
        if (activeCall != null) {
            Toast.makeText(this, "Сначала дождись ответа или отмени текущий запрос.", Toast.LENGTH_SHORT).show()
            return
        }
        if (query.length > AiRequestPolicy.MAX_USER_MESSAGE_CHARS) {
            val conversation = ensureActiveConversation()
            if (!appendUser) {
                val index = conversation.messages.indexOfLast { it.role == "user" && it.content == query }
                if (index >= 0) {
                    conversation.messages[index] = BazChatMessage(
                        "user",
                        "[Сообщение скрыто: превышен допустимый размер]"
                    )
                }
            }
            addAssistantMessage(
                conversation,
                "Сообщение слишком длинное. Максимум — ${AiRequestPolicy.MAX_USER_MESSAGE_CHARS} символов; исходный текст не сохранён и не отправлен."
            )
            return
        }

        // Never persist a message that matches a known secret/PII pattern. The cloud
        // privacy filter is best-effort, so keep a neutral placeholder in local history.
        val sensitiveQuery = AiPrivacy.looksSensitive(query)
        val storedUserText = if (sensitiveQuery) {
            "[Сообщение скрыто: обнаружены потенциальные личные или секретные данные]"
        } else {
            query
        }
        val conversation = ensureActiveConversation()
        if (appendUser) {
            conversation.messages.add(BazChatMessage("user", storedUserText))
            if (conversation.title == "Новый диалог") {
                conversation.title = if (sensitiveQuery) {
                    "Локальный запрос"
                } else {
                    query.replace("\n", " ").take(36).ifBlank { "Новый диалог" }
                }
            }
            conversation.updatedAt = System.currentTimeMillis()
        } else if (sensitiveQuery) {
            // A retry can reference a previously stored message. Replace that exact
            // message before persisting so a detected secret is not retained again.
            val index = conversation.messages.indexOfLast { it.role == "user" && it.content == query }
            if (index >= 0) conversation.messages[index] = BazChatMessage("user", storedUserText)
        }
        persistConversations()
        hideKeyboard()
        if (selectedTab != TAB_CHATS || activeChatId != conversation.id) {
            activeChatId = conversation.id
            showTab(TAB_CHATS)
        } else {
            showConversation(conversation)
        }

        if (sensitiveQuery) {
            addAssistantMessage(
                conversation,
                "Я не отправил и не сохранил исходный текст: он может содержать личные или секретные данные. Удали такие сведения и повтори вопрос."
            )
            return
        }

        val localResult = try {
            commandEngine.execute(query)
        } catch (error: Exception) {
            null
        }
        if (localResult?.handled == true) {
            conversation.messages.add(BazChatMessage("assistant", localResult.displayText))
            conversation.updatedAt = System.currentTimeMillis()
            persistConversations()
            showTab(TAB_CHATS)
            return
        }

        if (!AiPrivacy.isCloudTextAllowed(this)) {
            addAssistantMessage(
                conversation,
                "Облачный ИИ отключён в настройках приватности. Локальные команды продолжают работать. Чтобы использовать чат с облачной моделью, открой «Настройки ИИ» и отдельно разреши отправку текста несекретных запросов."
            )
            return
        }

        val selection = AiProviderSettings.selection(this)
        val credentials = try {
            credentialStore.read(selection.provider)
        } catch (_: Exception) {
            null
        }
        if (credentials == null) {
            addAssistantMessage(
                conversation,
                "Для " + selection.provider.displayName + " ещё не сохранён API-ключ. Открой настройки ИИ, добавь ключ и вернись к разговору."
            )
            return
        }

        val quota = OpenRouterQuota.reserve(this)
        if (!quota.allowed) {
            addAssistantMessage(conversation, quota.message)
            return
        }

        val requestGeneration = beginStreaming(conversation.id)
        showConversation(conversation)
        val history = conversation.messages.dropLast(1).takeLast(12)
            .filter { (it.role == "user" || it.role == "assistant") && !AiPrivacy.looksSensitive(it.content) }
            .map { AiChatMessage(it.role, it.content) }

        var groundingSources: List<AiGroundingSource> = emptyList()
        var groundingQueries: List<String> = emptyList()
        var groundingSuggestionsHtml: String? = null
        val requestAnswer = StringBuilder()
        activeCall = try {
            aiProviderClient.stream(
                provider = selection.provider,
                model = selection.model,
                credentials = credentials,
                history = history,
                userMessage = query,
                listener = object : AiProviderStreamListener {
                    override fun onDelta(text: String) {
                        requestAnswer.append(text)
                        val snapshot = requestAnswer.toString()
                        if (!publishStreamingAnswer(requestGeneration, conversation.id, snapshot)) return
                        runOnUiThread {
                            if (!isFinishing && !isDestroyed && isStreamingRequest(requestGeneration, conversation.id)) {
                                streamingBubble?.text = markdown(snapshot)
                            }
                        }
                    }

                    override fun onGrounding(
                        sources: List<AiGroundingSource>,
                        searchQueries: List<String>,
                        searchSuggestionsHtml: String?
                    ) {
                        groundingSources = sources
                        groundingQueries = searchQueries
                        groundingSuggestionsHtml = searchSuggestionsHtml
                    }

                    override fun onComplete() {
                        val answer = AiGroundingFormatter.appendToAnswer(
                            requestAnswer.toString(), groundingSources, groundingQueries
                        )
                        runOnUiThread {
                            if (!finishStreaming(requestGeneration, conversation.id)) return@runOnUiThread
                            activeCall = null
                            streamingBubble = null
                            if (isFinishing || isDestroyed) return@runOnUiThread
                            val current = findConversation(conversation.id) ?: return@runOnUiThread
                            current.messages.add(
                                BazChatMessage(
                                    "assistant",
                                    answer.ifBlank { "Модель вернула пустой ответ. Попробуй переформулировать запрос." },
                                    searchSuggestionsHtml = groundingSuggestionsHtml
                                )
                            )
                            current.updatedAt = System.currentTimeMillis()
                            persistConversations()
                            if (selectedTab == TAB_CHATS) {
                                val visibleConversation = findConversation(activeChatId)
                                if (visibleConversation != null) showConversation(visibleConversation)
                                else showChatList()
                            }
                        }
                    }

                    override fun onError(message: String) {
                        runOnUiThread {
                            if (!finishStreaming(requestGeneration, conversation.id)) return@runOnUiThread
                            activeCall = null
                            streamingBubble = null
                            if (isFinishing || isDestroyed) return@runOnUiThread
                            val current = findConversation(conversation.id) ?: return@runOnUiThread
                            current.messages.add(BazChatMessage("assistant", message))
                            current.updatedAt = System.currentTimeMillis()
                            persistConversations()
                            if (selectedTab == TAB_CHATS) {
                                val visibleConversation = findConversation(activeChatId)
                                if (visibleConversation != null) showConversation(visibleConversation)
                                else showChatList()
                            }
                        }
                    }
                },
                maxTokens = 2048,
                systemPrompt = CHAT_SYSTEM_PROMPT
            )
        } catch (error: Exception) {
            finishStreaming(requestGeneration, conversation.id)
            addAssistantMessage(
                conversation,
                error.message ?: "Не удалось запустить запрос. Проверь интернет, настройки провайдера и ключ."
            )
            null
        }
    }

    private fun retryChatMessage(query: String) {
        val conversation = findConversation(activeChatId) ?: return
        if (activeCall != null) return
        if (conversation.messages.lastOrNull()?.role == "assistant") {
            conversation.messages.removeAt(conversation.messages.lastIndex)
        }
        val lastUserIndex = conversation.messages.indexOfLast { it.role == "user" }
        if (lastUserIndex >= 0) {
            while (conversation.messages.size > lastUserIndex + 1) {
                conversation.messages.removeAt(conversation.messages.lastIndex)
            }
        }
        conversation.updatedAt = System.currentTimeMillis()
        persistConversations()
        sendChatMessage(query, appendUser = false)
    }

    private fun addAssistantMessage(conversation: BazChatConversation, text: String) {
        conversation.messages.add(BazChatMessage("assistant", text))
        conversation.updatedAt = System.currentTimeMillis()
        persistConversations()
        if (selectedTab == TAB_CHATS && activeChatId == conversation.id) showConversation(conversation)
    }

    private fun createConversation(): BazChatConversation {
        val conversation = BazChatStore.newConversation()
        conversations.add(conversation)
        activeChatId = conversation.id
        persistConversations()
        return conversation
    }

    private fun startNewConversation() {
        createConversation()
        showTab(TAB_CHATS)
    }

    private fun ensureActiveConversation(): BazChatConversation =
        findConversation(activeChatId) ?: createConversation()

    private fun findConversation(id: String?): BazChatConversation? =
        id?.let { wanted -> conversations.firstOrNull { it.id == wanted } }

    private fun setActiveConversation(id: String) {
        activeChatId = id
        persistConversations()
        showTab(TAB_CHATS)
    }

    private fun persistConversations() {
        conversations.sortByDescending { it.updatedAt }
        while (conversations.size > 20) conversations.removeAt(conversations.lastIndex)
        BazChatStore.save(this, conversations, activeChatId)
    }

    // -------------------------------------------------------------------------
    // Settings
    // -------------------------------------------------------------------------

    private fun showSettings() {
        contentHost.removeAllViews()
        val page = page()
        page.addView(label("Настройки", 28f, palette.primary, true))
        page.addView(label("Настрой BAZ под себя", 14f, palette.muted, false, 4))

        val appearance = card()
        appearance.addView(sectionTitle("ВНЕШНИЙ ВИД"))
        appearance.addView(settingRow("Тема приложения", themeName()) {
            chooseTheme()
        })
        appearance.addView(settingRow("Цвет акцента", "Настрой изумрудный или выбери другой оттенок") {
            chooseAccent()
        })
        appearance.addView(settingRow("Обои", "Изображение будет отображаться ненавязчиво на фоне") {
            chooseWallpaper()
        })
        appearance.addView(label("Прозрачность карточек", 13f, palette.primary, true, 14))
        val opacity = settingSeekBar(
            getSharedPreferences(BazAppearance.PREFS, MODE_PRIVATE).getInt(BazAppearance.KEY_OPACITY, 92) - 35,
            65
        ) { progress ->
            getSharedPreferences(BazAppearance.PREFS, MODE_PRIVATE).edit()
                .putInt(BazAppearance.KEY_OPACITY, progress + 35).apply()
        }
        appearance.addView(opacity, topParams(4))
        appearance.addView(label("Интенсивность свечения", 13f, palette.primary, true, 12))
        val glow = settingSeekBar(
            getSharedPreferences(BazAppearance.PREFS, MODE_PRIVATE).getInt(BazAppearance.KEY_GLOW, 55),
            100
        ) { progress ->
            getSharedPreferences(BazAppearance.PREFS, MODE_PRIVATE).edit()
                .putInt(BazAppearance.KEY_GLOW, progress).apply()
        }
        appearance.addView(glow, topParams(4))
        appearance.addView(actionButton("Предварительный просмотр", palette.raised) {
            previewTheme(getSharedPreferences(BazAppearance.PREFS, MODE_PRIVATE)
                .getString(BazAppearance.KEY_THEME, "emerald") ?: "emerald")
        }, topParams(14))
        page.addView(appearance, topParams(18))

        val voice = card()
        voice.addView(sectionTitle("ГОЛОС"))
        val selectedEngine = speechOutput.selectedEngine()
        voice.addView(settingRow(
            "Голосовой движок",
            selectedEngine?.let { engineId -> speechOutput.availableEngines().firstOrNull { it.first == engineId }?.second }
                ?: "Автоматически · RuVoice / RHVoice"
        ) { chooseVoiceEngine() })
        voice.addView(label("Скорость речи", 13f, palette.primary, true, 13))
        val savedRate = getSharedPreferences(VOICE_PREFS, MODE_PRIVATE).getFloat(SPEECH_RATE_KEY, 1.0f)
        val speedLabel = label(String.format(Locale.getDefault(), "%.2f×", savedRate), 12f, palette.muted, false, 3)
        voice.addView(speedLabel)
        val speed = SeekBar(this).apply {
            max = 60
            progress = ((savedRate.coerceIn(0.7f, 1.3f) - 0.7f) * 100f).toInt()
            progressTintList = android.content.res.ColorStateList.valueOf(palette.accent)
            thumbTintList = android.content.res.ColorStateList.valueOf(palette.accent)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    val rate = (progress + 70) / 100f
                    speedLabel.text = String.format(Locale.getDefault(), "%.2f×", rate)
                    if (fromUser) speechOutput.setSpeechRate(rate)
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }
        voice.addView(speed, topParams(2))
        voice.addView(textAction("Проверить голос", palette.accent) {
            speechOutput.speak("Привет! Это голос BAZ. Настройки речи сохранены.")
        }, topParams(5))
        page.addView(voice, topParams(12))

        val ai = card()
        ai.addView(sectionTitle("ИСКУССТВЕННЫЙ ИНТЕЛЛЕКТ И ПРИВАТНОСТЬ"))
        ai.addView(label(
            "Провайдеры, модели, API-ключи и разрешение на отправку текста управляются отдельно. Ключи остаются в Android Keystore.",
            13f, palette.muted, false, 7
        ))
        ai.addView(actionButton("Настройки ИИ и приватности", palette.raised) {
            open(AiSettingsActivity::class.java)
        }, topParams(12))
        page.addView(ai, topParams(12))

        val commands = card()
        commands.addView(sectionTitle("КОМАНДЫ И УСТРОЙСТВО"))
        commands.addView(settingRow("Мои голосовые команды", "Создание собственных локальных фраз") {
            open(CustomCommandsActivity::class.java)
        })
        commands.addView(settingRow("Центр управления телефоном", "Быстрые переходы к системным настройкам") {
            open(SystemControlCenterActivity::class.java)
        })
        page.addView(commands, topParams(12))

        val devCard = card()
        devCard.addView(sectionTitle("ДЛЯ РАЗРАБОТЧИКА"))
        devCard.addView(label(
            "Диагностика, журналы, тест микрофона и GigaAM-v4 находятся отдельно от обычного интерфейса.",
            13f, palette.muted, false, 6
        ))
        val developerButton = actionButton("Открыть панель разработчика", palette.raised) {
            if (getSharedPreferences(BazAppearance.PREFS, MODE_PRIVATE).getBoolean(KEY_DEV_MODE, false)) {
                open(DeveloperActivity::class.java)
            } else {
                Toast.makeText(this, "Сначала включи режим разработчика.", Toast.LENGTH_SHORT).show()
            }
        }
        val devSwitch = Switch(this).apply {
            text = "Режим разработчика"
            textSize = 14f
            setTextColor(palette.primary)
            isChecked = getSharedPreferences(BazAppearance.PREFS, MODE_PRIVATE)
                .getBoolean(KEY_DEV_MODE, false)
            setOnCheckedChangeListener { _, checked ->
                getSharedPreferences(BazAppearance.PREFS, MODE_PRIVATE).edit()
                    .putBoolean(KEY_DEV_MODE, checked).apply()
                developerButton.visibility = if (checked) View.VISIBLE else View.GONE
            }
        }
        devCard.addView(devSwitch, topParams(13))
        developerButton.visibility = if (devSwitch.isChecked) View.VISIBLE else View.GONE
        devCard.addView(developerButton, topParams(8))
        page.addView(devCard, topParams(12))

        page.addView(label(
            "Изменение оформления не меняет модель распознавания, локальные команды или сохранённые ключи.",
            11f, palette.muted, false, 18
        ))
        contentHost.addView(ScrollView(this).apply {
            isFillViewport = true
            addView(page)
            setBackgroundColor(Color.TRANSPARENT)
        })
    }

    private fun chooseTheme() {
        val keys = listOf("emerald", "graphite", "midnight", "light")
        val labels = arrayOf("Emerald · Изумрудная", "Graphite · Графит", "Midnight · Полночь", "Light · Светлая")
        showAnimatedDialog(
            dialogBuilder()
                .setTitle("Тема BAZ")
                .setItems(labels) { _, which -> previewTheme(keys[which]) }
                .setNegativeButton("Отмена", null)
        )
    }

    private fun previewTheme(themeKey: String) {
        val preview = BazAppearance.paletteForTheme(this, themeKey)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(22), dp(22), dp(22))
            setBackgroundColor(preview.background)
        }
        box.addView(label("BAZ", 25f, preview.primary, true))
        box.addView(label(
            when (themeKey) {
                "graphite" -> "Graphite · Графитовый минимализм"
                "midnight" -> "Midnight · Глубокий синий"
                "light" -> "Light · Светлая тема"
                else -> "Emerald · Чёрный и изумрудный"
            },
            13f, preview.muted, false, 4
        ))
        val sample = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            background = rounded(preview.surface, 18)
        }
        sample.addView(label("Пример карточки", 16f, preview.primary, true))
        sample.addView(label("Текст, фон и акцент темы", 12f, preview.muted, false, 6))
        sample.addView(label("Активное состояние", 12f, preview.accent, true, 12))
        box.addView(sample, topParams(18))
        showAnimatedDialog(
            dialogBuilder()
                .setTitle("Предпросмотр темы")
                .setView(box)
                .setNegativeButton("Назад", null)
                .setPositiveButton("Применить") { _, _ ->
                    getSharedPreferences(BazAppearance.PREFS, MODE_PRIVATE).edit()
                        .putString(BazAppearance.KEY_THEME, themeKey).apply()
                    applyAppearanceWithTransition()
                }
        )
    }

    private fun chooseAccent() {
        val colors = listOf(
            "По умолчанию для темы" to 0,
            "Изумрудный" to Color.rgb(72, 166, 119),
            "Серебристый" to Color.rgb(164, 177, 190),
            "Синий" to Color.rgb(88, 139, 218),
            "Фиолетовый" to Color.rgb(151, 119, 205),
            "Тёплый янтарный" to Color.rgb(191, 151, 88)
        )
        dialogBuilder()
            .setTitle("Цвет акцента")
            .setItems(colors.map { it.first }.toTypedArray()) { _, which ->
                getSharedPreferences(BazAppearance.PREFS, MODE_PRIVATE).edit()
                    .putInt(BazAppearance.KEY_ACCENT, colors[which].second).apply()
                applyAppearanceWithTransition()
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun chooseWallpaper() {
        val choices = arrayOf("Выбрать изображение", "Убрать обои")
        dialogBuilder()
            .setTitle("Фон приложения")
            .setItems(choices) { _, which ->
                if (which == 0) {
                    val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "image/*"
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                    }
                    startActivityForResult(intent, REQUEST_WALLPAPER)
                } else {
                    getSharedPreferences(BazAppearance.PREFS, MODE_PRIVATE).edit()
                        .remove(BazAppearance.KEY_WALLPAPER).apply()
                    buildWallpaper()
                }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun chooseVoiceEngine() {
        val engines = speechOutput.availableEngines()
        val options = mutableListOf<Pair<String, String>>()
        options.add("auto" to "Автоматически · RuVoice / RHVoice")
        engines.forEach { (id, label) ->
            if (id != "auto") options.add(id to label)
        }
        val current = speechOutput.selectedEngine() ?: "auto"
        val selected = options.indexOfFirst { it.first == current }.coerceAtLeast(0)
        dialogBuilder()
            .setTitle("Голос BAZ")
            .setSingleChoiceItems(options.map { it.second }.toTypedArray(), selected) { dialog, which ->
                val id = options[which].first
                speechOutput.selectEngine(if (id == "auto") null else id)
                dialog.dismiss()
                Toast.makeText(this, "Настройка голоса сохранена.", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Закрыть", null)
            .show()
    }

    private fun settingSeekBar(progressValue: Int, maxValue: Int, changed: (Int) -> Unit): SeekBar =
        SeekBar(this).apply {
            max = maxValue
            progress = progressValue.coerceIn(0, maxValue)
            progressTintList = android.content.res.ColorStateList.valueOf(palette.accent)
            thumbTintList = android.content.res.ColorStateList.valueOf(palette.accent)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) changed(progress)
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    if (selectedTab == TAB_SETTINGS) {
                        applyAppearanceWithTransition()
                    }
                }
            })
        }

    private fun themeName(): String = when (
        getSharedPreferences(BazAppearance.PREFS, MODE_PRIVATE).getString(BazAppearance.KEY_THEME, "emerald")
    ) {
        "graphite" -> "Graphite · Графит"
        "midnight" -> "Midnight · Полночь"
        "light" -> "Light · Светлая"
        else -> "Emerald · Изумрудная"
    }

    private fun dialogBuilder(): AlertDialog.Builder = AlertDialog.Builder(
        this,
        if (palette.isLight) android.R.style.Theme_Material_Light_Dialog_Alert
        else android.R.style.Theme_Material_Dialog_Alert
    )

    private fun showAnimatedDialog(builder: AlertDialog.Builder): AlertDialog {
        val dialog = builder.create()
        dialog.show()
        BazMotion.enter(dialog.window?.decorView, offsetPx = dp(5).toFloat(), durationMs = 190L)
        return dialog
    }

    // -------------------------------------------------------------------------
    // UI helpers
    // -------------------------------------------------------------------------

    private fun page() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(22), dp(22), dp(22), dp(24))
        setBackgroundColor(Color.TRANSPARENT)
    }

    private fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(17), dp(16), dp(17), dp(16))
        background = rounded(BazAppearance.cardColor(this@MainActivity, palette), 20)
    }

    private fun sectionTitle(value: String) =
        label(value, 10f, palette.accent, true)

    private fun settingRow(title: String, description: String, click: () -> Unit): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(11), 0, dp(10))
            setOnClickListener { click() }
        }
        BazMotion.bindPressFeedback(row)
        row.addView(label(title, 15f, palette.primary, true))
        row.addView(label(description, 12f, palette.muted, false, 4))
        return row
    }

    private fun actionButton(value: String, color: Int, primary: Boolean = false, click: () -> Unit) =
        TextView(this).apply {
            text = value
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(if (primary) Color.BLACK else palette.primary)
            background = rounded(color, 15)
            minHeight = dp(50)
            setPadding(dp(15), dp(9), dp(15), dp(9))
            setOnClickListener { click() }
            BazMotion.bindPressFeedback(this)
        }

    private fun compactAction(value: String, click: () -> Unit) =
        TextView(this).apply {
            text = value
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(palette.muted)
            background = rounded(palette.surface, 12)
            setPadding(dp(8), 0, dp(8), 0)
            setOnClickListener { click() }
            BazMotion.bindPressFeedback(this)
        }

    private fun iconButton(value: String, click: () -> Unit) =
        TextView(this).apply {
            text = value
            textSize = 21f
            gravity = Gravity.CENTER
            setTextColor(palette.accent)
            background = rounded(palette.raised, 14)
            setOnClickListener { click() }
            contentDescription = value
            BazMotion.bindPressFeedback(this)
        }

    private fun textAction(value: String, color: Int, click: () -> Unit) =
        TextView(this).apply {
            text = value
            textSize = 13f
            setTextColor(color)
            setPadding(dp(2), dp(5), dp(2), dp(5))
            setOnClickListener { click() }
            BazMotion.bindPressFeedback(this)
        }

    private fun smallAction(value: String, click: () -> Unit) =
        TextView(this).apply {
            text = value
            textSize = 10f
            setTextColor(palette.accent)
            setOnClickListener { click() }
            BazMotion.bindPressFeedback(this)
        }

    private fun label(
        value: String,
        size: Float,
        color: Int,
        bold: Boolean,
        top: Int = 0
    ) = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
        setLineSpacing(dp(2).toFloat(), 1f)
        layoutParams = topParams(top)
    }

    private fun divider(top: Int): View = View(this).apply {
        setBackgroundColor(BazAppearance.blend(palette.background, palette.muted, 0.16f))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(1)
        ).apply { topMargin = dp(top) }
    }

    private fun space(top: Int): View = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(1, dp(top))
    }

    private fun spaceHorizontal(width: Int): View = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(dp(width), 1)
    }

    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }

    private fun topParams(top: Int) = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
    ).apply { topMargin = dp(top) }

    private fun dp(value: Int): Int = BazAppearance.dp(this, value)

    private fun dp(value: Float): Float = value * resources.displayMetrics.density

    private fun open(target: Class<*>) {
        startActivity(Intent(this, target))
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
    }

    private fun applyAppearanceWithTransition() {
        BazMotion.fadeOut(rootFrame, durationMs = 135L) {
            if (isFinishing || isDestroyed) return@fadeOut
            applyPalette()
            buildShell()
            showTab(TAB_SETTINGS)
            rootFrame.alpha = 0f
            BazMotion.enter(rootFrame, offsetPx = 0f, durationMs = 230L)
        }
    }

    private fun hideKeyboard() {
        try {
            val manager = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            manager.hideSoftInputFromWindow(currentFocus?.windowToken, 0)
        } catch (_: Exception) { }
    }

    private fun copyText(value: String) {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("BAZ", value))
        Toast.makeText(this, "Ответ скопирован.", Toast.LENGTH_SHORT).show()
    }

    private fun formatTime(timestamp: Long): String =
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(timestamp))

    private fun markdown(source: String): CharSequence {
        val output = SpannableStringBuilder()
        var inCode = false
        source.lines().forEachIndexed { index, sourceLine ->
            val line = sourceLine.trimStart()
            if (line.startsWith("```")) {
                inCode = !inCode
            } else {
                val start = output.length
                var display = sourceLine
                var heading = false
                if (!inCode) {
                    val hashCount = display.takeWhile { it == '#' }.length
                    if (hashCount in 1..3 && display.length > hashCount && display[hashCount] == ' ') {
                        display = display.drop(hashCount + 1)
                        heading = true
                    } else if (display.trimStart().startsWith("- ") || display.trimStart().startsWith("* ")) {
                        display = "• " + display.trimStart().drop(2)
                    } else if (Regex("^\\d+\\. ").containsMatchIn(display.trimStart())) {
                        display = display.trimStart()
                    }
                }
                output.append(display)
                if (inCode) {
                    output.setSpan(TypefaceSpan("monospace"), start, output.length, 0)
                    output.setSpan(
                        BackgroundColorSpan(palette.raised),
                        start,
                        output.length,
                        0
                    )
                } else if (heading && output.length > start) {
                    output.setSpan(StyleSpan(Typeface.BOLD), start, output.length, 0)
                    output.setSpan(RelativeSizeSpan(1.08f), start, output.length, 0)
                }
                if (index < source.lines().lastIndex) output.append("\n")
            }
        }

        val plain = output.toString()
        Regex("\\*\\*(.+?)\\*\\*").findAll(plain).forEach { match ->
            output.setSpan(StyleSpan(Typeface.BOLD), match.range.first, match.range.last + 1, 0)
        }
        Regex("(?<!\\*)\\*([^*]+)\\*(?!\\*)").findAll(plain).forEach { match ->
            output.setSpan(StyleSpan(Typeface.ITALIC), match.range.first, match.range.last + 1, 0)
        }
        Regex("`([^`]+)`").findAll(plain).forEach { match ->
            output.setSpan(TypefaceSpan("monospace"), match.range.first, match.range.last + 1, 0)
            output.setSpan(BackgroundColorSpan(palette.raised), match.range.first, match.range.last + 1, 0)
        }
        return output
    }

    @Deprecated("Uses ACTION_OPEN_DOCUMENT for broad Android compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_CHAT_VOICE) {
            val recognized = data?.getStringExtra(VoiceLoopActivity.EXTRA_RECOGNIZED_TEXT).orEmpty()
            if (resultCode == RESULT_OK && recognized.isNotBlank()) {
                sendChatMessage(recognized)
            }
            return
        }
        if (requestCode == REQUEST_WALLPAPER && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            try {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                getSharedPreferences(BazAppearance.PREFS, MODE_PRIVATE).edit()
                    .putString(BazAppearance.KEY_WALLPAPER, uri.toString()).apply()
                buildWallpaper()
            } catch (_: Exception) {
                Toast.makeText(this, "Не удалось сохранить доступ к изображению.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    companion object {
        private const val TAB_HOME = 0
        private const val TAB_CHATS = 1
        private const val TAB_SETTINGS = 2
        private const val TAB_MUSIC = 3
        private const val KEY_TAB = "selected_tab"
        private const val KEY_DEV_MODE = "developer_mode_enabled"
        private const val REQUEST_WALLPAPER = 9201
        private const val REQUEST_CHAT_VOICE = 9202
        private const val VOICE_PREFS = "baz_voice_preferences"
        private const val SPEECH_RATE_KEY = "speech_rate"
        private const val CHAT_SYSTEM_PROMPT =
            "Ты — BAZ, персональный ИИ-помощник. Отвечай на русском языке, если пользователь не попросил другой язык. " +
                "В чате можно использовать Markdown: заголовки, списки, выделение, таблицы и блоки кода. " +
                "Для сложных вопросов давай структурированные и достаточно подробные объяснения. " +
                "Не выдумывай факты и прямо отмечай неопределённость. " +
                "Не утверждай, что выполнил действие на телефоне: Android-команды выполняются только локальным движком BAZ. " +
                "Не проси пароли, API-ключи, платёжные данные и другие секреты. " +
                "Не утверждай, что имеешь доступ к Telegram-сообщениям, контактам или файлам пользователя."
    }
}
