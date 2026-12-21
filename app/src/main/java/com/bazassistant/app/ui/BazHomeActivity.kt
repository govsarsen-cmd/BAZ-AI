package com.bazassistant.app.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.cos
import kotlin.math.sin
import com.bazassistant.app.ai.AiPrivacy

private val BazAccent = Color(0xFF0A84FF)
private val BazGreen = Color(0xFF34C759)
private val BazRed = Color(0xFFFF3B30)
private val BazMuted = Color(0xFF8E8E93)
private val BazCardShape = RoundedCornerShape(20.dp)

class BazHomeActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val initialStyle = BazUiPrefs.style(this)
        val initialDark = BazUiPrefs.darkMode(this)
        val initialReduceMotion = BazUiPrefs.reduceMotion(this)
        val showOnboarding = !BazUiPrefs.onboardingDone(this)
        val initialCloudConsent = AiPrivacy.isCloudTextAllowed(this)

        setContent {
            var style by rememberSaveable { mutableStateOf(initialStyle) }
            var darkMode by rememberSaveable { mutableStateOf(initialDark) }
            var reduceMotion by rememberSaveable { mutableStateOf(initialReduceMotion) }
            var cloudAllowed by rememberSaveable { mutableStateOf(initialCloudConsent) }
            var page by rememberSaveable { mutableStateOf(if (showOnboarding) BazPage.ONBOARDING else BazPage.HOME) }
            var status by rememberSaveable { mutableStateOf("Распознавание готово") }
            var transcript by rememberSaveable { mutableStateOf("Здесь появится твоя фраза") }
            var answer by rememberSaveable { mutableStateOf("Скажи, что нужно сделать — я помогу.") }
            var listening by rememberSaveable { mutableStateOf(false) }
            var speaking by rememberSaveable { mutableStateOf(false) }
            var commandsOpen by rememberSaveable { mutableStateOf(false) }
            var infoDialog by rememberSaveable { mutableStateOf<String?>(null) }

            val controller = remember {
                AssistantController(applicationContext, object : AssistantController.Listener {
                    override fun onState(text: String, isListening: Boolean) {
                        status = text
                        listening = isListening
                    }
                    override fun onTranscript(text: String) { transcript = text }
                    override fun onAnswer(text: String) { answer = text }
                    override fun onError(text: String) {
                        status = text
                        listening = false
                        speaking = false
                    }
                    override fun onSpeakingChanged(value: Boolean) { speaking = value }
                })
            }
            LaunchedEffect(controller) { status = controller.modelStatus() }
            DisposableEffect(controller) {
                val lifecycle = this@BazHomeActivity.lifecycle
                val observer = LifecycleEventObserver { _, event ->
                    if (event == Lifecycle.Event.ON_PAUSE) {
                        // This screen does not run a foreground microphone service.
                        // Stop capture and pending cloud/TTS work when the app leaves it.
                        controller.cancelRequest()
                    }
                }
                lifecycle.addObserver(observer)
                onDispose {
                    lifecycle.removeObserver(observer)
                    controller.close()
                }
            }

            DisposableEffect(this@BazHomeActivity) {
                val privacyPrefs = getSharedPreferences(AiPrivacy.PREFS, MODE_PRIVATE)
                val consentListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
                    if (key == AiPrivacy.KEY_ALLOW_CLOUD_TEXT) {
                        cloudAllowed = AiPrivacy.isCloudTextAllowed(this@BazHomeActivity)
                    }
                }
                privacyPrefs.registerOnSharedPreferenceChangeListener(consentListener)
                onDispose {
                    privacyPrefs.unregisterOnSharedPreferenceChangeListener(consentListener)
                }
            }

            val pipelineState by controller.uiState.collectAsState()
            LaunchedEffect(pipelineState) {
                status = when (val state = pipelineState) {
                    AssistantUiState.LoadingModel -> "Загружаю модель…"
                    AssistantUiState.Idle -> "Распознавание готово"
                    is AssistantUiState.Listening -> "Слушаю…"
                    AssistantUiState.Recognizing -> "Распознаю речь локально…"
                    AssistantUiState.RunningLocal -> "Выполняю локальную команду…"
                    AssistantUiState.AskingCloud -> "Обрабатываю текст в облачном ИИ…"
                    AssistantUiState.Speaking -> "Озвучиваю ответ…"
                    is AssistantUiState.Error -> state.message
                }
            }
            val debugTimings by controller.debugTimings.collectAsState()
            var debugPanel by rememberSaveable { mutableStateOf(false) }
            val haptics = LocalHapticFeedback.current
            LaunchedEffect(pipelineState::class) {
                when (pipelineState) {
                    is AssistantUiState.Error -> haptics.performHapticFeedback(HapticFeedbackType.Reject)
                    is AssistantUiState.Listening -> haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                    else -> Unit
                }
            }

            val microphonePermission = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission()
            ) { granted ->
                if (granted) controller.startListening() else status = "Разрешение на микрофон не выдано."
            }
            val notificationPermission = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission()
            ) { granted ->
                status = if (granted) "Уведомления разрешены." else "Уведомления не разрешены."
            }
            val requestMic: () -> Unit = {
                if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    Unit
                } else microphonePermission.launch(android.Manifest.permission.RECORD_AUDIO)
            }
            val toggleVoice: () -> Unit = {
                if (controller.isListening) controller.stopListening()
                else if (speaking) controller.stopSpeaking()
                else if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    controller.startListening()
                } else microphonePermission.launch(android.Manifest.permission.RECORD_AUDIO)
            }

            BazTheme(style, darkMode, reduceMotion) {
                BazRoot(
                    page = page,
                    onPage = { page = it },
                    style = style,
                    onStyle = { style = it; BazUiPrefs.saveStyle(this, it) },
                    darkMode = darkMode,
                    onDarkMode = { darkMode = it; BazUiPrefs.saveDarkMode(this, it) },
                    reduceMotion = reduceMotion,
                    onReduceMotion = { reduceMotion = it; BazUiPrefs.saveReduceMotion(this, it) },
                    cloudAllowed = cloudAllowed,
                    onCloudAllowed = {
                        cloudAllowed = it
                        AiPrivacy.setCloudTextAllowed(this, it)
                        if (!it) controller.cancelCloudRequest()
                    },
                    status = status,
                    transcript = transcript,
                    answer = answer,
                    listening = listening,
                    speaking = speaking,
                    onToggleVoice = toggleVoice,
                    onRequestMic = requestMic,
                    onRequestNotifications = {
                        if (android.os.Build.VERSION.SDK_INT >= 33) notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                    },
                    onFinishOnboarding = {
                        BazUiPrefs.completeOnboarding(this)
                        page = if (controller.modelStatus().contains("нет модели", true) || controller.modelStatus().contains("нет словаря", true) || controller.modelStatus().contains("не установлена", true)) BazPage.MODEL_INSTALL else BazPage.HOME
                    },
                    onDeveloper = { startActivity(Intent().setClassName(this, "com.bazassistant.app.MainActivity")) },
                    onAiSettings = { startActivity(Intent().setClassName(this, "com.bazassistant.app.ai.AiSettingsActivity")) },
                    onMusic = { startActivity(Intent().setClassName(this, "com.bazassistant.app.music.MusicActivity")) },
                    onGeminiLive = { startActivity(Intent().setClassName(this, "com.bazassistant.app.ai.GeminiLiveActivity")) },
                    onInfo = { infoDialog = it },
                    pipelineState = pipelineState,
                    audioLevel = (pipelineState as? AssistantUiState.Listening)?.level ?: 0f,
                    debugTimings = debugTimings,
                    debugPanel = debugPanel,
                    onToggleDebug = { debugPanel = !debugPanel },
                    onSubmitText = { controller.submitText(it) },
                    onCancelRequest = { controller.cancelRequest() },
                    onSpeechRateChanged = { controller.setSpeechRate(it) },
                    onSpeechEngineChanged = { controller.selectSpeechEngine(it) },
                    onTestVoice = { controller.testVoice() },
                    onClearHistory = { controller.clearConversation() },
                    onInstallModel = { page = BazPage.MODEL_INSTALL },
                    onModelInstalled = { controller.reloadModel(); page = BazPage.HOME },
                    micGranted = checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED,
                    notificationsGranted = android.os.Build.VERSION.SDK_INT < 33 || checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED,
                    commandsOpen = commandsOpen,
                    onCommandsOpen = { commandsOpen = it }
                )
                if (infoDialog != null) {
                    AlertDialog(
                        onDismissRequest = { infoDialog = null },
                        title = { Text(infoDialog ?: "") },
                        text = { Text(settingDescription(infoDialog ?: "")) },
                        confirmButton = { TextButton(onClick = { infoDialog = null }) { Text("Понятно") } }
                    )
                }
            }
        }
    }
}

