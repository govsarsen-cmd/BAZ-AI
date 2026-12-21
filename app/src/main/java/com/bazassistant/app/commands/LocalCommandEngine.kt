package com.bazassistant.app.commands

import android.content.Context
import android.app.ActivityManager
import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.media.AudioDeviceInfo
import android.view.KeyEvent
import android.provider.AlarmClock
import android.provider.Settings
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import kotlin.random.Random
import kotlin.math.roundToInt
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
    private val numberParser = NumberParser()
    private val parameterParser = ParameterCommandParser()
    private val externalMedia = com.bazassistant.app.music.ExternalMediaController(appContext)
    private val appResolver = AppResolver(appContext)
    private val notesStore = LocalNotesStore(appContext)
    private val reminderScheduler = LocalReminderScheduler(appContext)
    private val stopwatchStore = LocalStopwatchStore(appContext)
    private val routineStore = LocalRoutineStore(appContext)
    private val customVoiceCommandStore = CustomVoiceCommandStore(appContext)
    private val customCommandExecution = ThreadLocal.withInitial { false }
    private val customActionAllowlist = setOf(
        "TIMER_START", "TORCH_ON", "TORCH_OFF", "VOLUME_UP", "VOLUME_DOWN", "VOLUME_SET",
        "APP_LAUNCH", "OPEN_SETTINGS", "OPEN_WIFI_SETTINGS", "OPEN_BLUETOOTH_SETTINGS",
        "OPEN_DISPLAY_SETTINGS", "OPEN_BATTERY_SETTINGS", "BATTERY_STATUS", "STORAGE_STATUS",
        "DEVICE_INFO", "DATE_TODAY", "TIME_NOW", "DATE_ADD_DAYS", "WEEKDAY_QUERY",
        "CALCULATE", "RANDOM_NUMBER"
    )
    private val intentCatalog by lazy {
        runCatching { IntentCatalog.fromAssets(appContext) }.getOrNull()
    }
    fun shutdown() {
        appResolver.close()
    }

    private val commandHandlers = CommandHandlerRegistry().apply {
        register("TIMER_START") { match ->
            val seconds = numberParser.parseDurationSeconds(match.slots["duration"] ?: match.normalizedText)
            if (seconds == null) {
                outcome(true, "Не понял длительность таймера.", "На какое время поставить таймер?")
            } else {
                setTimer(seconds)
            }
        }
        register("TORCH_ON") { setFlashlight(true) }
        register("TORCH_OFF") { setFlashlight(false) }
        register("VOLUME_DOWN") { adjustVolume(true) }
        register("VOLUME_UP") { adjustVolume(false) }
        register("APP_LAUNCH") { match ->
            val query = match.slots["app"].orEmpty()
            when (val resolution = appResolver.resolveDetailed(query)) {
                is AppResolution.Found -> if (appResolver.launch(resolution.app)) {
                    outcome(true, "Открываю ${resolution.app.label}.", "Открываю ${resolution.app.label}.")
                } else outcome(false, "Не удалось открыть ${resolution.app.label}.", "Не удалось открыть ${resolution.app.label}.")
                is AppResolution.Ambiguous -> {
                    appResolver.setPendingAlias(query, resolution.apps)
                    val names = resolution.apps.joinToString(" или ") { it.label }
                    outcome(true, "Нашёл несколько похожих приложений: $names.",
                        "Ты имеешь в виду $names? Назови нужное приложение.")
                }
                AppResolution.Unknown -> {
                    appResolver.setPendingAlias(query)
                    outcome(true, "Не нашёл приложение «$query». Назови правильное имя установленного приложения — я его запомню.",
                        "Не нашёл приложение $query. Как называется нужное приложение? Я запомню ответ.")
                }
            }
        }
        register("MUSIC_OPEN") { openMusic() }
        register("MUSIC_LOCAL") { openMusic() }
        register("MUSIC_SEARCH_YOUTUBE") { match -> openMusic(match.slots["query"].orEmpty(), com.bazassistant.app.music.MusicActivity.SOURCE_YOUTUBE) }
        register("MUSIC_SEARCH_SPOTIFY") { match -> openMusic(match.slots["query"].orEmpty(), com.bazassistant.app.music.MusicActivity.SOURCE_SPOTIFY) }
        register("MUSIC_SEARCH_SOUNDCLOUD") { match -> openMusic(match.slots["query"].orEmpty(), com.bazassistant.app.music.MusicActivity.SOURCE_SOUNDCLOUD) }
        register("MUSIC_PAUSE") { dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PAUSE, "Ставлю музыку на паузу.") }
        register("MUSIC_RESUME") { dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY, "Продолжаю воспроизведение.") }
        register("MUSIC_NEXT") { dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT, "Следующий трек.") }
        register("MUSIC_PREVIOUS") { dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS, "Предыдущий трек.") }
        register("MUSIC_STOP") { musicControl(com.bazassistant.app.music.MusicPlaybackService.ACTION_STOP, "Останавливаю музыку.") }
        register("VOLUME_SET") { match -> setVolumePercent(match.slots["level"].orEmpty()) }
        register("OPEN_SETTINGS") { openSystemSettings(Settings.ACTION_SETTINGS, "системные настройки") }
        register("OPEN_WIFI_SETTINGS") { openSystemSettings(Settings.ACTION_WIFI_SETTINGS, "настройки Wi-Fi") }
        register("OPEN_BLUETOOTH_SETTINGS") { openSystemSettings(Settings.ACTION_BLUETOOTH_SETTINGS, "настройки Bluetooth") }
        register("OPEN_DISPLAY_SETTINGS") { openSystemSettings(Settings.ACTION_DISPLAY_SETTINGS, "настройки экрана") }
        register("OPEN_BATTERY_SETTINGS") { openSystemSettings(Settings.ACTION_BATTERY_SAVER_SETTINGS, "настройки батареи") }
        register("BATTERY_STATUS") { batteryStatus() }
        register("STORAGE_STATUS") { storageStatus() }
        register("DEVICE_INFO") { deviceInfo() }
        register("DATE_TODAY") { dateToday() }
        register("TIME_NOW") { timeNow() }
        register("DATE_ADD_DAYS") { match -> addDays(match.slots["days"].orEmpty()) }
        register("WEEKDAY_QUERY") { match -> weekdayFor(match.slots["date"].orEmpty()) }
        register("CALCULATE") { match -> calculate(match.slots["expression"].orEmpty()) }
        register("RANDOM_NUMBER") { match -> randomNumber(match.slots["range"].orEmpty()) }
        register("NOTE_CREATE") { match -> createNote(match.slots["title"].orEmpty(), match.slots["content"].orEmpty()) }
        register("NOTE_APPEND") { match -> appendNote(match.slots["title"].orEmpty(), match.slots["content"].orEmpty()) }
        register("NOTE_SEARCH") { match -> searchNotes(match.slots["query"].orEmpty()) }
        register("NOTE_READ") { match -> readNote(match.slots["title"].orEmpty()) }
        register("NOTE_LIST") { listNotes() }
        register("NOTE_DELETE") { match -> requestNoteDelete(match.slots["title"].orEmpty()) }
        register("NOTE_DELETE_CONFIRM") { match -> confirmNoteDelete(match.slots["title"].orEmpty()) }
        register("NOTE_DELETE_CANCEL") { cancelNoteDelete() }
        register("REMINDER_SET") { match -> setReminder(match.slots["duration"].orEmpty(), match.slots["message"].orEmpty()) }
        register("REMINDER_LIST") { listReminders() }
        register("REMINDER_CANCEL") { match -> cancelReminder(match.slots["id"].orEmpty()) }
        register("STOPWATCH_START") { startStopwatch() }
        register("STOPWATCH_STOP") { stopStopwatch() }
        register("STOPWATCH_LAP") { stopwatchLap() }
        register("STOPWATCH_RESET") { resetStopwatch() }
        register("STOPWATCH_STATUS") { stopwatchStatus() }
        register("ROUTINE_CREATE") { match -> createRoutine(match.slots["name"].orEmpty()) }
        register("ROUTINE_ADD") { match -> addRoutineStep(match.slots["name"].orEmpty(), match.slots["command"].orEmpty()) }
        register("ROUTINE_SHOW") { match -> showRoutine(match.slots["name"].orEmpty()) }
        register("ROUTINE_LIST") { listRoutines() }
        register("ROUTINE_RUN") { match -> runRoutine(match.slots["name"].orEmpty()) }
    }

    private fun handleParameterCommand(command: ParameterCommand): CommandOutcome {
        return when (command) {
            is ParameterCommand.TtsRateSet -> {
                appContext.getSharedPreferences("baz_voice_settings", Context.MODE_PRIVATE)
                    .edit().putFloat("speech_rate", command.factor).apply()
                outcome(true, "Скорость речи БАЗ установлена: ${command.factor}×.",
                    "Хорошо. Буду говорить со скоростью ${command.factor} раза.")
            }
            is ParameterCommand.SeekRelative,
            is ParameterCommand.SeekAbsolute,
            is ParameterCommand.MediaSpeedSet -> when (val result = externalMedia.execute(command)) {
                is com.bazassistant.app.music.MediaCommandResult.Success ->
                    outcome(true, result.message, result.message)
                is com.bazassistant.app.music.MediaCommandResult.Unavailable ->
                    outcome(true, result.message, result.message)
            }
        }
    }

    private fun dispatchCatalog(text: String): CommandOutcome? {
        val catalog = intentCatalog ?: return null
        return commandHandlers.dispatch(catalog, text)
    }

    /** Only allow ordinary, local and reversible actions inside user shortcuts. */
    fun isAllowedCustomAction(rawText: String): Boolean {
        val match = intentCatalog?.match(rawText.trim()) ?: return false
        return match.definition.handler in customActionAllowlist
    }

    fun execute(rawText: String): CommandOutcome {
        val text = normalize(rawText)
        if (text.isBlank()) {
            return outcome(false, "Не расслышал команду. Повтори, пожалуйста.",
                "Не расслышал команду. Повтори, пожалуйста.")
        }

        // Device/audio commands are handled before the generic intent catalog.
        if (text.contains("bluetooth") || text.contains("блютуз")) {
            if (text.contains("статус") || text.contains("подключ") || text.contains("колонк") ||
                text.contains("наушник") || text.contains("состояни")) {
                return openBluetoothStatus()
            }
        }
        if (text.contains("аудиовыход") || text.contains("аудио выход") ||
            text.contains("маршрут звука") || text.contains("куда выводится звук") ||
            text.contains("какой выход звука") || text.contains("какие аудиоустройства")) {
            return queryAudioOutputs()
        }
        if (text.contains("выбери устройство вывода") || text.contains("выбрать устройство вывода") ||
            text.contains("панель вывода") || text.contains("переключить аудиовыход") ||
            text.contains("выбрать колонку")) {
            return openOutputPicker()
        }
        if (text.contains("media play pause") || text.contains("пауза или продолжить") ||
            text.contains("переключи воспроизведение")) {
            return dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, "Переключаю воспроизведение.")
        }
        if (text.contains("следующий трек") || text.contains("следующая песня") ||
            text == "media next") {
            return dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT, "Переключаю на следующий трек.")
        }
        if (text.contains("предыдущий трек") || text.contains("предыдущая песня") ||
            text == "media prev") {
            return dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS, "Переключаю на предыдущий трек.")
        }

        appResolver.consumePendingAnswer(text)?.let { return outcome(true, it, it) }

        parameterParser.parse(text)?.let { command ->
            return handleParameterCommand(command)
        }

        if (!customCommandExecution.get()) {
            val custom = customVoiceCommandStore.findMatching(text)
            if (custom != null) {
                val invalidStep = custom.steps.firstOrNull { !isAllowedCustomAction(it) }
                if (invalidStep != null) {
                    return outcome(
                        true,
                        "Пользовательская команда содержит недопустимое действие: «$invalidStep». Открой редактор и пересохрани её.",
                        "В этой пользовательской команде есть неподдерживаемое действие. Открой редактор команд."
                    )
                }
                customCommandExecution.set(true)
                try {
                    val results = custom.steps.map { step -> execute(step) }
                    val completed = results.count { it.handled }
                    val details = results.mapIndexed { index, result -> "${index + 1}: ${result.displayText}" }
                        .joinToString("; ")
                    return outcome(
                        true,
                        "Пользовательская команда «${custom.phrase}»: выполнено $completed из ${results.size}. $details",
                        "Выполняю команду ${custom.phrase}. Успешно обработано действий: $completed из ${results.size}."
                    )
                } finally {
                    customCommandExecution.set(false)
                }
            }
        }

        dispatchCatalog(text)?.let { return it }

        if (text.contains("центр управления") || text.contains("управление телефоном") ||
            text.contains("состояние телефона")) {
            return openDeviceControlCenter()
        }
        if (text.contains("оперативн") && (text.contains("памят") || text.contains("сколько"))) {
            return ramStatus()
        }
        if (text.contains("настройк") && text.contains("уведомлен")) {
            return openSystemSettings(Settings.ACTION_APP_NOTIFICATION_SETTINGS, "настройки уведомлений")
        }
        if (text.contains("настройк") && text.contains("приложен")) {
            return openSystemSettings(Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS, "управление приложениями")
        }
        if (text.contains("настройк") && text.contains("звук")) {
            return openSystemSettings(Settings.ACTION_SOUND_SETTINGS, "настройки звука")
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
                "Доступны таймер, фонарик, громкость, запуск приложений, настройки, батарея и память, дата и время, калькулятор, заметки, напоминания, секундомер и пользовательские сценарии.",
                "Я умею работать с локальными заметками, напоминаниями, секундомером и сценариями, а также выполнять команды телефона, считать и открывать приложения.")
        }
        if (text == "привет" || text.startsWith("привет ") ||
            text.startsWith("здравствуй") || text.startsWith("доброе утро") ||
            text.startsWith("добрый день") || text.startsWith("добрый вечер")) {
            return outcome(true, "BAZ понял приветствие.", "Привет! Я БАЗ. Готов помочь.")
        }

        return outcome(false,
            "Пока не умею выполнять эту команду. Попробуй: «проверь заряд», «открой настройки Wi-Fi», «посчитай 12 плюс 5» или «поставь таймер на 10 минут».",
            "Пока не умею выполнять эту команду. Попробуй проверить заряд батареи, открыть настройки, посчитать пример или поставить таймер.")
    }

    private fun openBluetoothStatus(): CommandOutcome {
        return try {
            val intent = Intent(appContext, BluetoothStatusActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            appContext.startActivity(intent)
            outcome(true, "Проверяю состояние Bluetooth. Если потребуется, Android запросит разрешение.", 
                "Проверяю состояние Bluetooth.")
        } catch (_: Exception) {
            outcome(false, "Не удалось открыть проверку Bluetooth.", "Не удалось проверить Bluetooth.")
        }
    }

    private fun queryAudioOutputs(): CommandOutcome {
        return try {
            val manager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val outputs = manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            val labels = outputs.mapNotNull { device -> audioDeviceLabel(device) }.distinct()
            val message = if (labels.isEmpty()) "Не удалось определить доступные аудиовыходы."
                else "Доступные аудиовыходы: " + labels.joinToString(", ") + ". Маршрут не изменял."
            outcome(true, message, message)
        } catch (_: Exception) {
            outcome(false, "Не удалось получить список аудиовыходов.", "Не удалось проверить аудиовыходы.")
        }
    }

    private fun audioDeviceLabel(device: AudioDeviceInfo): String? = when (device.type) {
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "встроенный динамик"
        AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "разговорный динамик"
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET -> "проводная гарнитура"
        AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_ACCESSORY -> "USB-аудио"
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "Bluetooth-аудио"
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "Bluetooth-гарнитура"
        AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER -> "Bluetooth LE-аудио"
        AudioDeviceInfo.TYPE_HDMI, AudioDeviceInfo.TYPE_HDMI_ARC, AudioDeviceInfo.TYPE_HDMI_EARC -> "HDMI-аудио"
        AudioDeviceInfo.TYPE_LINE_ANALOG, AudioDeviceInfo.TYPE_LINE_DIGITAL -> "линейный аудиовыход"
        AudioDeviceInfo.TYPE_REMOTE_SUBMIX -> "удалённый аудиовыход"
        else -> null
    }

    private fun openOutputPicker(): CommandOutcome {
        return try {
            val panelIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                Intent(Settings.Panel.ACTION_VOLUME)
            } else {
                Intent(Settings.ACTION_SOUND_SETTINGS)
            }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            appContext.startActivity(panelIntent)
            outcome(true, "Открываю системную панель звука. Выбери выход вручную; БАЗ не меняет маршрут.", 
                "Открываю системную панель выбора звука.")
        } catch (_: Exception) {
            openSystemSettings(Settings.ACTION_SOUND_SETTINGS, "настройки звука")
        }
    }

    private fun dispatchMediaKey(keyCode: Int, message: String): CommandOutcome {
        return try {
            val manager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val down = KeyEvent(KeyEvent.ACTION_DOWN, keyCode)
            val up = KeyEvent(KeyEvent.ACTION_UP, keyCode)
            manager.dispatchMediaKeyEvent(down)
            manager.dispatchMediaKeyEvent(up)
            outcome(true, message, message)
        } catch (_: Exception) {
            outcome(false, "Не удалось отправить команду медиаплееру.", "Не удалось управлять воспроизведением.")
        }
    }

    private fun openSystemSettings(action: String, label: String): CommandOutcome {
        return try {
            val requested = Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val specificAvailable = requested.resolveActivity(appContext.packageManager) != null
            val intent = if (specificAvailable) {
                requested
            } else {
                Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            appContext.startActivity(intent)
            if (specificAvailable) {
                outcome(true, "Открываю $label.", "Открываю $label.")
            } else {
                outcome(true, "Отдельный раздел недоступен. Открываю общие системные настройки.", "Открываю общие системные настройки. Раздел $label не найден.")
            }
        } catch (_: Exception) {
            outcome(false, "Не удалось открыть $label.", "Не удалось открыть $label.")
        }
    }

    private fun openMusic(query: String = "", source: String = com.bazassistant.app.music.MusicActivity.SOURCE_YOUTUBE): CommandOutcome {
        return try {
            val intent = Intent(appContext, com.bazassistant.app.music.MusicActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (query.isNotBlank()) intent.putExtra(com.bazassistant.app.music.MusicActivity.EXTRA_QUERY, query)
            intent.putExtra(com.bazassistant.app.music.MusicActivity.EXTRA_SOURCE, source)
            appContext.startActivity(intent)
            outcome(true, "Открываю BAZ Music.", "Открываю BAZ Music.")
        } catch (_: Exception) {
            outcome(false, "Не удалось открыть музыкальный раздел.", "Не удалось открыть музыкальный раздел.")
        }
    }

    private fun musicControl(action: String, message: String): CommandOutcome {
        return try {
            appContext.startService(
                Intent(appContext, com.bazassistant.app.music.MusicPlaybackService::class.java).setAction(action)
            )
            outcome(true, message, message)
        } catch (_: Exception) {
            outcome(false, "Не удалось выполнить управление музыкой.", "Не удалось управлять музыкой.")
        }
    }

    private fun openDeviceControlCenter(): CommandOutcome {
        return try {
            val intent = Intent(appContext, com.bazassistant.app.SystemControlCenterActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            appContext.startActivity(intent)
            outcome(true, "Открываю центр управления телефоном.", "Открываю центр управления телефоном.")
        } catch (_: Exception) {
            outcome(false, "Не удалось открыть центр управления.", "Не удалось открыть центр управления телефоном.")
        }
    }

    private fun ramStatus(): CommandOutcome {
        return try {
            val manager = appContext.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val info = ActivityManager.MemoryInfo()
            manager.getMemoryInfo(info)
            val free = formatBytes(info.availMem)
            val total = formatBytes(info.totalMem)
            val percent = if (info.totalMem > 0L) (info.availMem * 100L / info.totalMem).toInt() else 0
            outcome(
                true,
                "Оперативная память: свободно $free из $total (примерно $percent%).",
                "Свободно $free оперативной памяти из $total."
            )
        } catch (_: Exception) {
            outcome(false, "Не удалось получить сведения об оперативной памяти.", "Не удалось проверить оперативную память.")
        }
    }

    private fun batteryStatus(): CommandOutcome {
        val battery = appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?: return outcome(false, "Не удалось получить состояние батареи.", "Не удалось проверить заряд батареи.")
        val level = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = battery.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        if (level < 0) return outcome(false, "Состояние батареи недоступно.", "Не удалось определить заряд батареи.")
        val percent = (level * 100f / scale).roundToInt()
        val status = when (battery.getIntExtra(BatteryManager.EXTRA_STATUS, -1)) {
            BatteryManager.BATTERY_STATUS_CHARGING -> "идёт зарядка"
            BatteryManager.BATTERY_STATUS_FULL -> "батарея заряжена"
            BatteryManager.BATTERY_STATUS_DISCHARGING -> "телефон не подключён к зарядке"
            BatteryManager.BATTERY_STATUS_NOT_CHARGING -> "зарядка не выполняется"
            else -> "статус зарядки неизвестен"
        }
        return outcome(true, "Заряд батареи: $percent%. $status.", "Осталось $percent процентов. $status.")
    }

    private fun storageStatus(): CommandOutcome {
        return try {
            val stats = StatFs(Environment.getDataDirectory().path)
            val free = stats.availableBytes
            val total = stats.totalBytes
            val freeText = formatBytes(free)
            val totalText = formatBytes(total)
            outcome(true, "Свободно $freeText из $totalText внутренней памяти.", "Свободно $freeText внутренней памяти.")
        } catch (_: Exception) {
            outcome(false, "Не удалось проверить свободную память.", "Не удалось проверить свободную память телефона.")
        }
    }

    private fun formatBytes(bytes: Long): String {
        val gb = bytes / (1024.0 * 1024.0 * 1024.0)
        return if (gb >= 1.0) String.format(Locale("ru"), "%.1f ГБ", gb)
        else String.format(Locale("ru"), "%.0f МБ", bytes / (1024.0 * 1024.0))
    }

    private fun deviceInfo(): CommandOutcome {
        val manufacturer = Build.MANUFACTURER.orEmpty().replaceFirstChar { it.titlecase(Locale("ru")) }
        val model = Build.MODEL.orEmpty()
        val android = Build.VERSION.RELEASE.orEmpty()
        return outcome(true, "$manufacturer $model · Android $android", "Телефон $manufacturer $model. Версия Android $android.")
    }

    private fun dateToday(): CommandOutcome {
        val today = LocalDate.now()
        val date = today.format(DateTimeFormatter.ofPattern("d MMMM yyyy 'года'", Locale("ru")))
        val weekday = today.dayOfWeek.getDisplayName(TextStyle.FULL, Locale("ru"))
        return outcome(true, "Сегодня $date, $weekday.", "Сегодня $date. $weekday.")
    }

    private fun timeNow(): CommandOutcome {
        val now = java.time.LocalTime.now()
        val value = now.format(DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT))
        return outcome(true, "Сейчас $value.", "Сейчас $value.")
    }

    private fun addDays(rawDays: String): CommandOutcome {
        val parsedAmount = numberParser.parseNumber(rawDays)
        if (parsedAmount == null || parsedAmount % 1.0 != 0.0) {
            return outcome(true, "Не понял целое количество дней.", "Назови целое число дней.")
        }
        val amount = parsedAmount.toLong()
        if (amount !in 0L..36_500L) {
            return outcome(true, "Поддерживается диапазон от 0 до 36500 дней.", "Назови число дней от нуля до тридцати шести тысяч пятисот.")
        }
        val target = LocalDate.now().plusDays(amount)
        val date = target.format(DateTimeFormatter.ofPattern("d MMMM yyyy 'года'", Locale("ru")))
        val weekday = target.dayOfWeek.getDisplayName(TextStyle.FULL, Locale("ru"))
        return outcome(true, "Через $amount дн. будет $date, $weekday.", "Через $amount дней будет $date. $weekday.")
    }

    private fun weekdayFor(rawDate: String): CommandOutcome {
        val date = parseNaturalDate(rawDate)
            ?: return outcome(true, "Не понял дату. Назови её, например, 25.12.2026.", "Назови дату, например двадцать пятое двенадцатого две тысячи двадцать шестого года.")
        val weekday = date.dayOfWeek.getDisplayName(TextStyle.FULL, Locale("ru"))
        val formatted = date.format(DateTimeFormatter.ofPattern("d MMMM yyyy", Locale("ru")))
        return outcome(true, "$formatted — $weekday.", "$formatted — $weekday.")
    }

    private fun parseNaturalDate(raw: String): LocalDate? {
        val value = raw.trim().lowercase(Locale.ROOT).replace('ё', 'е')
        val today = LocalDate.now()
        when (value) {
            "сегодня" -> return today
            "завтра" -> return today.plusDays(1)
            "послезавтра" -> return today.plusDays(2)
            "вчера" -> return today.minusDays(1)
        }
        runCatching { LocalDate.parse(value, DateTimeFormatter.ISO_LOCAL_DATE) }.getOrNull()?.let { return it }
        val russianDate = DateTimeFormatter.ofPattern("d.M.uuuu", Locale.ROOT)
        runCatching { LocalDate.parse(value, russianDate) }.getOrNull()?.let { return it }
        val shortDate = Regex("""(\d{1,2})\.(\d{1,2})""").matchEntire(value) ?: return null
        val day = shortDate.groupValues[1].toIntOrNull() ?: return null
        val month = shortDate.groupValues[2].toIntOrNull() ?: return null
        return runCatching { LocalDate.of(today.year, month, day) }.getOrNull()
    }

    private fun calculate(rawExpression: String): CommandOutcome {
        val result = ArithmeticExpressionParser().evaluate(rawExpression)
            ?: return outcome(true, "Не удалось разобрать пример.", "Не понял пример. Скажи его ещё раз.")
        val formatted = java.math.BigDecimal.valueOf(result).stripTrailingZeros().toPlainString()
        val spoken = formatted.replace('.', ',')
        return outcome(true, "Ответ: $formatted.", "Получается $spoken.")
    }

    private fun randomNumber(rawRange: String): CommandOutcome {
        val match = Regex("""(.+?)\s+(?:до|и)\s+(.+)""").matchEntire(rawRange.trim())
            ?: return outcome(true, "Назови диапазон, например от 1 до 100.", "Назови диапазон, например от одного до ста.")
        val firstValue = numberParser.parseNumber(match.groupValues[1])
        val secondValue = numberParser.parseNumber(match.groupValues[2])
        if (firstValue == null || secondValue == null ||
            firstValue % 1.0 != 0.0 || secondValue % 1.0 != 0.0) {
            return outcome(true, "Границы диапазона должны быть целыми числами.", "Назови целые числа для диапазона.")
        }
        val first = firstValue.toLong()
        val second = secondValue.toLong()
        if (first > second || first < -1_000_000_000L || second > 1_000_000_000L) {
            return outcome(true, "Диапазон некорректен. Минимум должен быть не больше максимума.", "Проверь границы диапазона.")
        }
        val value = Random.nextLong(first, second + 1L)
        return outcome(true, "Случайное число: $value.", "Случайное число — $value.")
    }

    private fun setVolumePercent(rawPercent: String): CommandOutcome {
        val percent = numberParser.parseNumber(rawPercent)?.toInt()
            ?: return outcome(true, "Не понял процент громкости.", "Назови громкость от нуля до ста процентов.")
        if (percent !in 0..100) {
            return outcome(true, "Громкость должна быть от 0 до 100 процентов.", "Назови значение от нуля до ста процентов.")
        }
        return try {
            val audio = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            val target = (max * percent / 100.0).roundToInt().coerceIn(0, max)
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, target, AudioManager.FLAG_SHOW_UI)
            outcome(true, "Громкость установлена на $percent%.", "Установил громкость на $percent процентов.")
        } catch (_: SecurityException) {
            outcome(false, "Система запретила изменение громкости.", "Не удалось изменить громкость.")
        } catch (_: Exception) {
            outcome(false, "Не удалось установить громкость.", "Не получилось установить громкость.")
        }
    }

    private fun createNote(title: String, content: String): CommandOutcome {
        if (notesStore.create(title, content)) {
            return outcome(true, "Заметка «$title» сохранена на этом устройстве.", "Сохранил заметку $title.")
        }
        return outcome(true, "Не удалось создать заметку. Проверь название, текст или лимит заметок.", "Не получилось создать заметку. Возможно, заметка с таким названием уже существует.")
    }

    private fun appendNote(title: String, content: String): CommandOutcome {
        return if (notesStore.append(title, content)) {
            outcome(true, "Добавил текст в заметку «$title».", "Добавил запись в заметку $title.")
        } else {
            outcome(true, "Не нашёл заметку или достигнут лимит текста.", "Не удалось дополнить заметку. Проверь её название.")
        }
    }

    private fun searchNotes(query: String): CommandOutcome {
        val matches = notesStore.search(query)
        if (matches.isEmpty()) return outcome(true, "По запросу «$query» заметок не найдено.", "Не нашёл заметок по запросу $query.")
        val preview = matches.take(5).joinToString("; ") { it.title }
        return outcome(true, "Найдено заметок: ${matches.size}. $preview.", "Нашёл ${matches.size} заметок: $preview.")
    }

    private fun readNote(title: String): CommandOutcome {
        val note = notesStore.findExact(title)
            ?: return outcome(true, "Заметка «$title» не найдена.", "Не нашёл заметку $title.")
        val text = note.body.take(1_000)
        val suffix = if (note.body.length > 1_000) " Текст сокращён, потому что заметка длинная." else ""
        return outcome(true, "Заметка «${note.title}»: $text$suffix", "Заметка ${note.title}. $text$suffix")
    }

    private fun listNotes(): CommandOutcome {
        val notes = notesStore.list()
        if (notes.isEmpty()) return outcome(true, "Заметок пока нет.", "У тебя пока нет заметок.")
        val titles = notes.take(10).joinToString("; ") { it.title }
        return outcome(true, "Сохранено заметок: ${notes.size}. $titles.", "У тебя ${notes.size} заметок: $titles.")
    }

    private fun requestNoteDelete(title: String): CommandOutcome {
        if (notesStore.findExact(title) == null) {
            return outcome(true, "Заметка «$title» не найдена.", "Не нашёл заметку $title.")
        }
        notesStore.requestDelete(title)
        return outcome(true,
            "Для удаления скажи: «подтверди удаление заметки $title». Подтверждение действует одну минуту.",
            "Удалить заметку $title? Для подтверждения скажи: подтверди удаление заметки $title.")
    }

    private fun confirmNoteDelete(title: String): CommandOutcome {
        return if (notesStore.confirmPendingDelete(title)) {
            outcome(true, "Заметка «$title» удалена.", "Удалил заметку $title.")
        } else {
            outcome(true, "Подтверждение не найдено или устарело. Сначала попроси удалить заметку.", "Подтверждение удаления истекло. Повтори команду удаления.")
        }
    }

    private fun cancelNoteDelete(): CommandOutcome {
        notesStore.clearPendingDelete()
        return outcome(true, "Удаление заметки отменено.", "Хорошо, не удаляю заметку.")
    }

    private fun setReminder(rawDuration: String, message: String): CommandOutcome {
        val seconds = numberParser.parseDurationSeconds(rawDuration)
            ?: return outcome(true, "Не понял срок напоминания.", "Скажи, например: напомни через десять минут о встрече.")
        if (message.isBlank()) return outcome(true, "Не указан текст напоминания.", "Что нужно напомнить?")
        val reminder = reminderScheduler.scheduleAfter(seconds, message)
            ?: return outcome(true, "Не удалось создать напоминание. Срок должен быть от 5 секунд до 24 часов.", "Срок напоминания должен быть от пяти секунд до двадцати четырёх часов.")
        val time = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT, Locale.getDefault())
            .format(java.util.Date(reminder.triggerAtMillis))
        val notificationManager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val permissionGranted = Build.VERSION.SDK_INT < 33 ||
            appContext.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED
        val notificationsEnabled = notificationManager.areNotificationsEnabled() && permissionGranted
        val note = if (notificationsEnabled) " Уведомления включены." else " Разреши уведомления БАЗ в настройках Android, чтобы увидеть напоминание."
        return outcome(true,
            "Напоминание №${reminder.id} сохранено примерно на $time.$note",
            "Хорошо, напомню: $message. Ориентировочно $time.$note")
    }

    private fun listReminders(): CommandOutcome {
        val reminders = reminderScheduler.list().sortedBy { it.triggerAtMillis }
        if (reminders.isEmpty()) return outcome(true, "Активных напоминаний нет.", "У тебя нет активных напоминаний.")
        val summary = reminders.take(8).joinToString("; ") { reminder ->
            val time = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT, Locale.getDefault())
                .format(java.util.Date(reminder.triggerAtMillis))
            "№${reminder.id}: ${reminder.message}, $time"
        }
        return outcome(true, "Активных напоминаний: ${reminders.size}. $summary.", "Активных напоминаний: ${reminders.size}. $summary.")
    }

    private fun cancelReminder(rawId: String): CommandOutcome {
        val parsed = numberParser.parseNumber(rawId)?.toInt()
            ?: return outcome(true, "Не понял номер напоминания.", "Назови номер напоминания.")
        return if (reminderScheduler.cancel(parsed)) {
            outcome(true, "Напоминание №$parsed отменено.", "Отменил напоминание номер $parsed.")
        } else {
            outcome(true, "Напоминание №$parsed не найдено.", "Не нашёл напоминание номер $parsed.")
        }
    }

    private fun startStopwatch(): CommandOutcome {
        return if (stopwatchStore.start()) {
            outcome(true, "Секундомер запущен.", "Запустил секундомер.")
        } else {
            outcome(true, "Секундомер уже работает. ${formatStopwatch(stopwatchStore.snapshot().elapsedMs)}.", "Секундомер уже запущен.")
        }
    }

    private fun stopStopwatch(): CommandOutcome {
        val elapsed = stopwatchStore.stop()
            ?: return outcome(true, "Секундомер не запущен.", "Секундомер сейчас остановлен.")
        return outcome(true, "Секундомер остановлен: ${formatStopwatch(elapsed)}.", "Остановил секундомер. Прошло ${formatStopwatch(elapsed)}.")
    }

    private fun stopwatchLap(): CommandOutcome {
        val elapsed = stopwatchStore.lap()
            ?: return outcome(true, "Секундомер остановлен или достигнут лимит кругов.", "Сначала запусти секундомер.")
        val number = stopwatchStore.snapshot().laps.size
        return outcome(true, "Круг $number: ${formatStopwatch(elapsed)}.", "Круг $number — ${formatStopwatch(elapsed)}.")
    }

    private fun resetStopwatch(): CommandOutcome {
        stopwatchStore.reset()
        return outcome(true, "Секундомер сброшен.", "Сбросил секундомер.")
    }

    private fun stopwatchStatus(): CommandOutcome {
        val snapshot = stopwatchStore.snapshot()
        val state = if (snapshot.running) "работает" else "остановлен"
        return outcome(true, "Секундомер $state: ${formatStopwatch(snapshot.elapsedMs)}. Кругов: ${snapshot.laps.size}.",
            "Секундомер $state. Прошло ${formatStopwatch(snapshot.elapsedMs)}. Кругов: ${snapshot.laps.size}.")
    }

    private fun formatStopwatch(milliseconds: Long): String {
        val totalSeconds = milliseconds / 1_000L
        val hours = totalSeconds / 3_600L
        val minutes = (totalSeconds % 3_600L) / 60L
        val seconds = totalSeconds % 60L
        val centiseconds = (milliseconds % 1_000L) / 10L
        return if (hours > 0L) String.format(Locale.ROOT, "%d:%02d:%02d.%02d", hours, minutes, seconds, centiseconds)
        else String.format(Locale.ROOT, "%02d:%02d.%02d", minutes, seconds, centiseconds)
    }

    private fun createRoutine(name: String): CommandOutcome {
        return if (routineStore.create(name)) {
            outcome(true, "Сценарий «$name» создан. Теперь добавляй команды: «добавь в сценарий $name команду включи фонарик».",
                "Создал сценарий $name. Теперь добавляй в него команды.")
        } else {
            outcome(true, "Не удалось создать сценарий. Проверь название или лимит сценариев.", "Не получилось создать сценарий. Возможно, такое название уже есть.")
        }
    }

    private fun addRoutineStep(name: String, command: String): CommandOutcome {
        if (!isAllowedCustomAction(command)) {
            return outcome(true, "Эта команда пока не разрешена внутри сценариев. Добавляй только поддерживаемые локальные действия.",
                "Эту команду нельзя добавить в сценарий. Выбери обычную локальную команду БАЗ.")
        }
        return if (routineStore.addStep(name, command)) {
            outcome(true, "Команда добавлена в сценарий «$name».", "Добавил команду в сценарий $name.")
        } else {
            outcome(true, "Не удалось добавить команду. Проверь название сценария и лимит в шесть шагов.",
                "Не удалось добавить команду. Возможно, сценарий не найден или уже содержит шесть шагов.")
        }
    }

    private fun showRoutine(name: String): CommandOutcome {
        val routine = routineStore.find(name)
            ?: return outcome(true, "Сценарий «$name» не найден.", "Не нашёл сценарий $name.")
        if (routine.steps.isEmpty()) return outcome(true, "В сценарии «$name» пока нет команд.", "Сценарий $name пока пуст.")
        val steps = routine.steps.mapIndexed { index, command -> "${index + 1}. $command" }.joinToString("; ")
        return outcome(true, "Сценарий «$name»: $steps.", "Сценарий $name. $steps.")
    }

    private fun listRoutines(): CommandOutcome {
        val routines = routineStore.list()
        if (routines.isEmpty()) return outcome(true, "Сценариев пока нет.", "Ты ещё не создал сценарии.")
        val names = routines.joinToString("; ") { "${it.name}, команд: ${it.steps.size}" }
        return outcome(true, "Сценарии: $names.", "Сценарии: $names.")
    }

    private fun runRoutine(name: String): CommandOutcome {
        val routine = routineStore.find(name)
            ?: return outcome(true, "Сценарий «$name» не найден.", "Не нашёл сценарий $name.")
        if (routine.steps.isEmpty()) return outcome(true, "Сценарий пустой. Сначала добавь команды.", "Сценарий пустой. Сначала добавь в него команды.")
        val invalidStep = routine.steps.firstOrNull { !isAllowedCustomAction(it) }
        if (invalidStep != null) {
            return outcome(
                true,
                "Сценарий содержит недопустимое действие: «$invalidStep». Открой редактор и исправь сценарий.",
                "В сценарии есть неподдерживаемое действие. Открой редактор сценариев."
            )
        }
        val results = routine.steps.map { command -> execute(command) }
        val completed = results.count { it.handled }
        val summary = results.mapIndexed { index, result -> "${index + 1}: ${result.displayText}" }.joinToString("; ")
        return outcome(true, "Сценарий «$name» выполнен: $completed из ${results.size}. $summary",
            "Сценарий $name выполнен. Успешно обработано команд: $completed из ${results.size}.")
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
        val app = appResolver.resolveFromCommand(text) ?: return null
        return app.label to app.packageName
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
            .replace(Regex("[^\\p{L}\\p{N}+*/%().,\\-\\s]"), " ")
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

    private fun parseTimerSeconds(text: String): Long? =
        numberParser.parseDurationSeconds(text)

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