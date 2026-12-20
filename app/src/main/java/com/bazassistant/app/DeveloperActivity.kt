package com.bazassistant.app

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.text.DateFormat
import java.util.Date

class DeveloperActivity : Activity() {
    private val palette: BazPalette by lazy { BazAppearance.palette(this) }
    private lateinit var statusText: TextView
    private val handler = Handler(Looper.getMainLooper())
    private val refreshTask = object : Runnable {
        override fun run() {
            refreshStatus()
            handler.postDelayed(this, 2_000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        BazAppearance.applySystemBars(this)
        buildScreen()
    }

    override fun onResume() {
        super.onResume()
        handler.post(refreshTask)
    }

    override fun onPause() {
        handler.removeCallbacks(refreshTask)
        super.onPause()
    }

    private fun buildScreen() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(28), dp(22), dp(28))
            setBackgroundColor(palette.background)
        }

        root.addView(text("BAZ", 34f, palette.primary, bold = true))
        root.addView(text("Этап 5 · Локальные команды и голосовой ответ", 17f, palette.muted, bold = true).withTop(4))
        root.addView(text(
            "BAZ распознаёт команды локально и выполняет только разрешённые действия. " +
                "Голосовой цикл Stage 5 работает офлайн; диагностический тест микрофона сохранён ниже.",
            14f,
            palette.muted
        ).withTop(16))