private enum class BazPage { HOME, SETTINGS, ONBOARDING, MODEL_INSTALL }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BazRoot(
    page: BazPage,
    onPage: (BazPage) -> Unit,
    style: BazStyle,
    onStyle: (BazStyle) -> Unit,
    darkMode: Boolean,
    onDarkMode: (Boolean) -> Unit,
    reduceMotion: Boolean,
    onReduceMotion: (Boolean) -> Unit,
    cloudAllowed: Boolean,
    onCloudAllowed: (Boolean) -> Unit,
    status: String,
    transcript: String,
    answer: String,
    listening: Boolean,
    speaking: Boolean,
    onToggleVoice: () -> Unit,
    onRequestMic: () -> Unit,
    onRequestNotifications: () -> Unit,
    onFinishOnboarding: () -> Unit,
    onDeveloper: () -> Unit,
    onAiSettings: () -> Unit,
    onMusic: () -> Unit,
    onGeminiLive: () -> Unit,
    onInfo: (String) -> Unit,
    pipelineState: AssistantUiState,
    audioLevel: Float,
    debugTimings: Map<String, Long>,
    debugPanel: Boolean,
    onToggleDebug: () -> Unit,
    onSubmitText: (String) -> Unit,
    onCancelRequest: () -> Unit,
    onSpeechRateChanged: (Float) -> Unit,
    onSpeechEngineChanged: (String?) -> Unit,
    onTestVoice: () -> Unit,
    onClearHistory: () -> Unit,
    onInstallModel: () -> Unit,
    onModelInstalled: () -> Unit,
    micGranted: Boolean,
    notificationsGranted: Boolean,
    commandsOpen: Boolean,
    onCommandsOpen: (Boolean) -> Unit
) {
    BackHandler(enabled = page != BazPage.HOME || commandsOpen) {
        if (commandsOpen) onCommandsOpen(false) else onPage(BazPage.HOME)
    }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            if (page == BazPage.HOME) MicDock(
                listening = listening,
                speaking = speaking,
                onClick = onToggleVoice
            )
        }
    ) { padding ->
        when (page) {
            BazPage.HOME -> HomeScreen(
                modifier = Modifier.padding(padding),
                status = status,
                transcript = transcript,
                answer = answer,
                listening = listening,
                speaking = speaking,
                reduceMotion = reduceMotion,
                cloudAllowed = cloudAllowed,
                pipelineState = pipelineState,
                audioLevel = audioLevel,
                debugTimings = debugTimings,
                debugPanel = debugPanel,
                onToggleDebug = onToggleDebug,
                onSubmitText = onSubmitText,
                onCancelRequest = onCancelRequest,
                onInstallModel = onInstallModel,
                onCommands = { onCommandsOpen(true) },
                onSettings = { onPage(BazPage.SETTINGS) },
                onMusic = onMusic,
                onGeminiLive = onGeminiLive,
                onSuggestion = onSubmitText
            )
            BazPage.SETTINGS -> BazSettingsScreen(
                style = style,
                onStyle = onStyle,
                darkMode = darkMode,
                onDarkMode = onDarkMode,
                reduceMotion = reduceMotion,
                onReduceMotion = onReduceMotion,
                cloudAllowed = cloudAllowed,
                onCloudAllowed = onCloudAllowed,
                micGranted = micGranted,
                notificationsGranted = notificationsGranted,
                onRequestMic = onRequestMic,
                onRequestNotifications = onRequestNotifications,
                onSpeechRateChanged = onSpeechRateChanged,
                onSpeechEngineChanged = onSpeechEngineChanged,
                onTestVoice = onTestVoice,
                onClearHistory = onClearHistory,
                onDeveloper = onDeveloper,
                onAiSettings = onAiSettings,
                onAboutLicenses = { onInfo("О приложении") },
                onBack = { onPage(BazPage.HOME) }
            )
            BazPage.MODEL_INSTALL -> BazModelInstallScreen(
                onBack = { onPage(BazPage.HOME) },
                onInstalled = onModelInstalled
            )
            BazPage.ONBOARDING -> OnboardingScreen(
                cloudAllowed = cloudAllowed,
                onCloudAllowed = onCloudAllowed,
                onRequestMic = onRequestMic,
                reduceMotion = reduceMotion,
                onFinish = onFinishOnboarding
            )
        }
    }

    if (commandsOpen) {
        ModalBottomSheet(
            onDismissRequest = { onCommandsOpen(false) },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false),
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            dragHandle = { BottomSheetDefaults.DragHandle() }
        ) {
            BazCommandsSheet { phrase ->
                onSubmitText(phrase)
                onCommandsOpen(false)
            }
        }
    }
}

