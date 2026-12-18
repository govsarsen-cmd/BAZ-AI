$ErrorActionPreference = 'Stop'

function Replace-ExactlyOnce {
    param([string]$Text, [string]$Old, [string]$New, [string]$Label)
    $count = ([regex]::Matches($Text, [regex]::Escape($Old))).Count
    if ($count -ne 1) {
        throw "Stage 6 stopped: anchor '$Label' found $count times; expected exactly 1. No source files were written."
    }
    return $Text.Replace($Old, $New)
}

function Write-Utf8NoBom {
    param([string]$Path, [string]$Content)
    [System.IO.File]::WriteAllText($Path, $Content, [System.Text.UTF8Encoding]::new($false))
}

$root = (Get-Location).Path
$base = Join-Path $root 'app\src\main\java\com\bazassistant\app'
$voicePath = Join-Path $base 'VoiceLoopActivity.kt'
$ttsPath = Join-Path $base 'voice\synthesis\AndroidSpeechOutput.kt'
$manifestPath = Join-Path $root 'app\src\main\AndroidManifest.xml'
$gradlePath = Join-Path $root 'app\build.gradle.kts'

foreach ($path in @($voicePath, $ttsPath, $manifestPath, $gradlePath)) {
    if (-not (Test-Path -LiteralPath $path -PathType Leaf)) {
        throw "Required file not found: $path. Run this script from the BAZ_AI_Starter root."
    }
}

$voice = [System.IO.File]::ReadAllText($voicePath).Replace("`r`n", "`n")
$tts = [System.IO.File]::ReadAllText($ttsPath).Replace("`r`n", "`n")
$manifest = [System.IO.File]::ReadAllText($manifestPath).Replace("`r`n", "`n")
$gradle = [System.IO.File]::ReadAllText($gradlePath).Replace("`r`n", "`n")

if ($voice.Contains('BAZ_STAGE6_OPENROUTER')) {
    throw 'Stage 6 appears to be already installed. No files were changed.'
}

$aiDir = Join-Path $base 'ai'
$newFiles = @(
    (Join-Path $aiDir 'OpenRouterClient.kt'),
    (Join-Path $aiDir 'OpenRouterKeyStore.kt'),
    (Join-Path $aiDir 'OpenRouterQuota.kt'),
    (Join-Path $aiDir 'OpenRouterPrivacy.kt'),
    (Join-Path $aiDir 'AiSettingsActivity.kt')
)
foreach ($path in $newFiles) {
    if (Test-Path -LiteralPath $path) {
        throw "Refusing to overwrite an existing file: $path"
    }
}

# Validate every source anchor before changing any file.
$oldDispatch = @'
            val commandOutcome = commandEngine.execute(result)
            val interpretation = commandOutcome.displayText
            runOnUiThread {
                transcriptText.text = if (result.isBlank()) "(пустой результат)" else result
                interpretationText.text = interpretation
                lastSpeechText = commandOutcome.speechText
                speechOutput.speak(commandOutcome.speechText)
                statusText.text = "Готово · Stage 5 · ${speechOutput.engineLabel}\n" +
                    "Длина фразы: ${"%.2f".format(Locale.US, duration)} с\n" +
                    "Загрузка ASR: ${initMs} мс\n" +
                    "Распознавание: ${"%.0f".format(Locale.US, decodeMs)} мс\n" +
                    "RTF ASR: ${if (duration > 0) "%.3f".format(Locale.US, decodeMs / 1000.0 / duration) else "—"}\n" +
                    "Аудиофайл не создавался."
                listenButton.text = "НАЧАТЬ ГОВОРИТЬ"
                refreshFiles()
            }
'@
$oldReplayButton = @'
        root.addView(makeButton("ПОВТОРИТЬ ОТВЕТ") {
            if (lastSpeechText.isNotBlank()) speechOutput.speak(lastSpeechText)
        }, topParams(8))