        val statusCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = rounded(palette.surface, dp(14))
        }
        statusCard.addView(text("СОСТОЯНИЕ ТЕСТА", 12f, palette.accent, bold = true))
        statusText = text("Проверка состояния…", 16f, palette.primary, bold = true).withTop(8)
        statusCard.addView(statusText)
        root.addView(statusCard.withTop(22))

        root.addView(makeButton("НАЧАТЬ ТЕСТ МИКРОФОНА", palette.accent) {
            requestPermissionsAndStart()
        }.withTop(18))
        root.addView(makeButton("ОСТАНОВИТЬ ТЕСТ", Color.rgb(166, 59, 59)) {
            stopMicTest()
        }.withTop(10))
        root.addView(makeButton("ПОСМОТРЕТЬ ЖУРНАЛ", palette.raised) {
            showLog()
        }.withTop(10))
        root.addView(makeButton("СКОПИРОВАТЬ ЖУРНАЛ", palette.raised) {
            copyLog()
        }.withTop(10))
        root.addView(makeButton("ОЧИСТИТЬ ЖУРНАЛ", palette.raised) {
            AlertDialog.Builder(this)
                .setTitle("Очистить журнал?")
                .setMessage("Будут удалены только диагностические строки. Аудиозаписей нет.")
                .setNegativeButton("Отмена", null)
                .setPositiveButton("Очистить") { _, _ ->
                    MicTestLog.clear(this)
                    refreshStatus()
                }
                .show()
        }.withTop(10))
        root.addView(makeButton("МОИ ГОЛОСОВЫЕ КОМАНДЫ", palette.raised) {
            startActivity(Intent(this, CustomCommandsActivity::class.java))
        }.withTop(14))
        root.addView(makeButton("ЦЕНТР УПРАВЛЕНИЯ ТЕЛЕФОНОМ", palette.raised) {
            startActivity(Intent(this, SystemControlCenterActivity::class.java))
        }.withTop(14))
        root.addView(makeButton("ГОЛОСОВОЙ РЕЖИМ · STAGE 5", palette.accent) {
            val voiceIntent = Intent(this, VoiceLoopActivity::class.java).apply {
                putExtra(VoiceLoopActivity.EXTRA_DEVELOPER_PANEL, true)
            }
            startActivity(voiceIntent)
        }.withTop(14))
        root.addView(makeButton("ТЕСТ РАСПОЗНАВАНИЯ GIGAAM-v4", palette.accent) {
            startActivity(Intent(this, GigaAmTestActivity::class.java))
        }.withTop(14))

        root.addView(text(
            "Перед ночным тестом:\n" +
                "1. Разреши микрофон и уведомления.\n" +
                "2. Запусти тест кнопкой в этом приложении.\n" +
                "3. Убедись, что появилось уведомление BAZ с кнопкой «Остановить».\n" +
                "4. Запиши процент батареи и выключи экран.\n" +
                "5. Утром открой журнал и скопируй его сюда.",
            14f,
            palette.muted
        ).withTop(22))

        root.addView(text(
            "Важно: во время теста используется PARTIAL_WAKE_LOCK, чтобы CPU не засыпал во время чтения микрофона. " +
                "Это увеличивает расход батареи. Тест остановится вручную, при ошибке или по таймауту блокировки через 9 часов.",
            12f,
            palette.accent
        ).withTop(18))

        val scroll = ScrollView(this).apply { addView(root) }
        setContentView(scroll)
        refreshStatus()
    }

    private fun requestPermissionsAndStart() {
        val missing = mutableListOf<String>()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            missing += Manifest.permission.RECORD_AUDIO
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            missing += Manifest.permission.POST_NOTIFICATIONS
        }

        if (missing.isNotEmpty()) {
            requestPermissions(missing.toTypedArray(), REQUEST_PERMISSIONS)
        } else {
            startMicTest()
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_PERMISSIONS) {
            val micGranted = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            val notificationsGranted = Build.VERSION.SDK_INT < 33 ||
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            if (micGranted && notificationsGranted) startMicTest()
            else {
                statusText.text = "Тест не запущен. Для прозрачной работы разреши микрофон и уведомления в настройках приложения."
            }
        }
    }

    private fun startMicTest() {
        val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 33 && !notificationManager.areNotificationsEnabled()) {
            statusText.text = "Уведомления отключены. Разреши их для видимого индикатора работающего микрофона."
            return
        }
        try {
            val intent = Intent(this, MicTestService::class.java).setAction(MicTestService.ACTION_START)
            startForegroundService(intent)
            statusText.text = "Запускаю тест… проверь постоянное уведомление BAZ."
        } catch (e: Exception) {
            statusText.text = "Не удалось запустить: ${e.javaClass.simpleName}: ${e.message ?: "ошибка"}"
        }
    }

    private fun stopMicTest() {
        try {
            val intent = Intent(this, MicTestService::class.java).setAction(MicTestService.ACTION_STOP)
            startService(intent)
            statusText.text = "Отправлена команда остановки."
        } catch (e: Exception) {
            stopService(Intent(this, MicTestService::class.java))
            statusText.text = "Сервис остановлен командой системы. ${e.javaClass.simpleName}"
        }
        handler.postDelayed({ refreshStatus() }, 500L)
    }

    private fun refreshStatus() {
        if (!::statusText.isInitialized) return
        val prefs = getSharedPreferences(MicTestService.PREFS_NAME, MODE_PRIVATE)
        val running = prefs.getBoolean(MicTestService.PREF_RUNNING, false)
        val lastHeartbeat = prefs.getLong(MicTestService.PREF_LAST_HEARTBEAT, 0L)
        val startedAt = prefs.getLong(MicTestService.PREF_STARTED_AT, 0L)
        val lastText = if (lastHeartbeat > 0L) DateFormat.getDateTimeInstance().format(Date(lastHeartbeat)) else "пока нет"
        val startText = if (startedAt > 0L) DateFormat.getDateTimeInstance().format(Date(startedAt)) else "не запускался"
        val heartbeatAge = if (lastHeartbeat > 0L) System.currentTimeMillis() - lastHeartbeat else Long.MAX_VALUE
        statusText.text = when {
            running && heartbeatAge <= 150_000L ->
                "АКТИВЕН\nСтарт: $startText\nПоследний heartbeat: $lastText\nЭкран можно выключить. Остановить можно здесь или из уведомления."
            running ->
                "НЕТ СВЕЖЕГО HEARTBEAT\nПоследний heartbeat: $lastText\nСервис мог быть остановлен прошивкой или записью. Проверь журнал."
            else ->
                "НЕ АКТИВЕН\nПоследний heartbeat: $lastText\nЗапуск: $startText"
        }
    }

    private fun showLog() {
        AlertDialog.Builder(this)
            .setTitle("Последние строки журнала")
            .setMessage(MicTestLog.read(this, 60))
            .setPositiveButton("Закрыть", null)
            .setNeutralButton("Скопировать") { _, _ -> copyLog() }
            .show()
    }

    private fun copyLog() {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("BAZ microphone test log", MicTestLog.read(this, 500)))
        statusText.text = "Журнал скопирован. Вставь его в чат для анализа."
    }

    private fun makeButton(label: String, color: Int, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label
            textSize = 13f
            setTextColor(palette.primary)
            isAllCaps = false
            background = rounded(color, dp(12))
            setOnClickListener { onClick() }
            minHeight = dp(50)
        }

    private fun text(value: String, size: Float, color: Int, bold: Boolean = false): TextView =
        TextView(this).apply {
            text = value
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
            setLineSpacing(dp(3).toFloat(), 1f)
        }

    private fun rounded(color: Int, radius: Int): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = radius.toFloat()
        }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun <T : android.view.View> T.withTop(margin: Int): T {
        val params = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        params.topMargin = dp(margin)
        layoutParams = params
        return this
    }

    companion object {
        private const val REQUEST_PERMISSIONS = 7001
    }
}