@Composable
private fun HomeScreen(
    modifier: Modifier,
    status: String,
    transcript: String,
    answer: String,
    listening: Boolean,
    speaking: Boolean,
    reduceMotion: Boolean,
    cloudAllowed: Boolean,
    pipelineState: AssistantUiState,
    audioLevel: Float,
    debugTimings: Map<String, Long>,
    debugPanel: Boolean,
    onToggleDebug: () -> Unit,
    onSubmitText: (String) -> Unit,
    onCancelRequest: () -> Unit,
    onInstallModel: () -> Unit,
    onCommands: () -> Unit,
    onSettings: () -> Unit,
    onMusic: () -> Unit,
    onGeminiLive: () -> Unit,
    onSuggestion: (String) -> Unit
) {
    val modelMissing = status.contains("нет модели", true) || status.contains("нет словаря", true) || status.contains("не найдена", true) || status.contains("не установлена", true)
    val modelLoading = status.contains("загружа", true) && !modelMissing
    val hasError = status.contains("ошибка", true) || status.contains("не удалось", true)
    val orbState = when (pipelineState) {
        AssistantUiState.LoadingModel -> OrbState.LOADING
        AssistantUiState.Idle -> OrbState.IDLE
        is AssistantUiState.Listening -> OrbState.LISTENING
        AssistantUiState.Recognizing, AssistantUiState.RunningLocal, AssistantUiState.AskingCloud -> OrbState.THINKING
        AssistantUiState.Speaking -> OrbState.SPEAKING
        is AssistantUiState.Error -> OrbState.ERROR
    }
    var typedText by rememberSaveable { mutableStateOf("") }
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 22.dp, end = 22.dp, top = 18.dp, bottom = 22.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Column(Modifier.combinedClickable(onClick = {}, onLongClick = onToggleDebug)) {
                        Text("БАЗ", style = MaterialTheme.typography.headlineLarge, letterSpacing = (-1.2).sp)
                        Text("Твой голосовой помощник", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                RoundIconButton("Настройки", "sliders", onSettings)
            }
            Spacer(Modifier.height(18.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StateChip(if (modelLoading) "Загрузка модели" else if (modelMissing) "Модель не загружена" else "Распознавание готово", !modelMissing && !hasError)
                StateChip(if (cloudAllowed) "Облачный ИИ: вкл" else "Облачный ИИ: выкл", cloudAllowed)
            }
            Spacer(Modifier.height(20.dp))
            Text(
                when (orbState) {
                    OrbState.IDLE -> "Я слушаю, когда ты готов"
                    OrbState.LISTENING -> "Я тебя слушаю"
                    OrbState.THINKING -> "Секунду, думаю…"
                    OrbState.LOADING -> "Загружаю модель…"
                    OrbState.SPEAKING -> "Отвечаю"
                    OrbState.ERROR -> "Что-то пошло не так"
                },
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(8.dp))
            BazOrb(state = orbState, level = audioLevel, style = BazUiPrefs.style(LocalContext.current), modifier = Modifier.size(208.dp), reduceMotion = reduceMotion)
            Spacer(Modifier.height(10.dp))
            Text(
                status,
                color = if (hasError) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
            )
            if (debugPanel) {
                Surface(Modifier.fillMaxWidth().padding(top = 8.dp), color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(12.dp)) {
                    Column(Modifier.padding(12.dp)) {
                        Text("Отладка · только локально", fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                        debugTimings.forEach { (name, value) -> Text("$name: ${value} мс", fontSize = 11.sp) }
                    }
                }
            }
            if (modelMissing || modelLoading || hasError) {
                Spacer(Modifier.height(12.dp))
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.surface,
                    shape = BazCardShape,
                    tonalElevation = 1.dp,
                    border = androidx.compose.foundation.BorderStroke(
                        0.7.dp,
                        if (hasError) BazRed.copy(alpha = 0.45f) else MaterialTheme.colorScheme.outlineVariant
                    )
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Text(
                            when {
                                hasError -> "Нужна небольшая проверка"
                                modelLoading -> "Загрузка модели"
                                else -> "Модель ещё не установлена"
                            },
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            when {
                                hasError -> status
                                modelLoading -> "Подготавливаю локальное распознавание. Не закрывай приложение."
                                else -> "Установи GigaAM-v4 и Silero VAD, чтобы включить офлайн-распознавание."
                            },
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 13.sp,
                            lineHeight = 19.sp
                        )
                        if (modelMissing) {
                            Spacer(Modifier.height(12.dp))
                            Button(onClick = onInstallModel, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Установить модель") }
                        }
                    }
                }
            }
            Spacer(Modifier.height(22.dp))
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                shape = BazCardShape,
                shadowElevation = 3.dp,
                border = androidx.compose.foundation.BorderStroke(0.7.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.75f))
            ) {
                Column(Modifier.padding(18.dp)) {
                    Text("ТВОЯ ФРАЗА", color = MaterialTheme.colorScheme.primary, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                    Spacer(Modifier.height(8.dp))
                    Text(transcript, style = MaterialTheme.typography.headlineSmall, lineHeight = 27.sp)
                    HorizontalDivider(Modifier.padding(vertical = 15.dp), color = MaterialTheme.colorScheme.outlineVariant)
                    Text("ОТВЕТ БАЗ", color = MaterialTheme.colorScheme.primary, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                    Spacer(Modifier.height(8.dp))
                    Text(answer, style = MaterialTheme.typography.bodyLarge, lineHeight = 23.sp)
                }
            }
            Spacer(Modifier.height(18.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Попробуй сказать", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onCommands, modifier = Modifier.heightIn(min = 48.dp)) { Text("Все команды") }
            }
            SuggestionPill("Поставь таймер на 10 минут", onSubmitText)
            SuggestionPill("Включи фонарик", onSubmitText)
            SuggestionPill("Открой Telegram", onSubmitText)
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = typedText,
                onValueChange = { typedText = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("Напиши сообщение БАЗ…") },
                shape = RoundedCornerShape(18.dp),
                trailingIcon = {
                    TextButton(onClick = { onSubmitText(typedText); typedText = "" }, enabled = typedText.isNotBlank(), modifier = Modifier.heightIn(min = 48.dp)) { Text("Отправить") }
                },
                maxLines = 3
            )
            if (pipelineState is AssistantUiState.AskingCloud) {
                TextButton(onClick = onCancelRequest, modifier = Modifier.heightIn(min = 48.dp)) { Text("Отменить запрос") }
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = onMusic, modifier = Modifier.weight(1f).heightIn(min = 48.dp), shape = CircleShape) {
                    Text("Музыка")
                }
                OutlinedButton(onClick = onCommands, modifier = Modifier.weight(1f).heightIn(min = 48.dp), shape = CircleShape) {
                    Text("Что я умею")
                }
            }
            Spacer(Modifier.height(10.dp))
            Button(
                onClick = onGeminiLive,
                modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp),
                shape = RoundedCornerShape(18.dp)
            ) {
                Text("Gemini Live · разговор в реальном времени")
            }
        }
    }
}