'@
$oldTtsEngineDetection = @'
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
'@
$anchors = @(
    @{ Text = $voice; Expected = 'import com.bazassistant.app.voice.synthesis.AndroidSpeechOutput'; Label = 'VoiceLoop imports' },
    @{ Text = $voice; Expected = '    private var lastSpeechText: String = ""'; Label = 'VoiceLoop fields' },
    @{ Text = $voice; Expected = '        speechOutput = AndroidSpeechOutput(this)'; Label = 'VoiceLoop initialization' },
    @{ Text = $voice; Expected = '        speechOutput.stop()'; Label = 'VoiceLoop start listening' },
    @{ Text = $voice; Expected = $oldReplayButton; Label = 'VoiceLoop buttons' },
    @{ Text = $voice; Expected = $oldDispatch; Label = 'VoiceLoop ASR dispatch' },
    @{ Text = $voice; Expected = '    override fun onPause() {'; Label = 'VoiceLoop helper insertion' },
    @{ Text = $voice; Expected = '        worker.shutdown()'; Label = 'VoiceLoop cleanup' },
    @{ Text = $tts; Expected = $oldTtsEngineDetection; Label = 'TTS engine detection' },
    @{ Text = $manifest; Expected = '    <application'; Label = 'Manifest application node' },
    @{ Text = $manifest; Expected = '</application>'; Label = 'Manifest application close' },
    @{ Text = $gradle; Expected = 'dependencies {' + "`n" + '    implementation(files("libs/sherpa-onnx-2.0.4.aar"))' + "`n" + '}'; Label = 'Gradle dependencies' }
)
foreach ($anchor in $anchors) {
    $count = ([regex]::Matches($anchor.Text, [regex]::Escape($anchor.Expected))).Count
    if ($count -ne 1) {
        throw "Stage 6 stopped: anchor '$($anchor.Label)' found $count times; expected exactly 1. No source files were written."
    }
}

$newImports = @'
import com.bazassistant.app.voice.synthesis.AndroidSpeechOutput
import com.bazassistant.app.ai.AiChatMessage
import com.bazassistant.app.ai.AiSettingsActivity
import com.bazassistant.app.ai.OpenRouterClient
import com.bazassistant.app.ai.OpenRouterKeyStore
import com.bazassistant.app.ai.OpenRouterQuota
import com.bazassistant.app.ai.OpenRouterPrivacy
import com.bazassistant.app.ai.OpenRouterStreamListener
import okhttp3.Call
import android.view.View
'@
$voice = Replace-ExactlyOnce $voice 'import com.bazassistant.app.voice.synthesis.AndroidSpeechOutput' $newImports 'VoiceLoop imports'

$newFields = @'
    private var lastSpeechText: String = ""
    // BAZ_STAGE6_OPENROUTER
    private lateinit var openRouterKeyStore: OpenRouterKeyStore
    private lateinit var openRouterClient: OpenRouterClient
    private var activeAiCall: Call? = null
    private val aiHistory = mutableListOf<AiChatMessage>()
    private lateinit var cancelAiButton: Button
'@
$voice = Replace-ExactlyOnce $voice '    private var lastSpeechText: String = ""' $newFields 'VoiceLoop fields'

$newVoiceInitialization = @'
        speechOutput = AndroidSpeechOutput(this)
        openRouterKeyStore = OpenRouterKeyStore(this)
        openRouterClient = OpenRouterClient()
'@
$voice = Replace-ExactlyOnce $voice '        speechOutput = AndroidSpeechOutput(this)' $newVoiceInitialization 'VoiceLoop initialization'

$newStartListening = @'
        activeAiCall?.cancel()
        activeAiCall = null
        if (::cancelAiButton.isInitialized) cancelAiButton.visibility = View.GONE
        speechOutput.stop()
'@
$voice = Replace-ExactlyOnce $voice '        speechOutput.stop()' $newStartListening 'VoiceLoop start listening'

