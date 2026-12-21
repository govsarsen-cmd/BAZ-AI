package com.bazassistant.app.music

import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.SystemClock
import com.bazassistant.app.commands.ParameterCommand

sealed interface MediaCommandResult {
    data class Success(val message: String) : MediaCommandResult
    data class Unavailable(val message: String) : MediaCommandResult
}

/**
 * Controls only sessions exposed by Android after the user enables BAZ's
 * notification-listener access. It never injects input into another app.
 */
class ExternalMediaController(private val context: Context) {
    fun execute(command: ParameterCommand): MediaCommandResult {
        if (!hasNotificationAccess()) {
            return MediaCommandResult.Unavailable(
                "Чтобы управлять сторонним плеером, разреши БАЗ доступ к уведомлениям в настройках Android."
            )
        }
        val controller = activeController()
            ?: return MediaCommandResult.Unavailable("Сейчас не найден активный медиаплеер.")
        val state = controller.playbackState
            ?: return MediaCommandResult.Unavailable("Плеер не сообщил состояние воспроизведения.")
        val actions = state.actions

        return try {
            when (command) {
            is ParameterCommand.SeekRelative -> {
                if (actions and PlaybackState.ACTION_SEEK_TO == 0L) {
                    return MediaCommandResult.Unavailable("Этот плеер не поддерживает перемотку.")
                }
                val duration = controller.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION)
                    ?.takeIf { it > 0L } ?: Long.MAX_VALUE
                val estimated = estimatePosition(state)
                val target = (estimated + command.seconds * 1_000L).coerceIn(0L, duration)
                controller.transportControls.seekTo(target)
                MediaCommandResult.Success(
                    if (command.seconds >= 0) "Перематываю вперёд на ${command.seconds} секунд."
                    else "Перематываю назад на ${-command.seconds} секунд."
                )
            }
            is ParameterCommand.SeekAbsolute -> {
                if (actions and PlaybackState.ACTION_SEEK_TO == 0L) {
                    return MediaCommandResult.Unavailable("Этот плеер не поддерживает перемотку.")
                }
                val duration = controller.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION)
                    ?.takeIf { it > 0L } ?: Long.MAX_VALUE
                controller.transportControls.seekTo(command.milliseconds.coerceIn(0L, duration))
                MediaCommandResult.Success("Перематываю на ${command.milliseconds / 1000} секунд.")
            }
            is ParameterCommand.MediaSpeedSet -> {
                if (Build.VERSION.SDK_INT < 29 ||
                    actions and PlaybackState.ACTION_SET_PLAYBACK_SPEED == 0L) {
                    return MediaCommandResult.Unavailable("Этот плеер не поддерживает изменение скорости.")
                }
                controller.transportControls.setPlaybackSpeed(command.factor)
                MediaCommandResult.Success("Скорость воспроизведения: ${command.factor}×.")
            }
            is ParameterCommand.TtsRateSet ->
                MediaCommandResult.Unavailable("Скорость речи БАЗ обрабатывается отдельно.")
            }
        } catch (_: SecurityException) {
            MediaCommandResult.Unavailable("Доступ к медиаплееру изменился. Проверь разрешение на доступ к уведомлениям.")
        } catch (_: Exception) {
            MediaCommandResult.Unavailable("Не удалось выполнить команду медиаплеера.")
        }
    }

    private fun estimatePosition(state: PlaybackState): Long {
        val elapsed = (SystemClock.elapsedRealtime() - state.lastPositionUpdateTime).coerceAtLeast(0L)
        val estimated = state.position + (elapsed * state.playbackSpeed).toLong()
        return estimated.coerceAtLeast(0L)
    }

    private fun activeController(): MediaController? = runCatching {
        val manager = context.getSystemService(MediaSessionManager::class.java)
        val component = ComponentName(context, BazNotificationListenerService::class.java)
        val controllers = manager.getActiveSessions(component)
        controllers.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: controllers.firstOrNull()
    }.getOrNull()

    private fun hasNotificationAccess(): Boolean = runCatching {
        val enabled = android.provider.Settings.Secure.getString(
            context.contentResolver,
            "enabled_notification_listeners"
        ).orEmpty()
        enabled.split(':').any { ComponentName.unflattenFromString(it)?.packageName == context.packageName }
    }.getOrDefault(false)
}