private enum class OrbState { IDLE, LISTENING, THINKING, LOADING, SPEAKING, ERROR }

@Composable
private fun BazOrb(
    state: OrbState,
    level: Float = 0f,
    style: BazStyle = BazStyle.AUTO,
    modifier: Modifier = Modifier,
    reduceMotion: Boolean = false
) {
    val pulse by animateFloatAsState(
        targetValue = if (reduceMotion) 1f else when (state) {
            OrbState.IDLE -> 1f
            OrbState.LISTENING -> 1f + (level.coerceIn(0f, 1f) * 0.16f)
            OrbState.THINKING -> 0.96f
            OrbState.LOADING -> 1.02f
            OrbState.SPEAKING -> 1.04f
            OrbState.ERROR -> 0.94f
        },
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = Spring.DampingRatioMediumBouncy),
        label = "baz-orb-scale"
    )
    val colors = when (state) {
        OrbState.IDLE -> listOf(Color(0xFF83C9FF), Color(0xFF2878F0), Color(0xFFB2A2FF))
        OrbState.LISTENING -> listOf(Color(0xFF55D8D0), Color(0xFF168DCE), Color(0xFF6D8EFF))
        OrbState.THINKING -> listOf(Color(0xFF9B8BFF), Color(0xFF4779E8), Color(0xFF70C6FF))
        OrbState.LOADING -> listOf(Color(0xFF70C6FF), Color(0xFF2878F0), Color(0xFF9B8BFF))
        OrbState.SPEAKING -> listOf(Color(0xFF62D7B2), Color(0xFF3188E8), Color(0xFF8A9BFF))
        OrbState.ERROR -> listOf(Color(0xFFFF9A8D), Color(0xFFE65362), Color(0xFFB77AFF))
    }
    val cleanStyle = style == BazStyle.CLEAN
    val morphTarget = if (cleanStyle || reduceMotion) 0f else when (state) {
        OrbState.IDLE, OrbState.LOADING -> 0f
        OrbState.LISTENING -> 1f
        OrbState.THINKING -> 1.45f
        OrbState.SPEAKING -> 2f
        OrbState.ERROR -> 0.6f
    }
    val morph by animateFloatAsState(
        targetValue = morphTarget,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = Spring.DampingRatioMediumBouncy),
        label = "baz-orb-morph"
    )
    val materialMorphShape = remember(morph) {
        GenericShape { size, _ ->
            val path = Path()
            val cx = size.width / 2f
            val cy = size.height / 2f
            val base = size.minDimension * 0.5f
            val cookie = morph.coerceIn(0f, 1f)
            val clover = (morph - 1f).coerceIn(0f, 1f)
            for (step in 0..144) {
                val angle = (step / 144f) * (Math.PI * 2.0)
                val radius = base * (1f + 0.045f * cookie * cos((angle * 12.0).toFloat()) +
                    0.14f * clover * cos((angle * 6.0).toFloat()))
                val x = cx + cos(angle).toFloat() * radius
                val y = cy + sin(angle).toFloat() * radius
                if (step == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
        }
    }
    val orbShape = if (cleanStyle) CircleShape else materialMorphShape
    val orbBrush = if (cleanStyle) Brush.linearGradient(colors) else Brush.linearGradient(
        listOf(MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.tertiaryContainer)
    )
    Box(
        modifier.semantics {
            contentDescription = when (state) {
                OrbState.IDLE -> "БАЗ готов"
                OrbState.LISTENING -> "БАЗ слушает"
                OrbState.THINKING -> "БАЗ обрабатывает запрос"
                OrbState.LOADING -> "БАЗ загружает модель"
                OrbState.SPEAKING -> "БАЗ отвечает"
                OrbState.ERROR -> "Ошибка БАЗ"
            }
        },
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(colors[0].copy(alpha = 0.20f), colors[1].copy(alpha = 0.02f), Color.Transparent),
                    center = center,
                    radius = size.minDimension * 0.52f
                ),
                radius = size.minDimension * 0.50f,
                center = center
            )
        }
        Box(
            Modifier
                .fillMaxSize(0.78f)
                .graphicsLayer(scaleX = pulse, scaleY = pulse)
                .shadow(22.dp, CircleShape)
                .clip(orbShape)
                .background(orbBrush, orbShape)
                .drawWithContent {
                    drawContent()
                    // Compose's BorderModifierNode can throw when this animated
                    // shape is measured with a zero-sized layout during startup.
                    if (size.width > 0f && size.height > 0f) {
                        val borderColor = Color.White.copy(alpha = 0.34f)
                        val borderStroke = Stroke(width = 1.dp.toPx())
                        if (cleanStyle) {
                            drawCircle(color = borderColor, style = borderStroke)
                        } else {
                            val outline = orbShape.createOutline(size, layoutDirection, this)
                            if (outline is Outline.Generic) {
                                drawPath(outline.path, color = borderColor, style = borderStroke)
                            }
                        }
                    }
                }
                .padding(10.dp),
            contentAlignment = Alignment.Center
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val c = Offset(size.width / 2f, size.height / 2f)
                drawCircle(Color.White.copy(alpha = 0.14f), radius = size.minDimension * 0.40f, center = c)
                drawCircle(
                    Brush.radialGradient(listOf(Color.White.copy(alpha = 0.42f), Color.Transparent), c, size.minDimension * 0.42f),
                    radius = size.minDimension * 0.42f,
                    center = Offset(size.width * 0.35f, size.height * 0.28f)
                )
                drawArc(
                    color = Color.White.copy(alpha = 0.34f),
                    startAngle = 205f,
                    sweepAngle = 115f,
                    useCenter = false,
                    topLeft = Offset(size.width * 0.20f, size.height * 0.20f),
                    size = androidx.compose.ui.geometry.Size(size.width * 0.60f, size.height * 0.60f),
                    style = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round)
                )
            }
            Text("Б", color = Color.White, style = MaterialTheme.typography.headlineLarge.copy(fontSize = 78.sp, lineHeight = 82.sp), fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
private fun MicDock(listening: Boolean, speaking: Boolean, onClick: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
        shadowElevation = 12.dp,
        border = androidx.compose.foundation.BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
    ) {
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 22.dp, end = 22.dp, top = 10.dp, bottom = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                Modifier.size(68.dp).shadow(12.dp, CircleShape).clip(CircleShape)
                    .background(if (listening) Color(0xFF1E9B71) else BazAccent)
                    .clickable(onClick = onClick)
                    .semantics {
                        contentDescription = if (listening) "Остановить запись" else if (speaking) "Остановить ответ" else "Начать голосовой ввод"
                        role = Role.Button
                    },
                contentAlignment = Alignment.Center
            ) {
                MicGlyph(Modifier.size(28.dp), Color.White)
            }
            Spacer(Modifier.height(6.dp))
            Text(
                if (listening) "Остановить" else if (speaking) "Остановить ответ" else "Нажми и говори",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 11.sp
            )
        }
    }
}