$newButtons = @'
        root.addView(makeButton("ПОВТОРИТЬ ОТВЕТ") {
            if (lastSpeechText.isNotBlank()) speechOutput.speak(lastSpeechText)
        }, topParams(8))
        root.addView(makeButton("НАСТРОЙКИ ИИ · OPENROUTER") {
            startActivity(Intent(this, AiSettingsActivity::class.java))
        }, topParams(8))
        root.addView(makeButton("ОЧИСТИТЬ КОНТЕКСТ ИИ") {
            aiHistory.clear()
            interpretationText.text = "Контекст разговора очищен."
            statusText.text = "Локальный контекст очищен."
        }, topParams(8))
        cancelAiButton = makeButton("ОТМЕНИТЬ AI-ЗАПРОС") { cancelAiRequest() }.apply {
            visibility = View.GONE
        }
        root.addView(cancelAiButton, topParams(8))
'@
$voice = Replace-ExactlyOnce $voice $oldReplayButton $newButtons 'VoiceLoop buttons'

$newDispatch = @'
            val commandOutcome = commandEngine.execute(result)
            runOnUiThread {
                transcriptText.text = if (result.isBlank()) "(пустой результат)" else result
                statusText.text = "Готово · Stage 6 · ${speechOutput.engineLabel}\n" +
                    "Длина фразы: ${"%.2f".format(Locale.US, duration)} с\n" +
                    "Загрузка ASR: ${initMs} мс\n" +
                    "Распознавание: ${"%.0f".format(Locale.US, decodeMs)} мс\n" +
                    "RTF ASR: ${if (duration > 0) "%.3f".format(Locale.US, decodeMs / 1000.0 / duration) else "—"}\n" +
                    "Аудиофайл не создавался."
                listenButton.text = "НАЧАТЬ ГОВОРИТЬ"
                refreshFiles()
                if (commandOutcome.handled) {
                    interpretationText.text = commandOutcome.displayText
                    lastSpeechText = commandOutcome.speechText
                    speechOutput.speak(commandOutcome.speechText)
                } else {
                    interpretationText.text = "Локальная команда не найдена. Передаю запрос разговорному ИИ…"
                    requestAiAnswer(result)
                }
            }
'@
$voice = Replace-ExactlyOnce $voice $oldDispatch $newDispatch 'VoiceLoop ASR dispatch'

