package com.bazassistant.app

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.BatteryManager
import android.os.Bundle
import android.os.Environment
import android.os.StatFs
import android.provider.Settings
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import java.util.Locale

/** A transparent, user-driven hub for device status and supported Android settings. */
class SystemControlCenterActivity : Activity() {
    private lateinit var statsText: TextView
    private lateinit var capabilityText: TextView
    private lateinit var brightnessLabel: TextView
    private lateinit var brightnessSeek: SeekBar
    private var updatingBrightness = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "BAZ · Управление телефоном"
        window.statusBarColor = Color.rgb(12, 19, 33)
        window.navigationBarColor = Color.rgb(12, 19, 33)
        buildScreen()
    }

    override fun onResume() {
        super.onResume()
        if (::statsText.isInitialized) refreshStatus()
        if (::brightnessSeek.isInitialized) refreshBrightness()
    }

    private fun buildScreen() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(22), dp(20), dp(28))
            setBackgroundColor(Color.rgb(12, 19, 33))
        }
        root.addView(label("ЦЕНТР УПРАВЛЕНИЯ BAZ", 23f, Color.WHITE, true))
        root.addView(label(
            "Локальная информация о телефоне и быстрый переход к системным настройкам. " +
                "Защищённые параметры меняются только после разрешения Android.",
            14f, 0xFFD2DAE7.toInt(), false, 8
        ))

        root.addView(sectionTitle("СОСТОЯНИЕ УСТРОЙСТВА", 20))
        statsText = label("Загружаю сведения…", 15f, Color.WHITE, false, 8)
        root.addView(statsText)

        root.addView(sectionTitle("ЯРКОСТЬ ЭКРАНА", 22))
        brightnessLabel = label("Текущая яркость", 14f, 0xFFD2DAE7.toInt(), false, 6)
        root.addView(brightnessLabel)
        brightnessSeek = SeekBar(this).apply {
            max = 255
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) brightnessLabel.text = "Яркость: $progress / 255"
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    if (Settings.System.canWrite(this@SystemControlCenterActivity)) {
                        val value = (seekBar?.progress ?: 128).coerceIn(1, 255)
                        runCatching { Settings.System.putInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS, value) }
                            .onFailure { openWriteSettingsAccess() }
                        refreshBrightness()
                    } else {
                        openWriteSettingsAccess()
                    }
                }
            })
        }
        root.addView(brightnessSeek, params(4))
        root.addView(actionButton("РАЗРЕШИТЬ ИЗМЕНЕНИЕ ЯРКОСТИ", 0xFF344D6B.toInt()) {
            openWriteSettingsAccess()
        }, params(8))
        root.addView(label(
            "Для изменения яркости Android требует отдельное разрешение «Изменение системных настроек». " +
                "БАЗ не включает его автоматически.",
            12f, 0xFFEFC28D.toInt(), false, 6
        ))

        root.addView(sectionTitle("СИСТЕМНЫЕ РАЗДЕЛЫ", 24))
        addSettingButton(root, "Wi-Fi", Settings.ACTION_WIFI_SETTINGS)
        addSettingButton(root, "Bluetooth", Settings.ACTION_BLUETOOTH_SETTINGS)
        addSettingButton(root, "Экран и яркость", Settings.ACTION_DISPLAY_SETTINGS)
        addSettingButton(root, "Звук и вибрация", Settings.ACTION_SOUND_SETTINGS)
        addSettingButton(root, "Батарея", Settings.ACTION_BATTERY_SAVER_SETTINGS)
        addSettingButton(root, "Уведомления БАЗ", Settings.ACTION_APP_NOTIFICATION_SETTINGS, mapOf(Settings.EXTRA_APP_PACKAGE to packageName))
        addSettingButton(root, "Управление приложениями", Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS)
        addSettingButton(root, "Доступ к использованию приложений", Settings.ACTION_USAGE_ACCESS_SETTINGS)
        addSettingButton(root, "Общие настройки", Settings.ACTION_SETTINGS)

        root.addView(sectionTitle("ВОЗМОЖНОСТИ И ДОСТУП", 24))
        capabilityText = label("", 14f, 0xFFD2DAE7.toInt(), false, 8)
        root.addView(capabilityText)

        root.addView(actionButton("ОБНОВИТЬ СОСТОЯНИЕ", 0xFF2A6FE6.toInt()) {
            refreshStatus()
            refreshBrightness()
        }, params(18))

        setContentView(ScrollView(this).apply { addView(root) })
        refreshStatus()
        refreshBrightness()
    }

    private fun addSettingButton(
        root: LinearLayout,
        label: String,
        action: String,
        extras: Map<String, String> = emptyMap()
    ) {
        root.addView(actionButton(label, 0xFF26384F.toInt()) {
            openSettings(action, extras)
        }, params(8))
    }

    private fun openSettings(action: String, extras: Map<String, String> = emptyMap()) {
        val intent = Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        extras.forEach { (key, value) -> intent.putExtra(key, value) }
        try {
            startActivity(intent)
        } catch (_: Exception) {
            runCatching { startActivity(Intent(Settings.ACTION_SETTINGS)) }
        }
    }

    private fun openWriteSettingsAccess() {
        if (Settings.System.canWrite(this)) {
            refreshBrightness()
            return
        }
        runCatching {
            startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:$packageName")))
        }.onFailure {
            openSettings(Settings.ACTION_SETTINGS)
        }
    }

    private fun refreshStatus() {
        val batteryIntent = registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = (batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100).coerceAtLeast(1)
        val battery = if (level >= 0) "${(level * 100f / scale).toInt()}%" else "недоступно"

        val storage = runCatching {
            val stat = StatFs(Environment.getDataDirectory().path)
            "${formatBytes(stat.availableBytes)} свободно из ${formatBytes(stat.totalBytes)}"
        }.getOrDefault("недоступно")

        val memory = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memoryInfo = ActivityManager.MemoryInfo()
        memory.getMemoryInfo(memoryInfo)
        val ram = "${formatBytes(memoryInfo.availMem)} свободно из ${formatBytes(memoryInfo.totalMem)}"

        statsText.text = "Модель: ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}\n" +
            "Android: ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT})\n" +
            "Батарея: $battery\n" +
            "Оперативная память: $ram\n" +
            "Внутреннее хранилище: $storage"
        capabilityText.text =
            "Изменение яркости: ${if (Settings.System.canWrite(this)) "разрешено" else "нужно разрешение"}\n" +
            "Уведомления БАЗ: ${if (androidx.core.app.NotificationManagerCompat.from(this).areNotificationsEnabled()) "включены" else "отключены"}\n" +
            "Wi-Fi и Bluetooth: доступны системные экраны; прямое переключение ограничено Android."
    }

    private fun refreshBrightness() {
        val allowed = Settings.System.canWrite(this)
        val current = runCatching {
            Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128)
        }.getOrDefault(128).coerceIn(1, 255)
        updatingBrightness = true
        brightnessSeek.progress = current
        brightnessSeek.isEnabled = allowed
        brightnessLabel.text = if (allowed) "Яркость: $current / 255" else "Яркость: $current / 255 · требуется разрешение"
        updatingBrightness = false
    }

    private fun formatBytes(value: Long): String {
        val gb = value / (1024.0 * 1024.0 * 1024.0)
        return if (gb >= 1.0) String.format(Locale("ru"), "%.1f ГБ", gb)
        else String.format(Locale("ru"), "%.0f МБ", value / (1024.0 * 1024.0))
    }

    private fun sectionTitle(value: String, top: Int): TextView =
        label(value, 12f, 0xFF91AED8.toInt(), true, top)

    private fun label(value: String, size: Float, color: Int, bold: Boolean, top: Int = 0): TextView =
        TextView(this).apply {
            text = value
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.START
            setLineSpacing(dp(3).toFloat(), 1f)
            layoutParams = params(top)
        }

    private fun actionButton(value: String, color: Int, click: () -> Unit): Button =
        Button(this).apply {
            text = value
            textSize = 13f
            isAllCaps = false
            setTextColor(Color.WHITE)
            setBackgroundColor(color)
            minHeight = dp(48)
            setOnClickListener { click() }
        }

    private fun params(top: Int): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = dp(top) }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