@Composable
private fun MicGlyph(modifier: Modifier = Modifier, tint: Color) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        drawRoundRect(tint, Offset(w * .37f, h * .08f), androidx.compose.ui.geometry.Size(w * .26f, h * .52f), androidx.compose.ui.geometry.CornerRadius(w * .14f), style = Stroke(2.dp.toPx()))
        drawArc(tint, 0f, 180f, false, Offset(w * .20f, h * .24f), androidx.compose.ui.geometry.Size(w * .60f, h * .55f), style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
        drawLine(tint, Offset(w * .50f, h * .78f), Offset(w * .50f, h * .93f), 2.dp.toPx(), cap = StrokeCap.Round)
        drawLine(tint, Offset(w * .34f, h * .93f), Offset(w * .66f, h * .93f), 2.dp.toPx(), cap = StrokeCap.Round)
    }
}

@Composable
private fun StateChip(label: String, good: Boolean) {
    Surface(
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.82f),
        shape = CircleShape,
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            Modifier.padding(horizontal = 11.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.size(7.dp).clip(CircleShape).background(if (good) BazGreen else BazMuted))
            Spacer(Modifier.width(7.dp))
            Text(label, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun SuggestionPill(text: String, onClick: (String) -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp).clickable { onClick(text) },
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surface,
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            Modifier.heightIn(min = 48.dp).padding(horizontal = 15.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("✦", color = MaterialTheme.colorScheme.primary, fontSize = 16.sp)
            Spacer(Modifier.width(11.dp))
            Text(text, fontSize = 13.sp)
            Spacer(Modifier.weight(1f))
            Text("›", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 20.sp)
        }
    }
}

