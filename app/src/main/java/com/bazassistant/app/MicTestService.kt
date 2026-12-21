package com.bazassistant.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import androidx.core.content.ContextCompat
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import kotlin.math.sqrt

/**
 * Stage 1 diagnostic service.
 * It captures microphone samples only to calculate RMS/peak levels. It never saves or transmits audio.
 * The user explicitly starts it from MainActivity and can stop it from the persistent notification.
 */
class MicTestService : Service() {
    companion object {
        const val ACTION_START = "com.bazassistant.app.action.START_MIC_TEST"
        const val ACTION_STOP = "com.bazassistant.app.action.STOP_MIC_TEST"

        const val PREFS_NAME = "baz_stage1_state"
        const val PREF_RUNNING = "mic_test_running"
        const val PREF_LAST_HEARTBEAT = "last_heartbeat_wall_ms"
        const val PREF_STARTED_AT = "started_at_wall_ms"

        private const val CHANNEL_ID = "baz_mic_test"
        private const val NOTIFICATION_ID = 4101
        private const val SAMPLE_RATE = 16_000
        private const val HEARTBEAT_INTERVAL_MS = 60_000L
        private const val WAKE_LOCK_TIMEOUT_MS = 9L * 60L * 60L * 1000L
        private const val MAX_HEARTBEAT_AGE_MS = 3L * 60L * 1000L

        /** Ignore stale persisted state if Android killed the service without onDestroy. */
        fun isRunning(context: Context): Boolean {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            if (!prefs.getBoolean(PREF_RUNNING, false)) return false
            val heartbeat = prefs.getLong(PREF_LAST_HEARTBEAT, 0L)
            val age = System.currentTimeMillis() - heartbeat
            val fresh = heartbeat > 0L && age <= MAX_HEARTBEAT_AGE_MS
            if (!fresh) prefs.edit().putBoolean(PREF_RUNNING, false).apply()
            return fresh
        }
    }

    @Volatile
    private var isCapturing = false

    @Volatile
    private var stopRequested = false

