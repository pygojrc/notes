package dev.islan.notes.device

import android.Manifest
import dev.islan.notes.BuildConfig
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import dev.islan.notes.R
import dev.islan.notes.core.Reminder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

internal const val REMINDER_CHANNEL = "notes-reminders"
private const val NOTICE_ID = 1
private const val ALARM = BuildConfig.APPLICATION_ID + ".REMINDER"

internal class AlarmSlot(private val context: Context, private val request: Int = 0) {
    private val intent = Intent(context, ReminderReceiver::class.java).setAction(ALARM)
    private val manager = requireNotNull(context.getSystemService(AlarmManager::class.java))

    fun current(): PendingIntent? = PendingIntent.getBroadcast(
        context, request, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE
    )

    fun update(at: Long?) {
        if (at == null) {
            current()?.let {
                manager.cancel(it)
                it.cancel()
            }
        } else {
            val operation = PendingIntent.getBroadcast(context, request, intent, PendingIntent.FLAG_IMMUTABLE)
            manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, operation)
        }
    }
}

internal fun reminderNotification(context: Context, id: String): Notification =
    Notification.Builder(context, REMINDER_CHANNEL)
        .setSmallIcon(R.drawable.device_reminder)
        .setCategory(Notification.CATEGORY_REMINDER)
        .setVisibility(Notification.VISIBILITY_SECRET)
        .setContentTitle("小鱼笔记提醒")
        .setContentText("打开应用查看笔记")
        .setOnlyAlertOnce(true)
        .setContentIntent(launchAction(context, noteId = id))
        .setAutoCancel(true)
        .build()

internal fun syncReminders(context: Context, notes: List<Reminder>) {
    val prefs = context.getSharedPreferences("reminder-delivery", Context.MODE_PRIVATE)
    val delivered = prefs.all.mapValues { it.value as Long }
    val now = System.currentTimeMillis()
    val plan = planReminders(notes, now, delivered)
    val manager = requireNotNull(context.getSystemService(NotificationManager::class.java))
    plan.cancel.forEach { manager.cancel(it, NOTICE_ID) }
    val allowed = Device.canNotify(context)
    val next = if (allowed && plan.due.size > 4) minOf(plan.next ?: Long.MAX_VALUE, now + 60000) else plan.next
    AlarmSlot(context).update(next)
    val recorded = plan.retain.toMutableMap()
    if (allowed && plan.due.isNotEmpty() && (Build.VERSION.SDK_INT < 33 ||
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)
    ) {
        manager.createNotificationChannel(
            NotificationChannel(REMINDER_CHANNEL, "本地笔记提醒", NotificationManager.IMPORTANCE_DEFAULT)
        )
        for ((id, time) in plan.due.entries.take(4)) {
            try {
                manager.notify(id, NOTICE_ID, reminderNotification(context, id))
                recorded[id] = time
            } catch (_: SecurityException) {
                break
            }
        }
    }
    if (recorded != delivered) {
        val edit = prefs.edit().clear()
        recorded.forEach { (id, time) -> edit.putLong(id, time) }
        check(edit.commit()) { "无法记录提醒状态" }
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED, Intent.ACTION_TIME_CHANGED, ALARM -> Unit
            else -> return
        }
        val pending = goAsync()
        val application = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try {
                withTimeout(8000) { Device.refresh(application) }
            } catch (_: Exception) {
                Log.w("XiaoyuNotes", "暂时无法刷新本地提醒")
            } finally {
                pending.finish()
            }
        }
    }
}