@Composable
private fun RoundIconButton(label: String, glyph: String, onClick: () -> Unit) {
    Surface(
        modifier = Modifier.size(48.dp)
            .clickable(onClick = onClick)
            .semantics { contentDescription = label; role = Role.Button },
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surface,
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Box(contentAlignment = Alignment.Center) {
            SliderGlyph(Modifier.size(21.dp), MaterialTheme.colorScheme.onSurface)
        }
    }
}

@Composable
private fun SliderGlyph(modifier: Modifier = Modifier, tint: Color) {
    val surfaceColor = MaterialTheme.colorScheme.surface
    Canvas(modifier) {
        val x1 = size.width * 0.08f
        val x2 = size.width * 0.92f
        val ys = listOf(size.height * 0.22f, size.height * 0.50f, size.height * 0.78f)
        val knobs = listOf(size.width * 0.36f, size.width * 0.68f, size.width * 0.45f)
        ys.forEachIndexed { index, y ->
            drawLine(tint.copy(alpha = 0.78f), Offset(x1, y), Offset(x2, y), 1.7.dp.toPx(), cap = StrokeCap.Round)
            drawCircle(surfaceColor, 3.dp.toPx(), Offset(knobs[index], y))
            drawCircle(tint, 3.dp.toPx(), Offset(knobs[index], y), style = Stroke(1.5.dp.toPx()))
        }
    }
}

