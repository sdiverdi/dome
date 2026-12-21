package com.sdiverdi.dome.notify

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.sdiverdi.dome.MainActivity
import com.sdiverdi.dome.R
import com.sdiverdi.dome.data.Item
import com.sdiverdi.dome.data.ItemDao
import com.sdiverdi.dome.data.Kind
import com.sdiverdi.dome.domain.Format
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Clock
import java.time.Duration
import java.time.Instant

/**
 * Posts reminder notifications and keeps one exact alarm set for the next one. [check] is
 * idempotent: it posts whatever is due and not yet posted, then re-arms the alarm. It runs
 * whenever items change, when the alarm fires, and after a reboot or app update.
 */
class ReminderScheduler(
    private val context: Context,
    private val itemDao: ItemDao,
    private val clock: Clock,
) {
    private val prefs = context.getSharedPreferences("reminders", Context.MODE_PRIVATE)
    private val alarms = context.getSystemService(AlarmManager::class.java)
    private val notifications = NotificationManagerCompat.from(context)
    private val mutex = Mutex()

    init {
        val channel = NotificationChannel(CHANNEL, "Reminders", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Events about to start and tasks it's time to begin"
        }
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    suspend fun check() = mutex.withLock {
        val now = clock.instant()
        val open = itemDao.getOpen()
        var posted = prefs.getStringSet(KEY_POSTED, emptySet())!!.toMutableSet()

        for (r in Reminders.dueNow(open, now, posted)) {
            post(r.item, now)
            posted += r.key
        }
        // Forget keys more than two days old.
        val cutoff = now.minus(Duration.ofDays(2)).toEpochMilli()
        posted = posted.filterTo(mutableSetOf()) { (it.substringAfter('@').toLongOrNull() ?: 0) > cutoff }
        prefs.edit().putStringSet(KEY_POSTED, posted).apply()

        // Notifications for items that are no longer open (done or deleted elsewhere) go away.
        val openIds = open.map { it.id }.toSet()
        context.getSystemService(NotificationManager::class.java).activeNotifications
            .filter { it.tag != null && it.tag !in openIds }
            .forEach { notifications.cancel(it.tag, NOTIFICATION_ID) }

        val next = Reminders.next(open, now, posted)
        val check = alarmIntent(Intent(context, ReminderReceiver::class.java).setAction(ACTION_CHECK), 0)
        if (next == null) alarms.cancel(check) else setAlarm(next, check)
    }

    /** Shows [item]'s notification again in 10 minutes. */
    fun snooze(itemId: String) {
        notifications.cancel(itemId, NOTIFICATION_ID)
        val intent = Intent(context, ReminderReceiver::class.java).setAction(ACTION_SNOOZED).putExtra(EXTRA_ITEM, itemId)
        setAlarm(clock.instant().plus(SNOOZE), alarmIntent(intent, itemId.hashCode()))
    }

    fun cancel(itemId: String) = notifications.cancel(itemId, NOTIFICATION_ID)

    fun post(item: Item, now: Instant = clock.instant()) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
        ) return
        val zone = clock.zone
        val text = when (item.kind) {
            Kind.EVENT -> {
                val start = item.startAt!!
                val mins = Duration.between(now, start).toMinutes()
                val time = Format.time(start, zone) + (item.endAt?.let { " – " + Format.time(it, zone) } ?: "")
                if (mins > 0) "In $mins min · $time" else "Now · $time"
            }
            Kind.TASK -> {
                val due = "Due " + Format.time(item.dueAt!!, zone)
                listOfNotNull(due, item.estimateMin?.let { "~" + Format.estimate(it) }, "time to start").joinToString(" · ")
            }
        }
        val open = PendingIntent.getActivity(
            context, item.id.hashCode(),
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val builder = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle(item.title)
            .setContentText(text)
            .setCategory(if (item.kind == Kind.EVENT) NotificationCompat.CATEGORY_EVENT else NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(open)
            .setAutoCancel(true)
        if (item.kind == Kind.TASK) builder.addAction(0, "Done", action(ACTION_DONE, item.id, 1))
        builder.addAction(0, "Snooze 10 min", action(ACTION_SNOOZE, item.id, 2))
        notifications.notify(item.id, NOTIFICATION_ID, builder.build())
    }

    private fun action(action: String, itemId: String, n: Int): PendingIntent =
        PendingIntent.getBroadcast(
            context, itemId.hashCode() * 31 + n,
            Intent(context, ReminderReceiver::class.java).setAction(action).putExtra(EXTRA_ITEM, itemId),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    private fun alarmIntent(intent: Intent, requestCode: Int): PendingIntent =
        PendingIntent.getBroadcast(context, requestCode, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun setAlarm(at: Instant, intent: PendingIntent) {
        val ms = at.toEpochMilli()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms()) {
            alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ms, intent)
        } else {
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ms, intent)
        }
    }

    companion object {
        const val CHANNEL = "reminders"
        const val NOTIFICATION_ID = 1
        const val ACTION_CHECK = "com.sdiverdi.dome.CHECK_REMINDERS"
        const val ACTION_DONE = "com.sdiverdi.dome.DONE"
        const val ACTION_SNOOZE = "com.sdiverdi.dome.SNOOZE"
        const val ACTION_SNOOZED = "com.sdiverdi.dome.SNOOZED"
        const val EXTRA_ITEM = "item"
        val SNOOZE: Duration = Duration.ofMinutes(10)
        private const val KEY_POSTED = "posted"
    }
}
