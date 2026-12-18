package com.bazassistant.app.commands

import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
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

        if (isFlashlightOn(text)) return setFlashlight(enabled = true)
        if (isFlashlightOff(text)) return setFlashlight(enabled = false)

        if (isQuieter(text)) return adjustVolume(lower = true)
        if (isLouder(text)) return adjustVolume(lower = false)

        val app = requestedApp(text)
        if (app != null) return launchApp(app.first, app.second)

        if (text.contains("как дела") || text.contains("как ты")) {
            return outcome(true, "BAZ понял вопрос «как дела».", "Отлично! Я на связи и готов работать.")
        }
        if (text.contains("что ты умеешь") || text.contains("какие команды")) {
            return outcome(true,
                "Сейчас доступны таймер, громкость, фонарик, запуск Telegram, YouTube и SoundCloud, а также короткий диалог.",
                "Сейчас я умею ставить таймер, включать и выключать фонарик, менять громкость, открывать Telegram, YouTube и SoundCloud, а также отвечать на простые приветствия.")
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

    // BAZ_FLASHLIGHT_COMMANDS
    private fun isFlashlightOn(text: String): Boolean = listOf(
        "\u0432\u043a\u043b\u044e\u0447\u0438 \u0444\u043e\u043d\u0430\u0440\u0438\u043a",
        "\u0432\u043a\u043b\u044e\u0447\u0438 \u0444\u043e\u043d\u0430\u0440\u044c",
        "\u0437\u0430\u0436\u0433\u0438 \u0444\u043e\u043d\u0430\u0440\u0438\u043a",
        "\u0437\u0430\u0436\u0433\u0438 \u0444\u043e\u043d\u0430\u0440\u044c",
        "\u0432\u043a\u043b\u044e\u0447\u0438 \u0432\u0441\u043f\u044b\u0448\u043a\u0443",
        "\u0444\u043e\u043d\u0430\u0440\u0438\u043a \u0432\u043a\u043b\u044e\u0447\u0438",
        "\u0444\u043e\u043d\u0430\u0440\u044c \u0432\u043a\u043b\u044e\u0447\u0438"
    ).any { text.contains(it) }

    private fun isFlashlightOff(text: String): Boolean = listOf(
        "\u0432\u044b\u043a\u043b\u044e\u0447\u0438 \u0444\u043e\u043d\u0430\u0440\u0438\u043a",
        "\u0432\u044b\u043a\u043b\u044e\u0447\u0438 \u0444\u043e\u043d\u0430\u0440\u044c",
        "\u043f\u043e\u0433\u0430\u0441\u0438 \u0444\u043e\u043d\u0430\u0440\u0438\u043a",
        "\u043f\u043e\u0433\u0430\u0441\u0438 \u0444\u043e\u043d\u0430\u0440\u044c",
        "\u0432\u044b\u043a\u043b\u044e\u0447\u0438 \u0432\u0441\u043f\u044b\u0448\u043a\u0443",
        "\u0444\u043e\u043d\u0430\u0440\u0438\u043a \u0432\u044b\u043a\u043b\u044e\u0447\u0438",
        "\u0444\u043e\u043d\u0430\u0440\u044c \u0432\u044b\u043a\u043b\u044e\u0447\u0438"
    ).any { text.contains(it) }

    private fun setFlashlight(enabled: Boolean): CommandOutcome {
        val cameraManager = appContext.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
            ?: return outcome(false,
                "\u0421\u043b\u0443\u0436\u0431\u0430 \u043a\u0430\u043c\u0435\u0440\u044b \u043d\u0435\u0434\u043e\u0441\u0442\u0443\u043f\u043d\u0430.",
                "\u0421\u043b\u0443\u0436\u0431\u0430 \u043a\u0430\u043c\u0435\u0440\u044b \u043d\u0435\u0434\u043e\u0441\u0442\u0443\u043f\u043d\u0430.")

        return try {
            val cameraId = cameraManager.cameraIdList.firstOrNull { id ->
                cameraManager.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: return outcome(false,
                "\u041d\u0430 \u044d\u0442\u043e\u043c \u0443\u0441\u0442\u0440\u043e\u0439\u0441\u0442\u0432\u0435 \u043d\u0435 \u043d\u0430\u0439\u0434\u0435\u043d\u0430 \u0432\u0441\u043f\u044b\u0448\u043a\u0430.",
                "\u041d\u0430 \u044d\u0442\u043e\u043c \u0443\u0441\u0442\u0440\u043e\u0439\u0441\u0442\u0432\u0435 \u043d\u0435\u0442 \u0434\u043e\u0441\u0442\u0443\u043f\u043d\u043e\u0433\u043e \u0444\u043e\u043d\u0430\u0440\u0438\u043a\u0430.")

            cameraManager.setTorchMode(cameraId, enabled)
            if (enabled) {
                outcome(true,
                    "\u0424\u043e\u043d\u0430\u0440\u0438\u043a \u0432\u043a\u043b\u044e\u0447\u0451\u043d.",
                    "\u0412\u043a\u043b\u044e\u0447\u0438\u043b \u0444\u043e\u043d\u0430\u0440\u0438\u043a.")
            } else {
                outcome(true,
                    "\u0424\u043e\u043d\u0430\u0440\u0438\u043a \u0432\u044b\u043a\u043b\u044e\u0447\u0435\u043d.",
                    "\u0412\u044b\u043a\u043b\u044e\u0447\u0438\u043b \u0444\u043e\u043d\u0430\u0440\u0438\u043a.")
            }
        } catch (e: CameraAccessException) {
            val message = if (e.reason == CameraAccessException.CAMERA_IN_USE ||
                e.reason == CameraAccessException.MAX_CAMERAS_IN_USE) {
                "\u041a\u0430\u043c\u0435\u0440\u0430 \u0441\u0435\u0439\u0447\u0430\u0441 \u0437\u0430\u043d\u044f\u0442\u0430. \u0417\u0430\u043a\u0440\u043e\u0439 \u043f\u0440\u0438\u043b\u043e\u0436\u0435\u043d\u0438\u0435 \u043a\u0430\u043c\u0435\u0440\u044b \u0438 \u043f\u043e\u0432\u0442\u043e\u0440\u0438 \u043a\u043e\u043c\u0430\u043d\u0434\u0443."
            } else {
                "\u041d\u0435 \u0443\u0434\u0430\u043b\u043e\u0441\u044c \u043f\u043e\u043b\u0443\u0447\u0438\u0442\u044c \u0434\u043e\u0441\u0442\u0443\u043f \u043a \u0432\u0441\u043f\u044b\u0448\u043a\u0435. \u041f\u043e\u043f\u0440\u043e\u0431\u0443\u0439 \u0435\u0449\u0451 \u0440\u0430\u0437."
            }
            outcome(false, message, message)
        } catch (_: SecurityException) {
            outcome(false,
                "\u0414\u043e\u0441\u0442\u0443\u043f \u043a \u043a\u0430\u043c\u0435\u0440\u0435 \u0437\u0430\u0431\u043b\u043e\u043a\u0438\u0440\u043e\u0432\u0430\u043d \u0441\u0438\u0441\u0442\u0435\u043c\u043e\u0439.",
                "\u0414\u043e\u0441\u0442\u0443\u043f \u043a \u043a\u0430\u043c\u0435\u0440\u0435 \u0437\u0430\u0431\u043b\u043e\u043a\u0438\u0440\u043e\u0432\u0430\u043d.")
        } catch (_: IllegalArgumentException) {
            outcome(false,
                "\u042d\u0442\u0430 \u0432\u0441\u043f\u044b\u0448\u043a\u0430 \u043d\u0435 \u0434\u043e\u0441\u0442\u0443\u043f\u043d\u0430.",
                "\u042d\u0442\u0430 \u0432\u0441\u043f\u044b\u0448\u043a\u0430 \u043d\u0435 \u0434\u043e\u0441\u0442\u0443\u043f\u043d\u0430.")
        } catch (_: Exception) {
            outcome(false,
                "\u041d\u0435 \u0443\u0434\u0430\u043b\u043e\u0441\u044c \u0443\u043f\u0440\u0430\u0432\u0438\u0442\u044c \u0444\u043e\u043d\u0430\u0440\u0438\u043a\u043e\u043c.",
                "\u041d\u0435 \u0443\u0434\u0430\u043b\u043e\u0441\u044c \u0443\u043f\u0440\u0430\u0432\u0438\u0442\u044c \u0444\u043e\u043d\u0430\u0440\u0438\u043a\u043e\u043c.")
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