@Composable
private fun CommandsSheet() {
    val groups = listOf(
        "Телефон" to listOf("Включи фонарик", "Сделай громче", "Открой настройки"),
        "Время и напоминания" to listOf("Поставь таймер на 10 минут", "Который час?", "Напомни мне позже"),
        "Приложения" to listOf("Открой Telegram", "Открой YouTube"),
        "Музыка" to listOf("Включи музыку", "Следующий трек", "Пауза")
    )
    LazyColumn(
        Modifier.fillMaxWidth().heightIn(max = 650.dp).padding(horizontal = 22.dp),
        contentPadding = PaddingValues(bottom = 34.dp)
    ) {
        item {
            Text("Что я умею", style = MaterialTheme.typography.headlineMedium)
            Text("Примеры команд для голосового управления", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
            Spacer(Modifier.height(20.dp))
        }
        groups.forEach { group ->
            item {
                Text(group.first, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, modifier = Modifier.padding(start = 4.dp, bottom = 8.dp, top = 12.dp))
                Surface(color = MaterialTheme.colorScheme.background, shape = BazCardShape) {
                    Column(Modifier.padding(horizontal = 16.dp)) {
                        group.second.forEachIndexed { index, command ->
                            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(command, fontSize = 14.sp)
                            }
                            if (index != group.second.lastIndex) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        }
                    }
                }
            }
        }
    }
}

private fun BazStyle.label(): String = when (this) {
    BazStyle.AUTO -> "Авто · Material 3 Expressive"
    BazStyle.CLEAN -> "БАЗ · Clean"
    BazStyle.MATERIAL -> "Material 3 Expressive"
}

@Composable
private fun SettingsScreen(
    modifier: Modifier,
    style: BazStyle,
    onStyle: (BazStyle) -> Unit,
    darkMode: Boolean,
    onDarkMode: (Boolean) -> Unit,
    reduceMotion: Boolean,
    onReduceMotion: (Boolean) -> Unit,
    cloudAllowed: Boolean,
    onCloudAllowed: (Boolean) -> Unit,
    onDeveloper: () -> Unit,
    onAiSettings: () -> Unit,
    onRequestMic: () -> Unit,
    onInfo: (String) -> Unit,
    onBack: () -> Unit
) {
    LazyColumn(
        modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 28.dp)
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onBack, contentPadding = PaddingValues(horizontal = 10.dp)) {
                    Text("‹ Назад", color = MaterialTheme.colorScheme.primary)
                }
                Text("Настройки", style = MaterialTheme.typography.headlineMedium, letterSpacing = (-0.7).sp)
            }
            Spacer(Modifier.height(18.dp))
        }
        item { SettingsSection("ГОЛОС") }
        item {
            SettingsGroup {
                SettingRow("Голос и речь", "Настройка озвучивания и темпа", "›") { onInfo("Голос") }
                DividerLine()
                SettingRow("Распознавание", "GigaAM-v4 · локально", "›") { onInfo("Распознавание") }
            }
        }
        item { SettingsSection("ОБЛАЧНЫЙ ИИ") }
        item {
            SettingsGroup {
                SettingToggleRow("Облачные ответы", "Отправляется только текст после согласия", cloudAllowed, onCloudAllowed)
                DividerLine()
                SettingRow("Провайдер и модель", "Gemini, Groq и другие", "›", onAiSettings)
            }
        }
        item { SettingsSection("ПРИВАТНОСТЬ") }
        item {
            SettingsGroup {
                SettingRow("Данные и обработка", "Аудио остаётся на устройстве", "›") { onInfo("Приватность") }
                DividerLine()
                SettingRow("Очистить контекст", "Удалить историю текущего диалога", "›") { onInfo("Очистить контекст") }
            }
        }
        item { SettingsSection("ОФОРМЛЕНИЕ") }
        item {
            SettingsGroup {
                SettingToggleRow("Тёмная тема", "Светлая или тёмная палитра", darkMode, onDarkMode)
                DividerLine()
                SettingToggleRow("Уменьшить анимации", "Более спокойные переходы", reduceMotion, onReduceMotion)
                DividerLine()
                SettingRow("Стиль", style.label(), "Изменить") {
                    onStyle(
                        when (style) {
                            BazStyle.AUTO -> BazStyle.CLEAN
                            BazStyle.CLEAN -> BazStyle.MATERIAL
                            BazStyle.MATERIAL -> BazStyle.AUTO
                        }
                    )
                }
            }
        }
        item { SettingsSection("РАЗРЕШЕНИЯ") }
        item {
            SettingsGroup {
                SettingRow("Микрофон", "Нужен для голосового управления", "Разрешить", onRequestMic)
                DividerLine()
                SettingRow("Управление телефоном", "Системные функции Android", "›") { onInfo("Разрешения") }
            }
        }
        item { SettingsSection("О ПРИЛОЖЕНИИ") }
        item {
            SettingsGroup {
                SettingRow("БАЗ", "Личный голосовой ассистент · 0.1.0", "›") { onInfo("О приложении") }
                DividerLine()
                SettingRow("Режим разработчика", "Модели, диагностика и инструменты", "Открыть", onDeveloper)
            }
        }
    }
}

