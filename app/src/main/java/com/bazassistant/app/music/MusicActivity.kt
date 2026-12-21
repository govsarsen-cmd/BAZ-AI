package com.bazassistant.app.music

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.bazassistant.app.BazAppearance

/** BAZ Music hub: local playback plus official app/web hand-off for online services. */
class MusicActivity : Activity() {
    private var queryField: EditText? = null
    private var status: TextView? = null
    private val palette by lazy { BazAppearance.palette(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        render()
        intent.getStringExtra(EXTRA_QUERY)?.let { query ->
            queryField?.setText(query)
            search(intent.getStringExtra(EXTRA_SOURCE) ?: SOURCE_YOUTUBE, query)
        }
    }

    private fun render() {
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(18))
            setBackgroundColor(palette.background)
        }
        page.addView(TextView(this).apply {
            text = "BAZ Music"
            textSize = 28f
            setTextColor(palette.primary)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })
        page.addView(TextView(this).apply {
            text = "Музыка с телефона и быстрый поиск в онлайн-сервисах"
            textSize = 14f
            setTextColor(palette.muted)
            setPadding(0, dp(5), 0, dp(18))
        })
        page.addView(button("Выбрать музыку на телефоне") { chooseLocalAudio() })
        page.addView(button("Пауза / продолжить") { sendService(MusicPlaybackService.ACTION_PAUSE) })
        val controls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        controls.addView(button("Назад") { sendService(MusicPlaybackService.ACTION_PREVIOUS) },
            LinearLayout.LayoutParams(0, dp(48), 1f))
        controls.addView(button("Далее") { sendService(MusicPlaybackService.ACTION_NEXT) },
            LinearLayout.LayoutParams(0, dp(48), 1f))
        page.addView(controls)
        page.addView(button("Остановить") { sendService(MusicPlaybackService.ACTION_STOP) })
        page.addView(TextView(this).apply {
            text = "Поиск онлайн"
            textSize = 19f
            setTextColor(palette.primary)
            setPadding(0, dp(24), 0, dp(8))
        })
        queryField = EditText(this).apply {
            hint = "Название песни или исполнитель"
            setTextColor(palette.primary)
            setHintTextColor(palette.muted)
            setSingleLine(true)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            setBackgroundColor(palette.surface)
        }
        page.addView(queryField, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(50)
        ))
        val providers = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        providers.addView(button("Искать на YouTube") { search(SOURCE_YOUTUBE, queryField?.text.toString()) })
        providers.addView(button("Искать в Spotify") { search(SOURCE_SPOTIFY, queryField?.text.toString()) })
        providers.addView(button("Искать в SoundCloud") { search(SOURCE_SOUNDCLOUD, queryField?.text.toString()) })
        page.addView(providers)
        status = TextView(this).apply {
            text = "Локальные файлы воспроизводятся внутри БАЗ. Онлайн-сервисы открываются официальными приложениями или сайтами."
            textSize = 12f
            setTextColor(palette.muted)
            setPadding(0, dp(14), 0, 0)
        }
        page.addView(status)
        page.addView(button("Закрыть") { finish() })
        setContentView(ScrollView(this).apply { addView(page) })
    }

    private fun chooseLocalAudio() {
        val picker = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "audio/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        startActivityForResult(picker, REQUEST_AUDIO)
    }

    @Deprecated("Uses ACTION_OPEN_DOCUMENT for broad Android compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_AUDIO || resultCode != RESULT_OK || data == null) return
        val uris = mutableListOf<Uri>()
        data.clipData?.let { clip ->
            for (i in 0 until clip.itemCount) uris += clip.getItemAt(i).uri
        } ?: data.data?.let { uris += it }
        if (uris.isEmpty()) return
        uris.forEach { uri ->
            runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        }
        val serviceIntent = Intent(this, MusicPlaybackService::class.java)
            .setAction(MusicPlaybackService.ACTION_PLAY)
            .putStringArrayListExtra(MusicPlaybackService.EXTRA_QUEUE, ArrayList(uris.map(Uri::toString)))
        if (startMusicService(serviceIntent)) {
            status?.text = "Запущено: ${uris.size} трек(ов). Управление доступно в уведомлении."
        }
    }

    private fun search(source: String, query: String) {
        val clean = query.trim()
        if (clean.isBlank()) {
            Toast.makeText(this, "Сначала введи название песни или исполнителя.", Toast.LENGTH_SHORT).show()
            return
        }
        val encoded = Uri.encode(clean)
        val url = when (source) {
            SOURCE_SPOTIFY -> "https://open.spotify.com/search/$encoded"
            SOURCE_SOUNDCLOUD -> "https://soundcloud.com/search?q=$encoded"
            else -> "https://www.youtube.com/results?search_query=$encoded"
        }
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        try {
            startActivity(intent)
            status?.text = "Открываю поиск в выбранном сервисе. Воспроизведение и подписки контролирует официальный сервис."
        } catch (_: Exception) {
            Toast.makeText(this, "Не удалось открыть музыкальный сервис.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun sendService(action: String) {
        // Only ACTION_PLAY needs a foreground-service launch. Transport controls may
        // arrive while no player exists and must not start a foreground service that
        // never calls startForeground().
        val intent = Intent(this, MusicPlaybackService::class.java).setAction(action)
        try {
            startService(intent)
        } catch (_: Exception) {
            Toast.makeText(this, "Не удалось выполнить команду плеера.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun startMusicService(intent: Intent): Boolean = try {
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent) else startService(intent)
        true
    } catch (_: Exception) {
        Toast.makeText(this, "Не удалось запустить музыкальный плеер.", Toast.LENGTH_SHORT).show()
        false
    }

    private fun button(title: String, click: () -> Unit) = Button(this).apply {
        text = title
        isAllCaps = false
        setTextColor(palette.primary)
        setBackgroundColor(palette.surface)
        setOnClickListener { click() }
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(48)
        ).apply { topMargin = dp(7) }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        const val EXTRA_QUERY = "music_query"
        const val EXTRA_SOURCE = "music_source"
        const val SOURCE_YOUTUBE = "youtube"
        const val SOURCE_SPOTIFY = "spotify"
        const val SOURCE_SOUNDCLOUD = "soundcloud"
        private const val REQUEST_AUDIO = 7410
    }
}
