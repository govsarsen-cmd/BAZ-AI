package com.bazassistant.app.ui

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import java.util.WeakHashMap

/** Plays short prerecorded human vocal reactions bundled as OGG resources. */
class EmotionEffectPlayer(context: Context) {
    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private var activePlayer: MediaPlayer? = null
    private var stopTask: Runnable? = null
    private var completion: (() -> Unit)? = null
    private val releasedPlayers = WeakHashMap<MediaPlayer, Boolean>()

    private val resourceNames = mapOf(
        "laugh" to "emotion_laugh",
        "chuckle" to "emotion_chuckle",
        "sigh" to "emotion_sigh",
        "hmm" to "emotion_hmm",
        "gasp" to "emotion_gasp",
        "snort" to "emotion_snort"
    )

    /** Returns false if the tag/resource cannot be played. Callback runs after playback. */
    fun play(tag: String, onComplete: (() -> Unit)? = null): Boolean {
        val resourceName = resourceNames[tag] ?: return false
        val resourceId = appContext.resources.getIdentifier(resourceName, "raw", appContext.packageName)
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
                        releaseOnce(prepared)
                        return@setOnPreparedListener
                    }
                    prepared.start()
                    val stop = Runnable {
                        if (activePlayer === prepared) finish(prepared, notify = true)
                    }
                    stopTask = stop
                    // Source recordings may contain several takes; cap a reaction at 2.4 seconds.
                    main.postDelayed(stop, 2_400L)
                }
                setOnCompletionListener { completed ->
                    if (activePlayer === completed) finish(completed, notify = true)
                    else releaseOnce(completed)
                }
                setOnErrorListener { failed, _, _ ->
                    if (activePlayer === failed) finish(failed, notify = true)
                    else releaseOnce(failed)
                    true
                }
            }
            activePlayer = player
            completion = onComplete
            player.prepareAsync()
            true
        } catch (_: Exception) {
            stop()
            false
        }
    }

    private fun finish(player: MediaPlayer, notify: Boolean) {
        if (activePlayer !== player) return
        activePlayer = null
        stopTask?.let(main::removeCallbacks)
        stopTask = null
        releaseOnce(player)
        val callback = if (notify) completion else null
        completion = null
        callback?.invoke()
    }

    private fun releaseOnce(player: MediaPlayer) {
        val shouldRelease = synchronized(releasedPlayers) {
            if (releasedPlayers.containsKey(player)) {
                false
            } else {
                releasedPlayers[player] = true
                true
            }
        }
        if (shouldRelease) runCatching { player.release() }
    }

    /** Stops immediately and intentionally does not invoke the completion callback. */
    fun stop() {
        stopTask?.let(main::removeCallbacks)
        stopTask = null
        val player = activePlayer
        activePlayer = null
        completion = null
        if (player != null) {
            try {
                if (player.isPlaying) player.stop()
            } catch (_: IllegalStateException) {
                // Player may still be preparing.
            } finally {
                releaseOnce(player)
            }
        }
    }

    fun release() = stop()
}