@Composable
private fun SettingsSection(title: String) {
    Text(title, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.1.sp, modifier = Modifier.padding(start = 5.dp, top = 20.dp, bottom = 8.dp))
}

@Composable
private fun SettingsGroup(content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface,
        shape = BazCardShape,
        shadowElevation = 1.dp
    ) {
        Column(content = content, modifier = Modifier.padding(horizontal = 15.dp))
    }
}

@Composable
private fun DividerLine() {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.7.dp)
}

@Composable
private fun SettingRow(title: String, subtitle: String, trailing: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 62.dp).clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(trailing, color = MaterialTheme.colorScheme.primary, fontSize = 13.sp)
    }
}

@Composable
private fun SettingToggleRow(title: String, subtitle: String, checked: Boolean, onChecked: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 62.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChecked)
    }
}

@Composable
private fun OnboardingScreen(
    cloudAllowed: Boolean,
    onCloudAllowed: (Boolean) -> Unit,
    onRequestMic: () -> Unit,
    reduceMotion: Boolean,
    onFinish: () -> Unit
) {
    var step by rememberSaveable { mutableIntStateOf(0) }
    val titles = listOf("Привет, я БАЗ", "Давай подключим голос", "Облачный ИИ — по желанию")
    val descriptions = listOf(
        "Твой личный помощник. Выполняй команды и задавай вопросы обычным голосом.",
        "Для распознавания речи нужен микрофон. Звук обрабатывается на устройстве и не сохраняется в аудиофайл.",
        "Облачный ИИ может отвечать на вопросы. В сеть отправляется только текст и только после твоего согласия."
    )
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 28.dp, vertical = 34.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        BazOrb(state = OrbState.IDLE, modifier = Modifier.size(190.dp), reduceMotion = reduceMotion)
        Spacer(Modifier.height(36.dp))
        Text(titles[step], style = MaterialTheme.typography.headlineMedium, lineHeight = 36.sp)
        Spacer(Modifier.height(12.dp))
        Text(descriptions[step], color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 15.sp, lineHeight = 23.sp)
        if (step == 1) {
            Spacer(Modifier.height(22.dp))
            OutlinedButton(onClick = onRequestMic, shape = CircleShape, modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp)) {
                Text("Разрешить микрофон")
            }
        }
        if (step == 2) {
            Spacer(Modifier.height(20.dp))
            Surface(color = MaterialTheme.colorScheme.surface, shape = BazCardShape) {
                SettingToggleRow("Разрешить облачные ответы", "Можно изменить в настройках в любой момент", cloudAllowed, onCloudAllowed)
            }
        }
        Spacer(Modifier.height(34.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            repeat(3) { index ->
                Box(
                    Modifier.width(if (index == step) 24.dp else 7.dp).height(7.dp)
                        .clip(CircleShape).background(if (index == step) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant)
                )
            }
        }
        Spacer(Modifier.height(28.dp))
        Button(
            onClick = { if (step < 2) step++ else onFinish() },
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
            shape = CircleShape
        ) {
            Text(if (step == 2) "Начать работу" else "Продолжить")
        }
        if (step == 2) {
            TextButton(onClick = onFinish) { Text("Пропустить облачный ИИ") }
        }
        if (step > 0) TextButton(onClick = { step-- }) { Text("Назад") }
    }
}

private fun settingDescription(title: String): String = when (title) {
    "Голос" -> "БАЗ использует системный движок озвучивания Android. Дополнительные параметры голоса можно настроить в системных настройках."
    "Распознавание" -> "Распознавание выполняется локальной моделью GigaAM-v4. Для работы модели её файлы должны быть установлены в режиме разработчика."
    "Приватность" -> "Аудио не записывается в файлы и не отправляется в облако. Облачный запрос может содержать только распознанный текст после явного согласия."
    "Разрешения" -> "БАЗ запрашивает доступ к микрофону только для голосового управления. Другие системные действия могут потребовать отдельного разрешения Android."
    "О приложении" -> "БАЗ — личный голосовой ассистент на русском языке. Версия 0.1.0."
    "Очистить контекст" -> "Очистка контекста доступна в голосовом диалоге. Это действие пока не подключено в этом разделе."
    else -> title
}