    private var audioRecord: AudioRecord? = null
    private var captureThread: Thread? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopCapture("USER_STOP")
                stopSelf(startId)
                return START_NOT_STICKY
            }
            ACTION_START, null -> {
                try {
                    startAsForeground()
                    startCaptureIfNeeded()
                } catch (e: Exception) {
                    MicTestLog.append(this, "START_ERROR type=${e.javaClass.simpleName} message=${safeMessage(e)}")
                    stopCapture("START_ERROR")
                    updateRunningState(false)
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf(startId)
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun startAsForeground() {
        createNotificationChannel()
        val notification = buildNotification("Микрофонный тест активен. Аудио не сохраняется.")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun startCaptureIfNeeded() {
        if (isCapturing) return
        if (ContextCompat.checkSelfPermission(this, android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            throw SecurityException("Нет разрешения на запись аудио.")
        }

        val minBufferBytes = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBufferBytes <= 0) {
            throw IllegalStateException("AudioRecord.getMinBufferSize returned $minBufferBytes")
        }

        val bufferBytes = maxOf(minBufferBytes * 2, SAMPLE_RATE / 2 * 2)
        val recorder = AudioRecord(
            MediaRecorder.AudioSource.MIC,
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            bufferBytes
        )

        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            throw IllegalStateException("AudioRecord did not initialize")
        }

        try {
            recorder.startRecording()
            if (recorder.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                throw IllegalStateException("AudioRecord did not enter RECORDSTATE_RECORDING")
            }
        } catch (error: Exception) {
            // The recorder is not assigned to the service field until startup succeeds.
            // Release the local instance here so a failed start cannot leak the mic resource.
            runCatching { recorder.release() }
            throw error
        }

        audioRecord = recorder
        stopRequested = false
        isCapturing = true
        acquireWakeLock()

        val now = System.currentTimeMillis()
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
            .putBoolean(PREF_RUNNING, true)
            .putLong(PREF_STARTED_AT, now)
            .putLong(PREF_LAST_HEARTBEAT, now)
            .apply()

        MicTestLog.append(
            this,
            "START sample_rate=$SAMPLE_RATE channels=1 format=PCM_16BIT buffer_bytes=$bufferBytes " +
                "wake_lock=PARTIAL timeout_ms=$WAKE_LOCK_TIMEOUT_MS audio_saved=false"
        )
        updateNotification("Тест идёт. Последний сигнал будет записан в журнал.")

        captureThread = Thread({ captureLoop(recorder, bufferBytes) }, "BAZ-MicTest-Capture").apply {
            isDaemon = true
            start()
        }
    }

    private fun acquireWakeLock() {
        val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$packageName:MicTest").apply {
            setReferenceCounted(false)
            acquire(WAKE_LOCK_TIMEOUT_MS)
        }
    }

    private fun captureLoop(recorder: AudioRecord, bufferBytes: Int) {
        val samples = ShortArray(maxOf(512, bufferBytes / 2))
        var totalFrames = 0L
        var lastHeartbeat = SystemClock.elapsedRealtime()
        var sumSquares = 0.0
        var measuredSamples = 0L
        var peak = 0

        try {
            while (isCapturing && !stopRequested) {
                val count = recorder.read(samples, 0, samples.size, AudioRecord.READ_BLOCKING)
                if (count > 0) {
                    totalFrames += count
                    for (i in 0 until count) {
                        val value = samples[i].toInt()
                        val absolute = kotlin.math.abs(value)
                        if (absolute > peak) peak = absolute
                        sumSquares += value.toDouble() * value.toDouble()
                    }
                    measuredSamples += count

                    val elapsed = SystemClock.elapsedRealtime()
                    if (elapsed - lastHeartbeat >= HEARTBEAT_INTERVAL_MS) {
                        val rms = if (measuredSamples > 0) sqrt(sumSquares / measuredSamples) else 0.0
                        val wallTime = System.currentTimeMillis()
                        MicTestLog.append(
                            this,
                            "HEARTBEAT elapsed_ms=$elapsed frames=$totalFrames rms=${rms.toInt()} peak=$peak audio_saved=false"
                        )
                        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
                            .putLong(PREF_LAST_HEARTBEAT, wallTime)
                            .apply()
                        updateNotification("Микрофон активен. Последний heartbeat: ${wallTime / 1000}")

                        lastHeartbeat = elapsed
                        sumSquares = 0.0
                        measuredSamples = 0L
                        peak = 0
                    }
                } else if (count < 0) {
                    MicTestLog.append(this, "READ_ERROR code=$count frames=$totalFrames")
                    stopRequested = true
                    break
                }
            }
        } catch (e: Exception) {
            MicTestLog.append(this, "CAPTURE_EXCEPTION type=${e.javaClass.simpleName} message=${safeMessage(e)}")
            stopRequested = true
        } finally {
            if (stopRequested) {
                android.os.Handler(mainLooper).post {
                    if (isCapturing) {
                        stopCapture("CAPTURE_LOOP_ENDED")
                        stopSelf()
                    }
                }
            }
        }
    }

    private fun stopCapture(reason: String) {
        if (!isCapturing && audioRecord == null) return
        stopRequested = true
        isCapturing = false

        val recorder = audioRecord
        audioRecord = null
        try {
            if (recorder?.recordingState == AudioRecord.RECORDSTATE_RECORDING) recorder.stop()
        } catch (_: Exception) {
        }

        val thread = captureThread
        captureThread = null
        if (thread != null && thread !== Thread.currentThread()) {
            try {
                thread.join(1_500)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }

        try {
            recorder?.release()
        } catch (_: Exception) {
        }

        try {
            wakeLock?.let { if (it.isHeld) it.release() }
        } catch (_: Exception) {
        }
        wakeLock = null

        updateRunningState(false)
        MicTestLog.append(this, "STOP reason=$reason audio_saved=false")
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    private fun updateRunningState(running: Boolean) {
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
            .putBoolean(PREF_RUNNING, running)
            .apply()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "BAZ — тест микрофона",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Постоянное уведомление во время добровольного теста микрофона"
                setShowBadge(false)
            }
            (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
                .createNotificationChannel(channel)
        }
    }

    private fun buildNotification(message: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val openPendingIntent = PendingIntent.getActivity(
            this,
            100,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = Intent(this, MicTestService::class.java).setAction(ACTION_STOP)
        val stopPendingIntent = PendingIntent.getService(
            this,
            101,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("BAZ — тест микрофона")
            .setContentText(message)
            .setContentIntent(openPendingIntent)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(null, "Остановить", stopPendingIntent).build())
            .build()
    }

    private fun updateNotification(message: String) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIFICATION_ID, buildNotification(message))
    }

    private fun safeMessage(error: Exception): String =
        (error.message ?: "no_message").replace('\n', ' ').take(120)

    override fun onDestroy() {
        stopCapture("SERVICE_DESTROYED")
        super.onDestroy()
    }
}
