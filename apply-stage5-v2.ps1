$ErrorActionPreference = 'Stop'

function Replace-ExactlyOnce {
    param(
        [Parameter(Mandatory=$true)][string]$Text,
        [Parameter(Mandatory=$true)][string]$Old,
        [Parameter(Mandatory=$true)][string]$New,
        [Parameter(Mandatory=$true)][string]$Label
    )
    $count = ([regex]::Matches($Text, [regex]::Escape($Old))).Count
    if ($count -ne 1) {
        throw "Безопасная установка Stage 5 остановлена: участок '$Label' найден $count раз вместо одного. Файлы проекта не изменены."
    }
    return $Text.Replace($Old, $New)
}

function Write-Utf8NoBom {
    param([string]$Path, [string]$Content)
    $encoding = [System.Text.UTF8Encoding]::new($false)
    [System.IO.File]::WriteAllText($Path, $Content, $encoding)
}

$root = (Get-Location).Path
$voicePath = Join-Path $root 'app\src\main\java\com\bazassistant\app\VoiceLoopActivity.kt'
$manifestPath = Join-Path $root 'app\src\main\AndroidManifest.xml'
$stringsPath = Join-Path $root 'app\src\main\res\values\strings.xml'
$mainPath = Join-Path $root 'app\src\main\java\com\bazassistant\app\MainActivity.kt'
$gitignorePath = Join-Path $root '.gitignore'

foreach ($path in @($voicePath, $manifestPath, $stringsPath, $mainPath, $gitignorePath)) {
    if (-not (Test-Path -LiteralPath $path -PathType Leaf)) {
        throw "Не найден обязательный файл: $path. Запусти скрипт из корня BAZ_AI_Starter."
    }
}

$voice = [System.IO.File]::ReadAllText($voicePath).Replace("`r`n", "`n")
$manifest = [System.IO.File]::ReadAllText($manifestPath).Replace("`r`n", "`n")
$strings = [System.IO.File]::ReadAllText($stringsPath).Replace("`r`n", "`n")
$main = [System.IO.File]::ReadAllText($mainPath).Replace("`r`n", "`n")
$gitignore = [System.IO.File]::ReadAllText($gitignorePath).Replace("`r`n", "`n")

if ($voice.Contains('BAZ_STAGE5_COMMAND_ENGINE')) {
    throw 'Stage 5 уже установлен (найден маркер BAZ_STAGE5_COMMAND_ENGINE). Повторная установка отменена.'
}

# Validate all edit anchors before writing anything.
$expectedDescription = @'
                "GigaAM-v4 распознает её офлайн, а BAZ покажет локальную интерпретацию. Команды пока только " +
                "определяются — фактическое выполнение будет на Stage 5.",
