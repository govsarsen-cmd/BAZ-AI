package com.bazassistant.app.commands

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject

data class LocalReminder(
    val id: Int,
    val message: String,
    val triggerAtMillis: Long
)

/** Inexact allow-while-idle reminders; no exact-alarm permission is required. */
class LocalReminderScheduler(context: Context) {
    private val appContext = context.applicationContext

    fun scheduleAfter(seconds: Long, messageRaw: String): LocalReminder? {
        val message = messageRaw.trim().take(MAX_MESSAGE_LENGTH)
        if (message.isBlank() || seconds !in 5L..MAX_DELAY_SECONDS) return null
        val reminders = LocalReminderRepository.list(appContext).toMutableList()
        var id = (System.currentTimeMillis() % Int.MAX_VALUE).toInt().coerceAtLeast(1)
        while (reminders.any { it.id == id }) {
            id = if (id == Int.MAX_VALUE) 1 else id + 1
        }
        val reminder = LocalReminder(id, message, System.currentTimeMillis() + seconds * 1_000L)
        reminders += reminder
        if (!schedule(appContext, reminder)) {
            reminders.removeAll { it.id == reminder.id }
            LocalReminderRepository.save(appContext, reminders)
            return null
        }
        LocalReminderRepository.save(appContext, reminders)
        return reminder
    }

    fun list(): List<LocalReminder> = LocalReminderRepository.list(appContext)

    fun cancel(id: Int): Boolean {
        val reminders = LocalReminderRepository.list(appContext).toMutableList()
        val removed = reminders.removeAll { it.id == id }
        if (removed) {
            cancelAlarm(appContext, id)
            LocalReminderRepository.save(appContext, reminders)
        }
        return removed
    }

    companion object {
        internal const val ACTION_FIRE = "com.bazassistant.app.action.FIRE_REMINDER"
        internal const val EXTRA_ID = "reminder_id"
        internal const val CHANNEL_ID = "baz_reminders"
        private const val MAX_MESSAGE_LENGTH = 180
        private const val MAX_DELAY_SECONDS = 24L * 60L * 60L

        internal fun schedule(context: Context, reminder: LocalReminder): Boolean {
            val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return false
            val intent = Intent(context, ReminderReceiver::class.java)
                .setAction(ACTION_FIRE)
                .putExtra(EXTRA_ID, reminder.id)
            val pending = PendingIntent.getBroadcast(
                context,
                reminder.id,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            return try {
                alarmManager.setAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    reminder.triggerAtMillis,
                    pending
                )
                true
            } catch (_: Exception) {
                pending.cancel()
                false
            }
        }

        internal fun cancelAlarm(context: Context, id: Int) {
            val intent = Intent(context, ReminderReceiver::class.java)
                .setAction(ACTION_FIRE)
                .putExtra(EXTRA_ID, id)
            val pending = PendingIntent.getBroadcast(
                context,
                id,
                intent,
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
            ) ?: return
            val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
            alarmManager?.cancel(pending)
            pending.cancel()
        }

        internal fun ensureChannel(context: Context): NotificationManager {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "Напоминания БАЗ",
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply { description = "Локальные напоминания, созданные голосом" }
                manager.createNotificationChannel(channel)
            }
            return manager
        }
    }
}

internal object LocalReminderRepository {
    private const val PREFS = "baz_local_reminders"
    private const val KEY_ITEMS = "items_json"

    @Synchronized
    fun list(context: Context): List<LocalReminder> = runCatching {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val array = JSONArray(prefs.getString(KEY_ITEMS, "[]") ?: "[]")
        (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            val id = item.optInt("id", -1)
            val message = item.optString("message").trim()
            val triggerAt = item.optLong("triggerAt", 0L)
            if (id <= 0 || message.isBlank() || triggerAt <= 0L) null
            else LocalReminder(id, message, triggerAt)
        }
    }.getOrDefault(emptyList())

    @Synchronized
    fun save(context: Context, reminders: List<LocalReminder>) {
        val array = JSONArray()
        reminders.forEach { reminder ->
            array.put(JSONObject()
                .put("id", reminder.id)
                .put("message", reminder.message)
                .put("triggerAt", reminder.triggerAtMillis))
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_ITEMS, array.toString())
            .apply()
    }

    @Synchronized
    fun remove(context: Context, id: Int): LocalReminder? {
        val items = list(context).toMutableList()
        val item = items.firstOrNull { it.id == id } ?: return null
        items.removeAll { it.id == id }
        save(context, items)
        return item
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != LocalReminderScheduler.ACTION_FIRE) return
        val id = intent.getIntExtra(LocalReminderScheduler.EXTRA_ID, -1)
        if (id <= 0) return
        val reminder = LocalReminderRepository.remove(context, id) ?: return

        val manager = LocalReminderScheduler.ensureChannel(context)
        val notification = Notification.Builder(context, LocalReminderScheduler.CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("БАЗ · Напоминание")
            .setContentText(reminder.message)
            .setStyle(Notification.BigTextStyle().bigText(reminder.message))
            .setAutoCancel(true)
            .setCategory(Notification.CATEGORY_REMINDER)
            .build()
        runCatching { manager.notify(id, notification) }
    }
}

class ReminderBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return
        LocalReminderRepository.list(context).forEach { reminder ->
            LocalReminderScheduler.schedule(context, reminder)
        }
    }
}
