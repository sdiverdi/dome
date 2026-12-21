package com.sdiverdi.dome.notify

import com.sdiverdi.dome.data.Item
import com.sdiverdi.dome.data.Kind
import com.sdiverdi.dome.domain.Planner
import java.time.Duration
import java.time.Instant

/** A notification due for an item at [at]. [key] identifies it, so it is posted only once. */
data class Reminder(val item: Item, val at: Instant) {
    val key: String get() = "${item.id}@${at.toEpochMilli()}"
}

/** When items notify. Pure, so it is unit-tested. */
object Reminders {
    /** Events notify this long before they start. */
    val EVENT_LEAD: Duration = Duration.ofMinutes(10)
    /** An alarm may fire this much early and still count. */
    val EARLY: Duration = Duration.ofSeconds(30)
    /** Reminders for items whose time is longer ago than this are skipped (e.g. after the phone was off). */
    val STALE: Duration = Duration.ofHours(1)

    /**
     * An event's reminder is [EVENT_LEAD] before it starts; a task's is its latest start, the due
     * time minus its estimate (or the default estimate). Undated tasks and done items have none.
     */
    fun reminderFor(item: Item): Reminder? {
        if (item.doneAt != null) return null
        val at = when (item.kind) {
            Kind.EVENT -> item.startAt?.minus(EVENT_LEAD)
            Kind.TASK -> item.dueAt?.minus(Duration.ofMinutes((item.estimateMin ?: Planner.DEFAULT_ESTIMATE_MIN).toLong()))
        } ?: return null
        return Reminder(item, at)
    }

    /** Reminders to post now: their time has come, the item isn't long past, and they weren't posted yet. */
    fun dueNow(items: List<Item>, now: Instant, posted: Set<String>): List<Reminder> =
        items.mapNotNull(::reminderFor).filter { r ->
            !r.at.isAfter(now.plus(EARLY)) && r.item.anchor!!.isAfter(now.minus(STALE)) && r.key !in posted
        }

    /** When the next reminder after [now] is due, for the alarm. */
    fun next(items: List<Item>, now: Instant, posted: Set<String>): Instant? =
        items.mapNotNull(::reminderFor)
            .filter { it.at.isAfter(now.plus(EARLY)) && it.key !in posted }
            .minOfOrNull { it.at }
}
