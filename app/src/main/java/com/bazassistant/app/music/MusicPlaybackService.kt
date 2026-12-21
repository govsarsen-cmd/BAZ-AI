package com.bazassistant.app.music

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.util.Log
import com.bazassistant.app.MainActivity
import com.bazassistant.app.R

/**
 * Local audio playback service. Uses platform MediaSession so lock-screen and
 * Bluetooth controls work without an additional runtime library.
 */
class MusicPlaybackService : Service() {
    private var player: MediaPlayer? = null
    private var session: MediaSession? = null
    private val queue = mutableListOf<Uri>()
    private var index = 0
    private var playbackGeneration = 0L
    private var playWhenPrepared = true
    private var playerPrepared = false

    override fun onCreate() {
        super.onCreate()
        createChannel()
        session = MediaSession(this, "BAZ Music").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() = resume()
                override fun onPause() = pause()
                override fun onSkipToNext() = next()
                override fun onSkipToPrevious() = previous()
                override fun onStop() = stopPlayback()
            })
            isActive = true
        }
        publishState(PlaybackState.STATE_PAUSED)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PLAY -> {
                val raw = intent.getStringArrayListExtra(EXTRA_QUEUE).orEmpty()
                if (raw.isNotEmpty()) {
                    queue.clear()
                    queue.addAll(raw.asSequence().take(MAX_QUEUE_SIZE).mapNotNull { value ->
                        runCatching {
                            Uri.parse(value).takeIf { it.scheme == "content" || it.scheme == "file" }
                        }.getOrNull()
                    })
                    index = intent.getIntExtra(EXTRA_INDEX, 0).coerceIn(0, (queue.size - 1).coerceAtLeast(0))
                } else {
                    queue.clear()
                    index = 0
                    intent.getStringExtra(EXTRA_URI)?.let { value ->
                        Uri.parse(value).takeIf { it.scheme == "content" || it.scheme == "file" }?.let(queue::add)
                    }
                }
                playCurrent()
            }
            ACTION_PAUSE -> if (player != null) pause() else stopSelf(startId)
            ACTION_RESUME -> if (queue.isNotEmpty()) resume() else stopSelf(startId)
            ACTION_NEXT -> if (queue.isNotEmpty()) next() else stopSelf(startId)
            ACTION_PREVIOUS -> if (queue.isNotEmpty()) previous() else stopSelf(startId)
            ACTION_STOP -> stopPlayback()
        }
        return START_NOT_STICKY
    }

    private fun playCurrent() {
        val uri = queue.getOrNull(index)
        if (uri == null) {
            releasePlayer()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }

        releasePlayer()
        playWhenPrepared = true
        playerPrepared = false
        val generation = playbackGeneration
        try {
            startForeground(NOTIFICATION_ID, notification("Загрузка трека", false))
            val createdPlayer = MediaPlayer()
            player = createdPlayer
            createdPlayer.apply {
                setAudioAttributes(AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build())
                setDataSource(this@MusicPlaybackService, uri)
                setOnPreparedListener { prepared ->
                    if (generation != playbackGeneration || player !== prepared) {
                        runCatching { prepared.release() }
                        return@setOnPreparedListener
                    }
                    playerPrepared = true
                    if (playWhenPrepared) {
                        try {
                            prepared.start()
                        } catch (error: Exception) {
                            Log.e(TAG, "Unable to start prepared audio", error)
                            releasePlayer()
                            publishState(PlaybackState.STATE_ERROR)
                            stopForeground(STOP_FOREGROUND_REMOVE)
                            stopSelf()
                            return@setOnPreparedListener
                        }
                        session?.setMetadata(android.media.MediaMetadata.Builder()
                            .putString(android.media.MediaMetadata.METADATA_KEY_TITLE, uri.lastPathSegment ?: "Локальный трек")
                            .build())
                        publishState(PlaybackState.STATE_PLAYING)
                        updateNotification(true)
                    } else {
                        publishState(PlaybackState.STATE_PAUSED)
                        updateNotification(false)
                    }
                }
                setOnCompletionListener { completed ->
                    if (generation == playbackGeneration && player === completed) next()
                }
                setOnErrorListener { failed, what, extra ->
                    if (generation != playbackGeneration || player !== failed) {
                        true
                    } else {
                        Log.w(TAG, "MediaPlayer error: $what/$extra")
                        releasePlayer()
                        publishState(PlaybackState.STATE_ERROR)
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf()
                        true
                    }
                }
                prepareAsync()
            }
        } catch (error: Exception) {
            Log.e(TAG, "Unable to play local audio", error)
            releasePlayer()
            publishState(PlaybackState.STATE_ERROR)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun resume() {
        playWhenPrepared = true
        val current = player
        if (current == null) {
            playCurrent()
            return
        }
        if (playerPrepared) {
            try {
                current.start()
            } catch (error: Exception) {
                Log.e(TAG, "Unable to resume local audio", error)
                releasePlayer()
                publishState(PlaybackState.STATE_ERROR)
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return
            }
            publishState(PlaybackState.STATE_PLAYING)
            updateNotification(true)
        }
        // If prepareAsync() is still running, onPrepared will observe playWhenPrepared.
    }

    private fun pause() {
        val current = player ?: return
        playWhenPrepared = false
        if (playerPrepared) {
            try {
                current.pause()
            } catch (error: Exception) {
                Log.e(TAG, "Unable to pause local audio", error)
                releasePlayer()
                publishState(PlaybackState.STATE_ERROR)
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return
            }
        }
        publishState(PlaybackState.STATE_PAUSED)
        updateNotification(false)
    }

    private fun next() {
        if (queue.isEmpty()) {
            stopPlayback()
            return
        }
        index = (index + 1) % queue.size
        playCurrent()
    }

    private fun previous() {
        if (queue.isEmpty()) {
            stopPlayback()
            return
        }
        index = if (index <= 0) queue.lastIndex else index - 1
        playCurrent()
    }

    private fun stopPlayback() {
        releasePlayer()
        publishState(PlaybackState.STATE_STOPPED)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun publishState(state: Int) {
        val position = runCatching { player?.currentPosition?.toLong() ?: 0L }.getOrDefault(0L)
        val actions = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
            PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_SKIP_TO_NEXT or
            PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_STOP
        session?.setPlaybackState(PlaybackState.Builder()
            .setActions(actions)
            .setState(state, position, if (state == PlaybackState.STATE_PLAYING) 1f else 0f)
            .build())
    }

    private fun notification(title: String, playing: Boolean): Notification {
        val open = PendingIntent.getActivity(this, 1, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL_ID)
            else @Suppress("DEPRECATION") Notification.Builder(this)
        return builder.setContentTitle("BAZ Music")
            .setContentText(title)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentIntent(open)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(android.R.drawable.ic_media_previous, "Предыдущий", action(ACTION_PREVIOUS, 2))
            .addAction(if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                if (playing) "Пауза" else "Продолжить", action(if (playing) ACTION_PAUSE else ACTION_RESUME, 3))
            .addAction(android.R.drawable.ic_media_next, "Следующий", action(ACTION_NEXT, 4))
            .setStyle(Notification.MediaStyle().setMediaSession(session?.sessionToken))
            .setOngoing(playing)
            .build()
    }

    private fun action(action: String, request: Int): PendingIntent {
        val intent = Intent(this, MusicPlaybackService::class.java).setAction(action)
        return PendingIntent.getService(this, request, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun updateNotification(playing: Boolean) {
        val title = queue.getOrNull(index)?.lastPathSegment ?: "Локальная музыка"
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(title, playing))
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "BAZ Music", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    private fun releasePlayer() {
        playbackGeneration += 1
        playWhenPrepared = false
        playerPrepared = false
        val current = player
        player = null
        runCatching { current?.stop() }
        runCatching { current?.release() }
    }

    override fun onDestroy() {
        releasePlayer()
        session?.isActive = false
        session?.release()
        session = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_PLAY = "com.bazassistant.app.music.PLAY"
        const val ACTION_PAUSE = "com.bazassistant.app.music.PAUSE"
        const val ACTION_RESUME = "com.bazassistant.app.music.RESUME"
        const val ACTION_NEXT = "com.bazassistant.app.music.NEXT"
        const val ACTION_PREVIOUS = "com.bazassistant.app.music.PREVIOUS"
        const val ACTION_STOP = "com.bazassistant.app.music.STOP"
        const val EXTRA_URI = "music_uri"
        const val EXTRA_QUEUE = "music_queue"
        const val EXTRA_INDEX = "music_index"
        private const val CHANNEL_ID = "baz_music_playback"
        private const val NOTIFICATION_ID = 7301
        private const val MAX_QUEUE_SIZE = 300
        private const val TAG = "BAZMusic"
    }
}