'@
$checks = @(
    @{ Text = $voice; Expected = 'import java.util.concurrent.Executors'; Label = 'VoiceLoop imports' },
    @{ Text = $voice; Expected = 'private var pendingStartAfterPermission = false'; Label = 'VoiceLoop fields' },
    @{ Text = $voice; Expected = '        title = "BAZ · Голосовой цикл"'; Label = 'VoiceLoop onCreate' },
    @{ Text = $voice; Expected = '        root.addView(listenButton, topParams(12))'; Label = 'VoiceLoop listen button' },
    @{ Text = $voice; Expected = '            val interpretation = LocalCommandInterpreter.interpret(result)'; Label = 'Stage 4 interpreter call' },
    @{ Text = $voice; Expected = '                interpretationText.text = interpretation'; Label = 'VoiceLoop interpretation UI' },
    @{ Text = $manifest; Expected = '<manifest xmlns:android="http://schemas.android.com/apk/res/android">'; Label = 'Manifest root' },
    @{ Text = $manifest; Expected = '    <uses-permission android:name="android.permission.RECORD_AUDIO" />'; Label = 'Manifest permissions' },
    @{ Text = $strings; Expected = '<string name="app_name">BAZ AI — Stage 1</string>'; Label = 'Application label' },
    @{ Text = $main; Expected = 'ГОЛОСОВОЙ РЕЖИМ · STAGE 4'; Label = 'Main screen Voice Loop button' },
    @{ Text = $main; Expected = 'Этап 1 · Проверка фоновой работы Xiaomi'; Label = 'Main screen heading' },
    @{ Text = $main; Expected = 'Этот прототип проверяет, остаётся ли микрофонный сервис активным при выключенном экране.'; Label = 'Main screen introduction' },
    @{ Text = $voice; Expected = '        title = "BAZ · Голосовой цикл"'; Label = 'VoiceLoop title' },
    @{ Text = $voice; Expected = 'root.addView(makeText("BAZ · STAGE 4", 13f, 0xFF3769B4.toInt(), true))'; Label = 'VoiceLoop stage label' },
    @{ Text = $voice; Expected = 'statusText.text = "Готово · VAD 450 мс · GigaAM-v4\n" +'; Label = 'VoiceLoop status' },
    @{ Text = $voice; Expected = '        worker.shutdown()'; Label = 'VoiceLoop cleanup' },
    @{ Text = $voice; Expected = "`nprivate object LocalCommandInterpreter {"; Label = 'Legacy interpreter' },
    @{ Text = $voice; Expected = $expectedDescription; Label = 'VoiceLoop description' }
)
foreach ($check in $checks) {
    $count = ([regex]::Matches($check.Text, [regex]::Escape($check.Expected))).Count
    if ($count -ne 1) {
        throw "Безопасная установка Stage 5 остановлена: участок '$($check.Label)' найден $count раз вместо одного. Исходные файлы не изменены."
    }
}

$commandDir = Join-Path $root 'app\src\main\java\com\bazassistant\app\commands'
$ttsDir = Join-Path $root 'app\src\main\java\com\bazassistant\app\voice\synthesis'
$commandFile = Join-Path $commandDir 'LocalCommandEngine.kt'
$ttsFile = Join-Path $ttsDir 'AndroidSpeechOutput.kt'
if ((Test-Path -LiteralPath $commandFile) -or (Test-Path -LiteralPath $ttsFile)) {
    throw 'Файлы Stage 5 уже существуют. Установка остановлена, чтобы ничего не перезаписать.'
}

$commandSource = @'
package com.bazassistant.app.commands

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.provider.AlarmClock
import java.text.Normalizer
import java.util.Locale

data class CommandOutcome(
    val handled: Boolean,
    val displayText: String,
    val speechText: String
)

/**
 * BAZ_STAGE5_COMMAND_ENGINE
 * Offline allowlisted Android command execution. No network access is used.
 */
class LocalCommandEngine(context: Context) {
    private val appContext = context.applicationContext

    fun execute(rawText: String): CommandOutcome {
        val text = normalize(rawText)
        if (text.isBlank()) {
            return outcome(false, "Не расслышал команду. Повтори, пожалуйста.",
                "Не расслышал команду. Повтори, пожалуйста.")
        }

        if (text.contains("таймер")) {
            val seconds = parseTimerSeconds(text)
                ?: return outcome(true,
                    "Услышал команду таймера. Скажи, например: «поставь таймер на 10 минут».",
                    "На сколько поставить таймер? Например, на десять минут.")
            if (seconds !in 1L..86_400L) {
                return outcome(true,
                    "Для этой команды поддерживается таймер от 1 секунды до 24 часов.",
                    "Пока я могу поставить таймер максимум на 24 часа.")
            }
            return setTimer(seconds)
        }

        if (isQuieter(text)) return adjustVolume(lower = true)
        if (isLouder(text)) return adjustVolume(lower = false)

        val app = requestedApp(text)
        if (app != null) return launchApp(app.first, app.second)

        if (text.contains("как дела") || text.contains("как ты")) {
            return outcome(true, "BAZ понял вопрос «как дела».", "Отлично! Я на связи и готов работать.")
        }
        if (text.contains("что ты умеешь") || text.contains("какие команды")) {
            return outcome(true,
                "Сейчас доступны таймер, громкость, запуск Telegram, YouTube и SoundCloud, а также короткий диалог.",
                "Сейчас я умею ставить таймер, менять громкость, открывать Telegram, YouTube и SoundCloud, а также отвечать на простые приветствия.")
        }
        if (text == "привет" || text.startsWith("привет ") ||
            text.startsWith("здравствуй") || text.startsWith("доброе утро") ||
            text.startsWith("добрый день") || text.startsWith("добрый вечер")) {
            return outcome(true, "BAZ понял приветствие.", "Привет! Я БАЗ. Готов помочь.")
        }

        return outcome(false,
            "Пока не умею выполнять эту команду. Попробуй: «открой Telegram», «поставь таймер на 10 минут» или «сделай тише».",
            "Пока не умею выполнять эту команду. Попробуй открыть Telegram, поставить таймер или изменить громкость.")
    }