$helperMethods = @'
    private fun requestAiAnswer(userText: String) {
        activeAiCall?.cancel()
        activeAiCall = null
        if (!::cancelAiButton.isInitialized) return

        if (OpenRouterPrivacy.looksSensitive(userText)) {
            cancelAiButton.visibility = View.GONE
            val message = "Похоже, в запросе есть пароль, ключ, платёжные или медицинские данные. Я не отправил его в облако. Удали личные сведения и повтори вопрос."
            interpretationText.text = message
            lastSpeechText = message
            speechOutput.speak(message)
            statusText.text = "Запрос остановлен локальным фильтром приватности."
            return
        }

        if (!OpenRouterPrivacy.isCloudTextAllowed(this)) {
            cancelAiButton.visibility = View.GONE
            val message = "Облачный ИИ отключён настройкой приватности. Открой настройки ИИ и отдельно разреши отправку текста несекретных вопросов."
            interpretationText.text = message
            lastSpeechText = message
            speechOutput.speak(message)
            statusText.text = "Передача текста в облако не разрешена."
            return
        }

        val apiKey = try {
            openRouterKeyStore.readApiKey()
        } catch (_: Exception) {
            null
        }
        if (apiKey.isNullOrBlank()) {
            cancelAiButton.visibility = View.GONE
            val message = "Для разговорного режима добавь API-ключ OpenRouter в настройках ИИ. Локальные команды работают без него."
            interpretationText.text = message
            lastSpeechText = message
            speechOutput.speak(message)
            statusText.text = "Нет API-ключа OpenRouter. Открой настройки ИИ."
            return
        }

        val quota = OpenRouterQuota.reserve(this)
        if (!quota.allowed) {
            cancelAiButton.visibility = View.GONE
            val message = quota.message
            interpretationText.text = message
            lastSpeechText = message
            speechOutput.speak(message)
            statusText.text = "Лимит ИИ: ${quota.usedToday}/${quota.dailyLimit} за сегодня."
            return
        }

        val answer = StringBuilder()
        val historySnapshot = aiHistory.toList()
        cancelAiButton.visibility = View.VISIBLE
        interpretationText.text = "BAZ подключается к OpenRouter…"
        statusText.text = "Запрос отправлен · ${quota.usedToday}/${quota.dailyLimit} запросов сегодня. Повторов автоматически нет."

        activeAiCall = openRouterClient.stream(
            apiKey = apiKey,
            history = historySnapshot,
            userMessage = userText,
            listener = object : OpenRouterStreamListener {
                override fun onDelta(text: String) {
                    answer.append(text)
                    val partial = answer.toString()
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed) {
                            interpretationText.text = partial
                        }
                    }
                }

                override fun onComplete() {
                    val fullAnswer = answer.toString().trim()
                    runOnUiThread {
                        activeAiCall = null
                        cancelAiButton.visibility = View.GONE
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        if (fullAnswer.isBlank()) {
                            val message = "ИИ вернул пустой ответ. Попробуй сформулировать вопрос иначе."
                            interpretationText.text = message
                            lastSpeechText = message
                            speechOutput.speak(message)
                            return@runOnUiThread
                        }
                        aiHistory += AiChatMessage("user", userText)
                        aiHistory += AiChatMessage("assistant", fullAnswer)
                        while (aiHistory.size > 12) aiHistory.removeAt(0)
                        interpretationText.text = fullAnswer
                        lastSpeechText = fullAnswer
                        speechOutput.speak(fullAnswer)
                        statusText.text = "Ответ получен через OpenRouter · ${OpenRouterQuota.status(this@VoiceLoopActivity)}"
                    }
                }

                override fun onError(message: String) {
                    runOnUiThread {
                        activeAiCall = null
                        cancelAiButton.visibility = View.GONE
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        val fallback = "Сейчас не удалось получить ответ от облачного ИИ. Проверь интернет, API-ключ и лимит. Локальные команды продолжают работать."
                        interpretationText.text = "$message\n\n$fallback"
                        lastSpeechText = fallback
                        speechOutput.speak(fallback)
                        statusText.text = "OpenRouter недоступен. Автоматический повтор не выполнялся."
                    }
                }
            }
        )
    }

    private fun cancelAiRequest() {
        activeAiCall?.cancel()
        activeAiCall = null
        if (::cancelAiButton.isInitialized) cancelAiButton.visibility = View.GONE
        statusText.text = "Запрос к ИИ отменён."
        interpretationText.text = "Запрос отменён."
    }

'@
$voice = Replace-ExactlyOnce $voice '    override fun onPause() {' ($helperMethods + '    override fun onPause() {') 'VoiceLoop helper insertion'

$newCleanup = @'
        activeAiCall?.cancel()
        openRouterClient.shutdown()
        worker.shutdown()
'@
$voice = Replace-ExactlyOnce $voice '        worker.shutdown()' $newCleanup 'VoiceLoop cleanup'

$newTtsDetection = @'
                if (engineName == null && !rhVoiceChecked) {
                    rhVoiceChecked = true
                    val preferred = active.engines.firstOrNull {
                        it.name.contains("ruvoice", ignoreCase = true) ||
                            it.label.contains("ruvoice", ignoreCase = true)
                    } ?: active.engines.firstOrNull {
                        it.name.contains("rhvoice", ignoreCase = true) ||
                            it.label.contains("rhvoice", ignoreCase = true)
                    }
                    if (preferred != null && active.defaultEngine != preferred.name) {
                        active.stop()
                        active.shutdown()
                        initialize(preferred.name)
                        return@OnInitListener
                    }
                    engineLabel = when {
                        preferred != null && (preferred.name.contains("ruvoice", true) || preferred.label.contains("ruvoice", true)) -> "RuVoice · Silero TTS"
                        preferred != null -> "RHVoice"
                        else -> labelForEngine(active.defaultEngine, active.engines)
                    }
                } else {
                    engineLabel = labelForEngine(engineName ?: active.defaultEngine, active.engines)
                }
