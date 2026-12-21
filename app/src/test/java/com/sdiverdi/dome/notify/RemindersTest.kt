package com.sdiverdi.dome.notify

import com.sdiverdi.dome.data.Area
import com.sdiverdi.dome.data.Item
import com.sdiverdi.dome.data.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

class RemindersTest {
    private val zone = ZoneId.of("America/Los_Angeles")
    private fun at(day: Int, hour: Int, minute: Int = 0): Instant = ZonedDateTime.of(2026, 12, day, hour, minute, 0, 0, zone).toInstant()
    private val now = at(20, 10)

    private fun task(title: String, due: Instant?, estimate: Int? = null, done: Boolean = false) = Item(
        kind = Kind.TASK, title = title, area = Area.PERSONAL, dueAt = due, estimateMin = estimate,
        doneAt = if (done) now else null, sourceText = title, createdAt = now, updatedAt = now,
    )
    private fun event(title: String, start: Instant) = Item(
        kind = Kind.EVENT, title = title, area = Area.PERSONAL, startAt = start,
        sourceText = title, createdAt = now, updatedAt = now,
    )

    @Test fun eventTenMinutesBefore() {
        assertEquals(at(20, 14, 50), Reminders.reminderFor(event("Dentist", at(20, 15)))!!.at)
    }

    @Test fun taskAtLatestStart() {
        assertEquals(at(20, 16), Reminders.reminderFor(task("Report", at(20, 17), estimate = 60))!!.at)
        assertEquals(at(20, 16, 45), Reminders.reminderFor(task("Email", at(20, 17)))!!.at)
    }

    @Test fun undatedAndDoneHaveNone() {
        assertNull(Reminders.reminderFor(task("Bike", null)))
        assertNull(Reminders.reminderFor(task("Done", at(20, 17), done = true)))
    }

    @Test fun dueNowOnlyOnceAndNotStale() {
        val soon = event("Soon", at(20, 10, 5))        // reminder 9:55, passed: post
        val later = event("Later", at(20, 15))          // reminder 14:50: not yet
        val stale = task("Yesterday", at(19, 17))       // long overdue: skip
        val items = listOf(soon, later, stale)
        val due = Reminders.dueNow(items, now, emptySet())
        assertEquals(listOf("Soon"), due.map { it.item.title })
        assertTrue(Reminders.dueNow(items, now, setOf(due.single().key)).isEmpty())
        assertEquals(at(20, 14, 50), Reminders.next(items, now, setOf(due.single().key)))
    }

    @Test fun movingAnItemMakesANewReminder() {
        val dentist = event("Dentist", at(20, 10, 5))
        val key = Reminders.reminderFor(dentist)!!.key
        val moved = dentist.copy(startAt = at(20, 10, 8))
        assertEquals(1, Reminders.dueNow(listOf(moved), now, setOf(key)).size)
    }
}
