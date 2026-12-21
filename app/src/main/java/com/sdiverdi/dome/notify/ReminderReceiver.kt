package com.sdiverdi.dome.notify

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.sdiverdi.dome.DoMeApp
import kotlinx.coroutines.launch

/** Handles the reminder alarm, notification buttons, and re-arming after a reboot or update. */
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val container = (context.applicationContext as DoMeApp).container
        val reminders = container.reminders
        val itemId = intent.getStringExtra(ReminderScheduler.EXTRA_ITEM)
        val pending = goAsync()
        container.appScope.launch {
            try {
                when (intent.action) {
                    ReminderScheduler.ACTION_DONE -> itemId?.let { id ->
                        container.itemDao.get(id)?.takeIf { it.doneAt == null }?.let { item ->
                            val now = container.clock.instant()
                            container.itemDao.upsert(item.copy(doneAt = now, updatedAt = now))
                        }
                        reminders.cancel(id)
                    }
                    ReminderScheduler.ACTION_SNOOZE -> itemId?.let(reminders::snooze)
                    ReminderScheduler.ACTION_SNOOZED -> itemId?.let { id ->
                        container.itemDao.get(id)?.takeIf { it.doneAt == null }?.let { reminders.post(it) }
                    }
                    // CHECK, BOOT_COMPLETED, MY_PACKAGE_REPLACED
                    else -> Unit
                }
                reminders.check()
            } finally {
                pending.finish()
            }
        }
    }
}
