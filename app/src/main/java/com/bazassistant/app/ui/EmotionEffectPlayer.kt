package com.bazassistant.app.ui

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.Handler
import android.os.Looper

/**
 * Plays short prerecorded human vocal reactions bundled as generated raw OGG resources.
 * Playback is local and does not use the network.
 */
class EmotionEffectPlayer(context: Context) {
    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private var activePlayer: MediaPlayer? = null
    private var stopTask: Runnable? = null

    private val resourceNames = mapOf(
        "laugh" to "emotion_laugh",
        "chuckle" to "emotion_chuckle",
        "sigh" to "emotion_sigh",
        "hmm" to "emotion_hmm",
        "gasp" to "emotion_gasp",
        "snort" to "emotion_snort"
    )

    fun play(tag: String): Boolean {
        val resourceName = resourceNames[tag] ?: return false
        val resourceId = appContext.resources.getIdentifier(
            resourceName, "raw", appContext.packageName
        )
        if (resourceId == 0) return false

        stop()
        return try {
            val uri = Uri.parse("android.resource://${appContext.packageName}/$resourceId")
            val player = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                setDataSource(appContext, uri)
                setOnPreparedListener { prepared ->
                    if (activePlayer !== prepared) {
                        prepared.release()
                        return@setOnPreparedListener
                    }
                    prepared.start()
                    val stop = Runnable {
                        if (activePlayer === prepared) stop()
                    }
                    stopTask = stop
                    // Keep reactions short even when a source recording contains several takes.
                    main.postDelayed(stop, 2_400L)
                }
                setOnCompletionListener { completed ->
                    if (activePlayer === completed) {
                        stopTask?.let(main::removeCallbacks)
                        stopTask = null
                        activePlayer = null
                        completed.release()
                    }
                }
                setOnErrorListener { failed, _, _ ->
                    if (activePlayer === failed) {
                        activePlayer = null
                        stopTask?.let(main::removeCallbacks)
                        stopTask = null
                    }
                    failed.release()
                    true
                }
            }
            activePlayer = player
            player.prepareAsync()
            true
        } catch (_: Exception) {
            stop()
            false
        }
    }

    fun stop() {
        stopTask?.let(main::removeCallbacks)
        stopTask = null
        activePlayer?.let { player ->
            activePlayer = null
            try {
                if (player.isPlaying) player.stop()
            } catch (_: IllegalStateException) {
                // Player may still be preparing.
            } finally {
                try { player.release() } catch (_: Exception) { }
            }
        }
    }

    fun release() = stop()
}
