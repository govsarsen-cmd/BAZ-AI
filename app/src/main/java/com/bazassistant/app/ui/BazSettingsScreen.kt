package com.bazassistant.app.ui

import android.Manifest
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bazassistant.app.ai.AiCredentialStore
import com.bazassistant.app.ai.AiPrivacy
import com.bazassistant.app.ai.AiPersona
import com.bazassistant.app.ai.AiPersonaSettings
import com.bazassistant.app.ai.AiProviderSettings
import com.bazassistant.app.ai.OpenRouterQuota
import com.bazassistant.app.voice.synthesis.AndroidSpeechOutput

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BazSettingsScreen(
    style: BazStyle,
    onStyle: (BazStyle) -> Unit,
    darkMode: Boolean,
    onDarkMode: (Boolean) -> Unit,
    reduceMotion: Boolean,
    onReduceMotion: (Boolean) -> Unit,
    cloudAllowed: Boolean,
    onCloudAllowed: (Boolean) -> Unit,
    micGranted: Boolean,
    notificationsGranted: Boolean,
    onRequestMic: () -> Unit,
    onRequestNotifications: () -> Unit,
    onSpeechRateChanged: (Float) -> Unit,
    onSpeechEngineChanged: (String?) -> Unit,
    onTestVoice: () -> Unit,
    onClearHistory: () -> Unit,
    onDeveloper: () -> Unit,
    onAiSettings: () -> Unit,
    onAboutLicenses: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val versionName = remember(context) { runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "неизвестна" }
    val speech = remember { AndroidSpeechOutput(context.applicationContext) }
    var ttsReady by remember { mutableStateOf(speech.isReady()) }
    var engines by remember { mutableStateOf(speech.availableEngines()) }
    var selectedEngine by remember { mutableStateOf(speech.selectedEngine()) }
    var rate by remember { mutableFloatStateOf(speech.speechRate()) }
    var engineMenu by remember { mutableStateOf(false) }
    var showClearDialog by remember { mutableStateOf(false) }
    var providerRefresh by remember { mutableIntStateOf(0) }
    DisposableEffect(context) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> providerRefresh++ }
        val providerPrefs = context.getSharedPreferences("baz_ai_provider_settings", Context.MODE_PRIVATE)
        val credentialPrefs = context.getSharedPreferences("baz_ai_provider_credentials", Context.MODE_PRIVATE)
        providerPrefs.registerOnSharedPreferenceChangeListener(listener)
        credentialPrefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose {
            providerPrefs.unregisterOnSharedPreferenceChangeListener(listener)
            credentialPrefs.unregisterOnSharedPreferenceChangeListener(listener)
        }
    }
    val selection = remember(context, providerRefresh) { AiProviderSettings.selection(context) }
    val credentialsSaved = remember(selection.provider, providerRefresh) {
        runCatching { AiCredentialStore(context).read(selection.provider) != null }.getOrDefault(false)
    }

    DisposableEffect(speech) {
        speech.onReadyChanged = {
            ttsReady = speech.isReady()
            engines = speech.availableEngines()
            selectedEngine = speech.selectedEngine()
            rate = speech.speechRate()
        }
        ttsReady = speech.isReady()
        engines = speech.availableEngines()
        onDispose {
            speech.onReadyChanged = null
            speech.shutdown()
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack, modifier = Modifier.heightIn(min = 48.dp)) { Text("‹ Назад") }
            Text("Настройки", style = MaterialTheme.typography.headlineMedium)
        }

        SettingsHeading("ГОЛОС")
        SettingsPanel {
            Text("Движок озвучивания", fontWeight = FontWeight.SemiBold)
            Box {
                OutlinedButton(onClick = { engineMenu = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(
                        if (selectedEngine == null) "Авто · RuVoice → RHVoice → системный"
                        else engines.firstOrNull { it.first == selectedEngine }?.second ?: selectedEngine.orEmpty()
                    )
                }
                DropdownMenu(expanded = engineMenu, onDismissRequest = { engineMenu = false }) {
                    DropdownMenuItem(
                        text = { Text("Авто · RuVoice → RHVoice → системный") },
                        onClick = { selectedEngine = null; ttsReady = false; speech.selectEngine(null); onSpeechEngineChanged(null); engineMenu = false }
                    )
                    engines.forEach { (name, label) ->
                        DropdownMenuItem(
                            text = { Text(label) },
                            onClick = { selectedEngine = name; ttsReady = false; speech.selectEngine(name); onSpeechEngineChanged(name); engineMenu = false }
                        )
                    }
                }
            }
            Text(if (ttsReady) "Активно: ${speech.engineLabel}" else "Инициализация голосового движка…", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Скорость речи", modifier = Modifier.weight(1f), fontWeight = FontWeight.Medium)
                Text(String.format(java.util.Locale.US, "%.1f×", rate), color = MaterialTheme.colorScheme.primary)
            }
            Slider(value = rate, onValueChange = { rate = it; speech.setSpeechRate(it); onSpeechRateChanged(it) }, valueRange = 0.5f..2.5f)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("0.5×", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("2.5×", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Button(onClick = onTestVoice, enabled = ttsReady, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text("Проверить голос")
            }
        }

        SettingsHeading("СТИЛЬ ОБЩЕНИЯ БАЗ")
        SettingsPanel {
            var persona by remember { mutableStateOf(AiPersonaSettings.selected(context)) }
            var personaMenu by remember { mutableStateOf(false) }
            Text("Как БАЗ будет общаться", fontWeight = FontWeight.SemiBold)
            Box {
                OutlinedButton(
                    onClick = { personaMenu = true },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                ) {
                    Text(AiPersonaSettings.label(persona), modifier = Modifier.weight(1f))
                    Text("⌄")
                }
                DropdownMenu(expanded = personaMenu, onDismissRequest = { personaMenu = false }) {
                    AiPersona.values().forEach { option ->
                        DropdownMenuItem(
                            text = {
                                Column {
                                    Text(AiPersonaSettings.label(option), fontWeight = FontWeight.Medium)
                                    Text(AiPersonaSettings.description(option), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            },
                            onClick = {
                                persona = option
                                AiPersonaSettings.setSelected(context, option)
                                personaMenu = false
                            }
                        )
                    }
                }
            }
            Text(
                "Стиль применяется к новым облачным ответам Gemini и другим подключённым ИИ. На локальные команды телефона он не влияет.",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        SettingsHeading("ОБЛАЧНЫЙ ИИ")
        SettingsPanel {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Облачные ответы", fontWeight = FontWeight.SemiBold)
                    Text("По умолчанию выключены", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                }
                Switch(checked = cloudAllowed, onCheckedChange = onCloudAllowed)
            }
            Text("При включении в облачный сервис может отправляться только распознанный текст. Аудио, записи микрофона и локальная история команд не отправляются. Согласие можно отозвать в любой момент.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            HorizontalDivider()
            Text("Провайдер: ${selection.provider.displayName}", fontWeight = FontWeight.Medium)
            Text(if (credentialsSaved) "Ключ сохранён в Android Keystore" else "Ключ не сохранён", color = if (credentialsSaved) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
            Text("Модель выбирается в настройках провайдера.", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
            Text("Лимиты: ${OpenRouterQuota.status(context)}", fontSize = 12.sp)
            OutlinedButton(onClick = onAiSettings, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Модель и ключи") }
        }

        SettingsHeading("ПРИВАТНОСТЬ")
        SettingsPanel {
            Text("Что отправляется", fontWeight = FontWeight.SemiBold)
            Text("Микрофонный звук обрабатывается локально. При отдельном согласии облаку передаётся только текст запроса. Чувствительные запросы блокируются проверкой AiPrivacy.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedButton(onClick = { showClearDialog = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Очистить историю разговора") }
        }

        SettingsHeading("ОФОРМЛЕНИЕ")
        SettingsPanel {
            Text("Стиль интерфейса", fontWeight = FontWeight.SemiBold)
            Column {
                listOf(BazStyle.AUTO to "Авто", BazStyle.CLEAN to "iOS-стиль", BazStyle.MATERIAL to "Material You").forEach { (value, label) ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { onStyle(value) }.padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = style == value, onClick = { onStyle(value) })
                        Text(label)
                    }
                }
            }
            HorizontalDivider()
            Text("Тема", fontWeight = FontWeight.SemiBold)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (darkMode) "Тёмная" else "Светлая", modifier = Modifier.weight(1f))
                Switch(checked = darkMode, onCheckedChange = onDarkMode)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Меньше анимаций", fontWeight = FontWeight.Medium)
                    Text("Уменьшает движение и переходы", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                }
                Switch(checked = reduceMotion, onCheckedChange = onReduceMotion)
            }
        }

        SettingsHeading("РАЗРЕШЕНИЯ")
        SettingsPanel {
            PermissionLine("Микрофон", if (micGranted) "Разрешён" else "Не разрешён", !micGranted, onRequestMic)
            HorizontalDivider()
            PermissionLine("Уведомления", if (notificationsGranted) "Разрешены" else "Не разрешены", Build.VERSION.SDK_INT >= 33 && !notificationsGranted, onRequestNotifications)
            HorizontalDivider()
            SettingAction(
                "Управление сторонними плеерами",
                "Нужно разрешить БАЗ доступ к уведомлениям, чтобы видеть активные медиасессии и управлять перемоткой.",
                "Настроить"
            ) {
                runCatching {
                    context.startActivity(android.content.Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }
            Text("На Xiaomi / POCO для надёжной работы в фоне проверь автозапуск БАЗ и отключи для приложения ограничения экономии батареи. Названия пунктов зависят от версии MIUI/HyperOS.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        SettingsHeading("О ПРИЛОЖЕНИИ")
        SettingsPanel {
            Text("БАЗ · версия $versionName", fontWeight = FontWeight.SemiBold)
            Text("GigaAM — MIT License", fontSize = 12.sp)
            Text("Silero VAD — CC BY-NC-SA 4.0", fontSize = 12.sp)
            Text("sherpa-onnx — Apache License 2.0", fontSize = 12.sp)
            TextButton(onClick = onAboutLicenses, modifier = Modifier.heightIn(min = 48.dp)) { Text("Лицензии и сведения") }
            HorizontalDivider()
            SettingAction("Режим разработчика", "Модели, диагностика и инструменты", "Открыть", onDeveloper)
        }
        Spacer(Modifier.height(24.dp))
    }

    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            title = { Text("Очистить историю?") },
            text = { Text("Будет очищен контекст текущего разговора с облачным ИИ.") },
            confirmButton = {
                TextButton(onClick = { onClearHistory(); showClearDialog = false }) { Text("Очистить") }
            },
            dismissButton = { TextButton(onClick = { showClearDialog = false }) { Text("Отмена") } }
        )
    }
}

@Composable
private fun SettingsHeading(value: String) {
    Text(value, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.1.sp, modifier = Modifier.padding(start = 5.dp, top = 14.dp, bottom = 3.dp))
}

@Composable
private fun SettingsPanel(content: @Composable ColumnScope.() -> Unit) {
    val clean = BazUiPrefs.style(LocalContext.current) == BazStyle.CLEAN
    if (clean) {
        Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surface, shape = MaterialTheme.shapes.large, tonalElevation = 1.dp) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
        }
    } else {
        Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

@Composable
private fun PermissionLine(title: String, status: String, showAction: Boolean, action: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Medium)
            Text(status, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (showAction) TextButton(onClick = action, modifier = Modifier.heightIn(min = 48.dp)) { Text("Разрешить") }
    }
}

@Composable
private fun SettingAction(title: String, subtitle: String, actionLabel: String, action: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Medium)
            Text(subtitle, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        TextButton(onClick = action, modifier = Modifier.heightIn(min = 48.dp)) { Text(actionLabel) }
    }
}
