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
        var candidate: MediaPlayer? = null
        return try {
            val uri = Uri.parse("android.resource://${appContext.packageName}/$resourceId")
            val player = MediaPlayer().also { candidate = it }
            player.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            // Keep a local owner until all synchronous setup calls have succeeded. If
            // setDataSource or listener registration throws, the candidate is still released.
            player.setDataSource(appContext, uri)
            player.setOnPreparedListener { prepared ->
                if (activePlayer !== prepared) {
                    releaseOnce(prepared)
                    return@setOnPreparedListener
                }
                try {
                    prepared.start()
                } catch (_: Exception) {
                    finish(prepared, notify = true)
                    return@setOnPreparedListener
                }
                val stop = Runnable {
                    if (activePlayer === prepared) finish(prepared, notify = true)
                }
                stopTask = stop
                // Source recordings may contain several takes; cap a reaction at 2.4 seconds.
                main.postDelayed(stop, 2_400L)
            }
            player.setOnCompletionListener { completed ->
                if (activePlayer === completed) finish(completed, notify = true)
                else releaseOnce(completed)
            }
            player.setOnErrorListener { failed, _, _ ->
                if (activePlayer === failed) finish(failed, notify = true)
                else releaseOnce(failed)
                true
            }

            activePlayer = player
            completion = onComplete
            candidate = null // Ownership has moved to activePlayer/its lifecycle callbacks.
            player.prepareAsync()
            true
        } catch (_: Exception) {
            candidate?.let(::releaseOnce)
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
        if (callback != null) runCatching(callback)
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