'@
$tts = Replace-ExactlyOnce $tts $oldTtsEngineDetection $newTtsDetection 'TTS engine detection'
$oldSwitchMethod = @'
    @Synchronized
    private fun switchToSystemFallback(failedEngine: TextToSpeech) {
'@
$newSwitchMethod = @'
    private fun labelForEngine(name: String, engines: List<TextToSpeech.EngineInfo>): String {
        val engineInfo = engines.firstOrNull { it.name == name }
        val identity = "$name ${engineInfo?.label.orEmpty()}".lowercase(Locale.ROOT)
        return when {
            identity.contains("ruvoice") -> "RuVoice · Silero TTS"
            identity.contains("rhvoice") -> "RHVoice"
            else -> "Системный TTS"
        }
    }

    @Synchronized
    private fun switchToSystemFallback(failedEngine: TextToSpeech) {
'@
$tts = Replace-ExactlyOnce $tts $oldSwitchMethod $newSwitchMethod 'TTS label helper'

# Add internet access and the settings activity.
$newInternetPermission = @'
    <uses-permission android:name="android.permission.INTERNET" />

    <application
'@
$manifest = Replace-ExactlyOnce $manifest '    <application' $newInternetPermission 'Manifest internet permission'
$newSettingsActivity = @'
        <activity
            android:name=".ai.AiSettingsActivity"
            android:exported="false"
            android:label="BAZ AI · OpenRouter" />
    </application>
'@
$manifest = Replace-ExactlyOnce $manifest '</application>' $newSettingsActivity 'Manifest AI settings activity'
$newGradleDependencies = @'
dependencies {
    implementation(files("libs/sherpa-onnx-2.0.4.aar"))
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
}
'@
$gradle = Replace-ExactlyOnce $gradle ('dependencies {' + "`n" + '    implementation(files("libs/sherpa-onnx-2.0.4.aar"))' + "`n" + '}') $newGradleDependencies 'OkHttp dependency'

# Source: encrypted API-key storage backed by Android Keystore.
$keyStoreSource = @'
package com.bazassistant.app.ai

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** API key is encrypted with an AES-GCM key held by Android Keystore. */
class OpenRouterKeyStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("baz_openrouter_secure", Context.MODE_PRIVATE)

    @Synchronized
    fun saveApiKey(value: String) {
        val key = value.trim()
        require(key.length >= 20) { "Похоже, API-ключ слишком короткий." }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val encrypted = cipher.doFinal(key.toByteArray(StandardCharsets.UTF_8))
        val packed = cipher.iv + encrypted
        val saved = prefs.edit().putString(PREF_API_KEY, Base64.encodeToString(packed, Base64.NO_WRAP)).commit()
        check(saved) { "Не удалось сохранить зашифрованный ключ." }
    }

    @Synchronized
    fun readApiKey(): String? {
        val encoded = prefs.getString(PREF_API_KEY, null) ?: return null
        val packed = try {
            Base64.decode(encoded, Base64.NO_WRAP)
        } catch (_: Exception) {
            clearApiKey()
            return null
        }
        if (packed.size <= IV_LENGTH + 16) {
            clearApiKey()
            return null
        }
        val key = getExistingKey() ?: run {
            clearStoredValueOnly()
            return null
        }
        return try {
            val iv = packed.copyOfRange(0, IV_LENGTH)
            val encrypted = packed.copyOfRange(IV_LENGTH, packed.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            String(cipher.doFinal(encrypted), StandardCharsets.UTF_8)
        } catch (_: Exception) {
            clearStoredValueOnly()
            null
        }
    }

    @Synchronized
    fun clearApiKey() {
        clearStoredValueOnly()
        try {
            val keyStore = KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }
            if (keyStore.containsAlias(KEY_ALIAS)) keyStore.deleteEntry(KEY_ALIAS)
        } catch (_: Exception) {
            // The encrypted value is already removed; a stale Keystore alias is harmless.
        }
    }

    private fun clearStoredValueOnly() {
        prefs.edit().remove(PREF_API_KEY).commit()
    }

    private fun getExistingKey(): SecretKey? {
        val keyStore = KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }
        return keyStore.getKey(KEY_ALIAS, null) as? SecretKey
    }

    private fun getOrCreateKey(): SecretKey {
        getExistingKey()?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEY_STORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    private companion object {
        const val ANDROID_KEY_STORE = "AndroidKeyStore"
        const val KEY_ALIAS = "baz_openrouter_api_key_aes"
        const val PREF_API_KEY = "encrypted_api_key"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_LENGTH = 12
    }
}
'@

# Source: local soft quota reservation. Failed requests count because reservation is made before sending.
$quotaSource = @'
package com.bazassistant.app.ai

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

 data class AiQuotaDecision(
    val allowed: Boolean,
    val message: String,
    val usedToday: Int,
    val dailyLimit: Int
)

object OpenRouterQuota {
    const val DAILY_SOFT_LIMIT = 45
    private const val MINUTE_LIMIT = 20
    private const val PREFS = "baz_openrouter_quota"

    @Synchronized
    fun reserve(context: Context): AiQuotaDecision {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        var savedDay = prefs.getString("day", "") ?: ""
        var usedToday = prefs.getInt("used_today", 0)
        if (savedDay != today) {
            savedDay = today
            usedToday = 0
        }
        val minuteBucket = System.currentTimeMillis() / 60_000L
        val savedMinute = prefs.getLong("minute_bucket", -1L)
        var usedThisMinute = if (savedMinute == minuteBucket) prefs.getInt("used_minute", 0) else 0

        if (usedToday >= DAILY_SOFT_LIMIT) {
            prefs.edit().putString("day", savedDay).putInt("used_today", usedToday).apply()
            return AiQuotaDecision(false, "Достигнут дневной лимит BAZ: $DAILY_SOFT_LIMIT запросов. Лимит обновится завтра.", usedToday, DAILY_SOFT_LIMIT)
        }
        if (usedThisMinute >= MINUTE_LIMIT) {
            return AiQuotaDecision(false, "Слишком много запросов подряд. Подожди около минуты.", usedToday, DAILY_SOFT_LIMIT)
        }

        usedToday += 1
        usedThisMinute += 1
        prefs.edit()
            .putString("day", savedDay)
            .putInt("used_today", usedToday)
            .putLong("minute_bucket", minuteBucket)
            .putInt("used_minute", usedThisMinute)
            .apply()
        return AiQuotaDecision(true, "Запрос зарезервирован.", usedToday, DAILY_SOFT_LIMIT)
    }

    fun status(context: Context): String {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val used = if (prefs.getString("day", "") == today) prefs.getInt("used_today", 0) else 0
        return "$used/$DAILY_SOFT_LIMIT запросов"
    }
}
'@

# Source: explicit, reversible consent before ordinary voice text is sent to the cloud.
$privacySource = @'
package com.bazassistant.app.ai

import android.content.Context

object OpenRouterPrivacy {
    private const val PREFS = "baz_openrouter_privacy"
    private const val KEY_ALLOW_CLOUD_TEXT = "allow_cloud_text"
    private val secretPatterns = listOf(
        Regex("(?i)sk-or-v1-[A-Za-z0-9_-]{10,}"),
        Regex("(?i)\\b(api[- ]?ключ|пароль|токен|секретный ключ)\\b\\s*[:=]\\s*\\S+"),
        Regex("(?i)\\b(номер карты|банковский сч[её]т|cvv|cvc|паспорт|снилс)\\b"),
        Regex("(?i)\\b(диагноз|болезнь|лекарств|медицин|результат анализов|симптомы)\\b")
    )

    fun isCloudTextAllowed(context: Context): Boolean = context.applicationContext
        .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        .getBoolean(KEY_ALLOW_CLOUD_TEXT, false)

    fun setCloudTextAllowed(context: Context, allowed: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_ALLOW_CLOUD_TEXT, allowed).apply()
    }

    fun looksSensitive(text: String): Boolean = secretPatterns.any { it.containsMatchIn(text) }
}
'@

