package com.sdiverdi.dome.domain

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

class PlannerTest {
    private val zone = ZoneId.of("America/Los_Angeles")
    private val now = ZonedDateTime.of(2026, 12, 20, 10, 0, 0, 0, zone)

    private fun at(day: Int, hour: Int, minute: Int = 0) =
        ZonedDateTime.of(2026, 12, day, hour, minute, 0, 0, zone).toInstant()

    private fun task(title: String, due: Instant?, estimate: Int? = null, created: Instant = at(1, 9)) = Item(
        kind = Kind.TASK, title = title, area = Area.PERSONAL, dueAt = due, estimateMin = estimate,
        sourceText = title, createdAt = created, updatedAt = created,
    )

    private fun event(title: String, start: Instant, end: Instant) = Item(
        kind = Kind.EVENT, title = title, area = Area.PERSONAL, startAt = start, endAt = end,
        sourceText = title, createdAt = at(1, 9), updatedAt = at(1, 9),
    )

    @Test fun emptyListSuggestsNothing() {
        assertNull(Planner.nextUp(emptyList(), now).suggestion)
    }

    @Test fun overdueComesFirst() {
        val r = Planner.nextUp(listOf(task("later", at(20, 15)), task("late", at(19, 17))), now)
        assertEquals("late", r.suggestion?.title)
        assertTrue(r.reason, r.reason.startsWith("Overdue"))
        assertEquals(listOf("later"), r.then.map { it.title })
    }

    @Test fun longTaskWithEarlierLatestStartWinsOverEarlierDeadline() {
        // "report" is due later but needs 4h, so it must start at 13:00; "email" can start as late as 15:45.
        val r = Planner.nextUp(listOf(task("email", at(20, 16)), task("report", at(20, 17), estimate = 240)), now)
        assertEquals("report", r.suggestion?.title)
        assertTrue(r.reason, r.reason.contains("Start by 1 PM"))
    }

    @Test fun picksTaskThatFitsBeforeNextEvent() {
        val items = listOf(
            event("standup", at(20, 10, 30), at(20, 11)),
            task("big", at(20, 17), estimate = 120),
            task("small", at(20, 18), estimate = 20),
        )
        val r = Planner.nextUp(items, now)
        assertEquals("small", r.suggestion?.title)
        assertEquals("standup", r.nextEvent?.title)
        assertTrue(r.reason, r.reason.contains("fits in the 30m before standup"))
    }

    @Test fun suggestsMostUrgentWhenNothingFits() {
        val items = listOf(event("standup", at(20, 10, 10), at(20, 11)), task("big", at(20, 17), estimate = 120))
        val r = Planner.nextUp(items, now)
        assertEquals("big", r.suggestion?.title)
        assertTrue(r.reason, r.reason.contains("may not finish"))
    }

    @Test fun currentEventIsShownAndFreeTimeStartsAfterIt() {
        val items = listOf(
            event("meeting", at(20, 9, 30), at(20, 10, 30)),
            event("lunch", at(20, 12), at(20, 13)),
            task("big", at(20, 17), estimate = 120),
            task("medium", at(20, 18), estimate = 60),
        )
        val r = Planner.nextUp(items, now)
        assertEquals("meeting", r.current?.title)
        // After the meeting there are 90 min before lunch: "big" doesn't fit, "medium" does.
        assertEquals("medium", r.suggestion?.title)
    }

    @Test fun anytimeAfterDatedOldestFirst() {
        val items = listOf(
            task("new idea", null, created = at(19, 9)),
            task("old idea", null, created = at(2, 9)),
            task("dated", at(25, 9)),
        )
        val r = Planner.nextUp(items, now)
        assertEquals("dated", r.suggestion?.title)
        assertEquals(emptyList<String>(), r.then.map { it.title })
        val anytimeOnly = Planner.nextUp(items.filter { it.dueAt == null }, now)
        assertEquals("old idea", anytimeOnly.suggestion?.title)
        assertTrue(anytimeOnly.reason, anytimeOnly.reason.contains("Anytime"))
    }

    @Test fun onlyNext12HoursAreListed() {
        val items = listOf(
            task("first", at(20, 11)),
            task("tonight", at(20, 21, 59)),
            task("tomorrow", at(21, 9)),
            task("someday", null),
            event("soon", at(20, 20), at(20, 21)),
        )
        val r = Planner.nextUp(items, now)
        assertEquals("first", r.suggestion?.title)
        assertEquals(listOf("tonight"), r.then.map { it.title })
        assertEquals("soon", r.nextEvent?.title)

        val farEvent = Planner.nextUp(listOf(event("far", at(21, 9), at(21, 10)), task("t", at(25, 9))), now)
        assertNull(farEvent.nextEvent)
        assertEquals("t", farEvent.suggestion?.title)
        assertTrue(farEvent.reason, !farEvent.reason.contains("far"))
    }

    @Test fun snoozedTasksAreSkipped() {
        val items = listOf(task("snoozed", at(19, 9)).copy(snoozedUntil = at(20, 11)), task("other", at(21, 9)))
        assertEquals("other", Planner.nextUp(items, now).suggestion?.title)
    }
}