    private fun setTimer(seconds: Long): CommandOutcome {
        return try {
            val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
                putExtra(AlarmClock.EXTRA_LENGTH, seconds.toInt())
                putExtra(AlarmClock.EXTRA_MESSAGE, "BAZ")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            appContext.startActivity(intent)
            val durationText = formatDuration(seconds)
            outcome(true, "Открываю системный таймер на $durationText.", "Открываю таймер на $durationText.")
        } catch (_: Exception) {
            outcome(false, "Не удалось открыть системный таймер. Проверь приложение Часы.",
                "Не удалось открыть системный таймер. Проверь приложение Часы.")
        }
    }

    private fun adjustVolume(lower: Boolean): CommandOutcome {
        return try {
            val audio = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val direction = if (lower) AudioManager.ADJUST_LOWER else AudioManager.ADJUST_RAISE
            audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI)
            if (lower) {
                outcome(true, "Уменьшаю громкость музыки на одно деление.", "Сделал тише.")
            } else {
                outcome(true, "Увеличиваю громкость музыки на одно деление.", "Сделал громче.")
            }
        } catch (_: Exception) {
            outcome(false, "Не удалось изменить громкость.", "Не получилось изменить громкость.")
        }
    }

    private fun launchApp(label: String, packageName: String): CommandOutcome {
        return try {
            val launchIntent = appContext.packageManager.getLaunchIntentForPackage(packageName)
                ?: return outcome(false, "$label не найдено. Проверь, установлено ли приложение.",
                    "$label не установлено или недоступно.")
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            appContext.startActivity(launchIntent)
            outcome(true, "Открываю $label.", "Открываю $label.")
        } catch (_: Exception) {
            outcome(false, "Не удалось открыть $label.", "Не удалось открыть $label.")
        }
    }

    private fun requestedApp(text: String): Pair<String, String>? {
        val hasOpenVerb = listOf("открой", "запусти", "включи", "покажи").any { text.contains(it) }
        if (!hasOpenVerb) return null
        return when {
            text.contains("telegram") || text.contains("телеграм") ->
                "Telegram" to "org.telegram.messenger"
            text.contains("soundcloud") || text.contains("саундклауд") || text.contains("саунд клауд") ->
                "SoundCloud" to "com.soundcloud.android"
            text.contains("youtube") || text.contains("ютуб") ->
                "YouTube" to "com.google.android.youtube"
            else -> null
        }
    }

    private fun isQuieter(text: String): Boolean =
        text.contains("потише") || text.contains("сделай тише") ||
            text.contains("уменьши громкость") || text.contains("убавь звук") ||
            text == "тише" || text.startsWith("звук потише")

    private fun isLouder(text: String): Boolean =
        text.contains("погромче") || text.contains("сделай громче") ||
            text.contains("увеличь громкость") || text.contains("прибавь звук") ||
            text == "громче" || text.startsWith("звук погромче")

    private fun normalize(raw: String): String {
        var value = Normalizer.normalize(raw, Normalizer.Form.NFKC)
            .lowercase(Locale.ROOT)
            .replace('ё', 'е')
            .replace(Regex("[^\\p{L}\\p{N}\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        value = value.replace(Regex("\\bэй\\s+(?:баз|бас)\\b"), " ")
            .replace(Regex("\\b(?:баз|бас)\\b"), " ")
            .replace(Regex("\\bтелеграмм?\\b"), "telegram")
            .replace(Regex("\\bсаунд\\s*клауд\\b"), "soundcloud")
            .replace(Regex("\\bсаундклауд\\b"), "soundcloud")
            .replace(Regex("\\bсаунклауд\\b"), "soundcloud")
            .replace(Regex("\\bютуб\\b"), "youtube")
            .replace(Regex("\\s+"), " ")
            .trim()
        return value
    }

    private fun parseTimerSeconds(text: String): Long? {
        val unitMatch = Regex("(секунд(?:а|ы|у)?|минут(?:а|ы|у)?|час(?:а|ов)?)").find(text)
            ?: return null
        val beforeUnit = text.substring(0, unitMatch.range.first)
        val digit = Regex("(\\d+)\\s*$").find(beforeUnit)
        val amount = if (digit != null) {
            digit.groupValues[1].toLongOrNull()
        } else {
            val words = beforeUnit.split(Regex("\\s+")).takeLast(4)
            parseSpokenNumber(words)
        } ?: return null

        val factor = when {
            unitMatch.value.startsWith("мин") -> 60L
            unitMatch.value.startsWith("час") -> 3_600L
            else -> 1L
        }
        return try { Math.multiplyExact(amount, factor) } catch (_: ArithmeticException) { null }
    }

    private fun parseSpokenNumber(words: List<String>): Long? {
        var total = 0L
        var current = 0L
        var found = false
        for (word in words) {
            val number = numberWords[word] ?: continue
            found = true
            if (number >= 100) {
                current = (if (current == 0L) 1L else current) * number
                total += current
                current = 0L
            } else {
                current += number
            }
        }
        return if (found) total + current else null
    }

    private fun formatDuration(seconds: Long): String = when {
        seconds % 3_600L == 0L -> "${seconds / 3_600L} ч."
        seconds % 60L == 0L -> "${seconds / 60L} мин."
        else -> "$seconds сек."
    }

    private fun outcome(handled: Boolean, display: String, speech: String) =
        CommandOutcome(handled, display, speech)

    private val numberWords = mapOf(
        "ноль" to 0L, "один" to 1L, "одна" to 1L, "одно" to 1L, "одну" to 1L,
        "два" to 2L, "две" to 2L, "три" to 3L, "четыре" to 4L, "пять" to 5L,
        "шесть" to 6L, "семь" to 7L, "восемь" to 8L, "девять" to 9L,
        "десять" to 10L, "одиннадцать" to 11L, "двенадцать" to 12L,
        "тринадцать" to 13L, "четырнадцать" to 14L, "пятнадцать" to 15L,
        "шестнадцать" to 16L, "семнадцать" to 17L, "восемнадцать" to 18L,
        "девятнадцать" to 19L, "двадцать" to 20L, "тридцать" to 30L,
        "сорок" to 40L, "пятьдесят" to 50L, "шестьдесят" to 60L,
        "семьдесят" to 70L, "восемьдесят" to 80L, "девяносто" to 90L,
        "сто" to 100L, "двести" to 200L, "триста" to 300L, "четыреста" to 400L,
        "пятьсот" to 500L, "шестьсот" to 600L, "семьсот" to 700L,
        "восемьсот" to 800L, "девятьсот" to 900L
    )
}
'@

$ttsSource = @'
package com.bazassistant.app.voice.synthesis

import android.content.Context
import android.speech.tts.TextToSpeech
import java.util.Locale

/** Offline Android TTS adapter. RHVoice is preferred when installed; device TTS is fallback. */
class AndroidSpeechOutput(context: Context) {
    private val appContext = context.applicationContext

    @Volatile private var ready = false
    @Volatile private var pendingText: String? = null
    @Volatile
    var engineLabel: String = "TTS загружается"
        private set

    private var engine: TextToSpeech? = null
    private var rhVoiceChecked = false
    private var fallbackStarted = false
    private var utteranceCounter = 0

    init { initialize(engineName = null) }

    @Synchronized
    fun speak(text: String): Boolean {
        if (text.isBlank()) return false
        if (!ready) {
            pendingText = text
            return false
        }
        return speakNow(text)
    }

    @Synchronized
    fun stop() {
        pendingText = null
        engine?.stop()
    }

    @Synchronized
    fun shutdown() {
        ready = false
        pendingText = null
        engine?.stop()
        engine?.shutdown()
        engine = null
    }

    fun isReady(): Boolean = ready

    private fun initialize(engineName: String?) {
        try {
            var candidate: TextToSpeech? = null
            val listener = TextToSpeech.OnInitListener { status ->
                val active = candidate ?: return@OnInitListener
                if (engine !== active) return@OnInitListener
                if (status != TextToSpeech.SUCCESS) {
                    if (engineName != null) switchToSystemFallback(active)
                    else engineLabel = "TTS недоступен"
                    return@OnInitListener
                }

                var languageResult = active.setLanguage(Locale("ru", "RU"))
                if (languageResult == TextToSpeech.LANG_MISSING_DATA ||
                    languageResult == TextToSpeech.LANG_NOT_SUPPORTED) {
                    languageResult = active.setLanguage(Locale("ru"))
                }
                if (languageResult < TextToSpeech.LANG_AVAILABLE) {
                    if (engineName != null) switchToSystemFallback(active)
                    else engineLabel = "Нет русского голоса"
                    return@OnInitListener
                }

                if (engineName == null && !rhVoiceChecked) {
                    rhVoiceChecked = true
                    val rhVoice = active.engines.firstOrNull {
                        it.name.contains("rhvoice", ignoreCase = true) ||
                            it.label.contains("rhvoice", ignoreCase = true)
                    }
                    if (rhVoice != null && active.defaultEngine != rhVoice.name) {
                        active.stop()
                        active.shutdown()
                        initialize(rhVoice.name)
                        return@OnInitListener
                    }
                    engineLabel = if (rhVoice != null) "RHVoice" else "Системный TTS"
                } else {
                    engineLabel = if (engineName != null) "RHVoice" else "Системный TTS"
                }

                ready = true
                val queued = pendingText
                pendingText = null
                if (!queued.isNullOrBlank()) speakNow(queued)
            }

            val created = if (engineName == null) {
                TextToSpeech(appContext, listener)
            } else {
                TextToSpeech(appContext, listener, engineName)
            }
            candidate = created
            engine = created
        } catch (_: Exception) {
            ready = false
            engineLabel = "Ошибка TTS"
        }
    }

    @Synchronized
    private fun switchToSystemFallback(failedEngine: TextToSpeech) {
        if (fallbackStarted) {
            ready = false
            engineLabel = "TTS недоступен"
            return
        }
        fallbackStarted = true
        ready = false
        failedEngine.shutdown()
        engine = null
        initialize(engineName = null)
    }

    @Synchronized
    private fun speakNow(text: String): Boolean {
        val current = engine ?: return false
        if (!ready) {
            pendingText = text
            return false
        }
        utteranceCounter += 1
        return current.speak(text, TextToSpeech.QUEUE_FLUSH, null, "BAZ-$utteranceCounter") == TextToSpeech.SUCCESS
    }
}
'@

# Patch VoiceLoopActivity while preserving its existing Stage 1-4 capture and ASR pipeline.
$newImports = @'
import java.util.concurrent.Executors
import com.bazassistant.app.commands.LocalCommandEngine
import com.bazassistant.app.voice.synthesis.AndroidSpeechOutput
'@
$voice = Replace-ExactlyOnce $voice 'import java.util.concurrent.Executors' $newImports 'VoiceLoop imports'

$newFields = @'
    private var pendingStartAfterPermission = false
    private lateinit var commandEngine: LocalCommandEngine // BAZ_STAGE5_COMMAND_ENGINE
    private lateinit var speechOutput: AndroidSpeechOutput
    private var lastSpeechText: String = ""
'@
$voice = Replace-ExactlyOnce $voice '    private var pendingStartAfterPermission = false' $newFields 'VoiceLoop Stage 5 fields'

$newOnCreate = @'
        commandEngine = LocalCommandEngine(this)
        speechOutput = AndroidSpeechOutput(this)
        title = "BAZ · Stage 5"
'@
$voice = Replace-ExactlyOnce $voice '        title = "BAZ · Голосовой цикл"' $newOnCreate 'VoiceLoop initialization'
$voice = Replace-ExactlyOnce $voice 'root.addView(makeText("BAZ · STAGE 4", 13f, 0xFF3769B4.toInt(), true))' 'root.addView(makeText("BAZ · STAGE 5", 13f, 0xFF3769B4.toInt(), true))' 'VoiceLoop stage label'

$oldDescription = @'
                "GigaAM-v4 распознает её офлайн, а BAZ покажет локальную интерпретацию. Команды пока только " +
                "определяются — фактическое выполнение будет на Stage 5.",
'@
$newDescription = @'
                "GigaAM-v4 распознает её офлайн, Local Command Engine выполнит разрешённую команду, " +
                "а BAZ ответит голосом. Аудио остаётся в RAM, сеть не используется.",
'@
$voice = Replace-ExactlyOnce $voice $oldDescription $newDescription 'VoiceLoop description'


$newReplayButton = @'
        root.addView(listenButton, topParams(12))
        root.addView(makeButton("ПОВТОРИТЬ ОТВЕТ") {
            if (lastSpeechText.isNotBlank()) speechOutput.speak(lastSpeechText)
        }, topParams(8))
'@
$voice = Replace-ExactlyOnce $voice '        root.addView(listenButton, topParams(12))' $newReplayButton 'VoiceLoop replay button'

$newStartListening = @'
        speechOutput.stop()
        isListening = true
'@
$voice = Replace-ExactlyOnce $voice '        isListening = true' $newStartListening 'VoiceLoop stop speech before recording'

$newCommandCall = @'
            val commandOutcome = commandEngine.execute(result)
            val interpretation = commandOutcome.displayText
'@
$voice = Replace-ExactlyOnce $voice '            val interpretation = LocalCommandInterpreter.interpret(result)' $newCommandCall 'VoiceLoop command execution'

$newSpeechUi = @'
                interpretationText.text = interpretation
                lastSpeechText = commandOutcome.speechText
                speechOutput.speak(commandOutcome.speechText)
'@
$voice = Replace-ExactlyOnce $voice '                interpretationText.text = interpretation' $newSpeechUi 'VoiceLoop speech response'
$voice = Replace-ExactlyOnce $voice 'statusText.text = "Готово · VAD 450 мс · GigaAM-v4\n" +' 'statusText.text = "Готово · Stage 5 · ${speechOutput.engineLabel}\n" +' 'VoiceLoop status'

$newCleanup = @'
        worker.shutdown()
        speechOutput.shutdown()
        super.onDestroy()
'@
$newCleanupBody = $newCleanup.Substring(0, $newCleanup.IndexOf('        super.onDestroy()'))
$voice = Replace-ExactlyOnce $voice '        worker.shutdown()' $newCleanupBody 'VoiceLoop TTS cleanup'
$legacyMarker = "`nprivate object LocalCommandInterpreter {"
$legacyIndex = $voice.IndexOf($legacyMarker, [System.StringComparison]::Ordinal)
if ($legacyIndex -lt 0) {
    throw 'Не удалось найти старый LocalCommandInterpreter для безопасной замены. Резервная копия сохранена; изменения не записаны.'
}
$voice = $voice.Substring(0, $legacyIndex).TrimEnd() + "`n"

# Add explicit Android package visibility and the audio settings permission.
$newQueries = @'
<manifest xmlns:android="http://schemas.android.com/apk/res/android">

    <queries>
        <package android:name="org.telegram.messenger" />
        <package android:name="com.soundcloud.android" />
        <package android:name="com.google.android.youtube" />
        <intent>
            <action android:name="android.intent.action.TTS_SERVICE" />
        </intent>
    </queries>
'@
$manifest = Replace-ExactlyOnce $manifest '<manifest xmlns:android="http://schemas.android.com/apk/res/android">' $newQueries 'Manifest package visibility'
$newAudioPermission = @'
    <uses-permission android:name="android.permission.RECORD_AUDIO" />
    <uses-permission android:name="android.permission.MODIFY_AUDIO_SETTINGS" />
'@
$manifest = Replace-ExactlyOnce $manifest '    <uses-permission android:name="android.permission.RECORD_AUDIO" />' $newAudioPermission 'Manifest audio permission'

$strings = Replace-ExactlyOnce $strings '<string name="app_name">BAZ AI — Stage 1</string>' '<string name="app_name">BAZ AI — Stage 5</string>' 'Application label'
$main = Replace-ExactlyOnce $main 'ГОЛОСОВОЙ РЕЖИМ · STAGE 4' 'ГОЛОСОВОЙ РЕЖИМ · STAGE 5' 'Main screen Voice Loop button'
$main = Replace-ExactlyOnce $main 'Этап 1 · Проверка фоновой работы Xiaomi' 'Этап 5 · Локальные команды и голосовой ответ' 'Main screen heading'
$oldMainIntro = @'
            "Этот прототип проверяет, остаётся ли микрофонный сервис активным при выключенном экране. " +
                "Аудио анализируется только в оперативной памяти: файлы с голосом не создаются и данные никуда не отправляются.",
'@
$newMainIntro = @'
            "BAZ распознаёт команды локально и выполняет только разрешённые действия. " +
                "Голосовой цикл Stage 5 работает офлайн; диагностический тест микрофона сохранён ниже.",
'@
$main = Replace-ExactlyOnce $main $oldMainIntro $newMainIntro 'Main screen introduction'
if (-not [regex]::IsMatch($gitignore, '(?m)^\.stage5-backup/$')) {
    $gitignore = $gitignore.TrimEnd() + "`n.stage5-backup/`n"
}

# Only now, after every anchor and transformation passed in memory, create backups and output folders.
$backupDir = Join-Path $root ('.stage5-backup\' + (Get-Date -Format 'yyyyMMdd-HHmmss'))
New-Item -ItemType Directory -Path $backupDir -Force | Out-Null
foreach ($path in @($voicePath, $manifestPath, $stringsPath, $mainPath, $gitignorePath)) {
    Copy-Item -LiteralPath $path -Destination $backupDir
}
New-Item -ItemType Directory -Path $commandDir -Force | Out-Null
New-Item -ItemType Directory -Path $ttsDir -Force | Out-Null

# Write modified files only after all transformations have succeeded in memory.
Write-Utf8NoBom $commandFile $commandSource
Write-Utf8NoBom $ttsFile $ttsSource
Write-Utf8NoBom $voicePath $voice
Write-Utf8NoBom $manifestPath $manifest
Write-Utf8NoBom $stringsPath $strings
Write-Utf8NoBom $mainPath $main
Write-Utf8NoBom $gitignorePath $gitignore

Write-Host ''
Write-Host 'Stage 5 установлен.' -ForegroundColor Green
Write-Host "Резервные копии: $backupDir"
Write-Host 'Добавлены: LocalCommandEngine.kt, AndroidSpeechOutput.kt'
Write-Host 'Подключены: таймер, громкость, запуск Telegram/YouTube/SoundCloud, локальные приветствия и голосовой ответ.'
Write-Host 'TTS: RHVoice при наличии; иначе системный Android TTS. Сетевые запросы не добавлены.'
Write-Host ''
Write-Host 'Следующая команда для проверки сборки:' -ForegroundColor Cyan
Write-Host '.\gradlew.bat assembleDebug'