# Source: OpenRouter-compatible streaming client. No automatic retries.
$clientSource = @'
package com.bazassistant.app.ai

import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

 data class AiChatMessage(val role: String, val content: String)

interface OpenRouterStreamListener {
    fun onDelta(text: String)
    fun onComplete()
    fun onError(message: String)
}

/** OpenRouter chat-completions client using Server-Sent Events. */
class OpenRouterClient {
    private val executor = Executors.newCachedThreadPool()
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .callTimeout(90, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .build()

    fun stream(
        apiKey: String,
        history: List<AiChatMessage>,
        userMessage: String,
        listener: OpenRouterStreamListener
    ): Call {
        val messages = JSONArray()
        messages.put(JSONObject()
            .put("role", "system")
            .put("content", "Ты — голосовой помощник БАЗ. Отвечай естественно и кратко на русском языке, обычно 1–3 предложения. Не используй Markdown, таблицы и длинные вступления. Не утверждай, что выполнил системное действие: ты не управляешь Android напрямую. Не проси пароли, API-ключи, финансовые, медицинские и другие секретные данные. Если запрос требует действия на телефоне, объясни, что пока можешь только подсказать. Telegram-сообщения и личные данные тебе не передаются.")
        )
        history.takeLast(12).forEach { item ->
            if (item.role == "user" || item.role == "assistant") {
                messages.put(JSONObject().put("role", item.role).put("content", item.content))
            }
        }
        messages.put(JSONObject().put("role", "user").put("content", userMessage))

        val payload = JSONObject()
            .put("model", "openrouter/free")
            .put("stream", true)
            .put("temperature", 0.65)
            .put("max_tokens", 512)
            .put("messages", messages)
        val body = payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
        val request = Request.Builder()
            .url("https://openrouter.ai/api/v1/chat/completions")
            .header("Authorization", "Bearer $apiKey")
            .header("Content-Type", "application/json")
            .header("Accept", "text/event-stream")
            .header("HTTP-Referer", "https://github.com/govsarsen-cmd/BAZ-AI")
            .header("X-Title", "BAZ AI")
            .post(body)
            .build()
        val call = http.newCall(request)

        executor.execute {
            try {
                call.execute().use { response ->
                    if (!response.isSuccessful) {
                        val code = response.code
                        val bodyText = response.body?.string().orEmpty()
                        throw IOException(errorMessage(code, bodyText))
                    }
                    val source = response.body?.source() ?: throw IOException("OpenRouter вернул пустой ответ.")
                    var receivedText = false
                    while (!call.isCanceled()) {
                        val line = source.readUtf8Line() ?: break
                        if (!line.startsWith("data:")) continue
                        val data = line.removePrefix("data:").trim()
                        if (data.isEmpty()) continue
                        if (data == "[DONE]") break
                        val json = try { JSONObject(data) } catch (_: Exception) { continue }
                        if (json.has("error")) {
                            throw IOException("OpenRouter сообщил об ошибке потока.")
                        }
                        val delta = json.optJSONArray("choices")?.optJSONObject(0)
                            ?.optJSONObject("delta") ?: continue
                        val content = extractContent(delta.opt("content"))
                        if (content.isNotEmpty()) {
                            receivedText = true
                            listener.onDelta(content)
                        }
                    }
                    if (call.isCanceled()) return@execute
                    if (!receivedText) throw IOException("Модель не прислала текстовый ответ.")
                }
                if (!call.isCanceled()) listener.onComplete()
            } catch (error: Exception) {
                if (!call.isCanceled()) {
                    val message = when (error) {
                        is java.net.SocketTimeoutException, is java.net.UnknownHostException -> friendlyError(error)
                        else -> error.message ?: friendlyError(error)
                    }
                    listener.onError(message)
                }
            }
        }
        return call
    }

    fun shutdown() {
        executor.shutdownNow()
        http.dispatcher.cancelAll()
        http.connectionPool.evictAll()
    }

    private fun extractContent(value: Any?): String {
        if (value is String) return value
        if (value is JSONArray) {
            val result = StringBuilder()
            for (index in 0 until value.length()) {
                val item = value.optJSONObject(index) ?: continue
                if (item.optString("type") == "text") result.append(item.optString("text"))
            }
            return result.toString()
        }
        return ""
    }

    private fun errorMessage(code: Int, body: String): String = when (code) {
        401, 403 -> "OpenRouter отклонил API-ключ ($code). Проверь ключ в настройках BAZ."
        402 -> "Для выбранного маршрута OpenRouter требует доступный баланс или другую модель."
        429 -> "OpenRouter ограничил запрос: возможно, исчерпана бесплатная квота или лимит провайдера."
        in 500..599 -> "Сервис OpenRouter или выбранный провайдер временно недоступен ($code)."
        else -> "OpenRouter вернул ошибку HTTP $code. Проверь модель и настройки аккаунта."
    }

    private fun friendlyError(error: Exception): String = when (error) {
        is java.net.SocketTimeoutException -> "Истекло время ожидания ответа OpenRouter."
        is java.net.UnknownHostException -> "Нет соединения с интернетом или не найден сервер OpenRouter."
        else -> "Не удалось выполнить запрос OpenRouter."
    }
}
'@

# Source: settings screen for key entry, quota display and explicit connection test.
$settingsSource = @'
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
            singleLine = true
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
'@

# Commit only after all checks and all in-memory transformations have succeeded.
$backupDir = Join-Path $root ('.stage6-backup\' + (Get-Date -Format 'yyyyMMdd-HHmmss'))
New-Item -ItemType Directory -Path $backupDir -Force | Out-Null
foreach ($path in @($voicePath, $ttsPath, $manifestPath, $gradlePath)) {
    Copy-Item -LiteralPath $path -Destination $backupDir
}
New-Item -ItemType Directory -Path $aiDir -Force | Out-Null
Write-Utf8NoBom (Join-Path $aiDir 'OpenRouterClient.kt') $clientSource
Write-Utf8NoBom (Join-Path $aiDir 'OpenRouterKeyStore.kt') $keyStoreSource
Write-Utf8NoBom (Join-Path $aiDir 'OpenRouterQuota.kt') $quotaSource
Write-Utf8NoBom (Join-Path $aiDir 'OpenRouterPrivacy.kt') $privacySource
Write-Utf8NoBom (Join-Path $aiDir 'AiSettingsActivity.kt') $settingsSource
Write-Utf8NoBom $voicePath $voice
Write-Utf8NoBom $ttsPath $tts
Write-Utf8NoBom $manifestPath $manifest
Write-Utf8NoBom $gradlePath $gradle

Write-Host ''
Write-Host 'Stage 6 OpenRouter files installed.' -ForegroundColor Green
Write-Host "Backup: $backupDir"
Write-Host 'Added: OpenRouterClient, encrypted OpenRouterKeyStore, quota guard, reversible cloud-text consent, AI settings screen.'
Write-Host 'Voice routing: local allowlisted commands first; unhandled questions go to OpenRouter SSE.'
Write-Host 'Automatic retries are disabled. API key is encrypted with Android Keystore.'
Write-Host ''
Write-Host 'Next: .\gradlew.bat assembleDebug'
