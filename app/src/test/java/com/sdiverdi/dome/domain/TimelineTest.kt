package com.sdiverdi.dome.domain

import com.sdiverdi.dome.data.Area
import com.sdiverdi.dome.data.Item
import com.sdiverdi.dome.data.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class TimelineTest {
    private val zone = ZoneId.of("America/Los_Angeles")
    private val now = ZonedDateTime.of(2026, 12, 20, 10, 0, 0, 0, zone)

    private fun at(day: Int, hour: Int) = ZonedDateTime.of(2026, 12, day, hour, 0, 0, 0, zone).toInstant()

    private fun task(title: String, due: java.time.Instant, area: Area = Area.PERSONAL) = Item(
        kind = Kind.TASK, title = title, area = area, dueAt = due,
        sourceText = title, createdAt = now.toInstant(), updatedAt = now.toInstant(),
    )

    private fun event(title: String, start: java.time.Instant, end: java.time.Instant?) = Item(
        kind = Kind.EVENT, title = title, area = Area.PERSONAL, startAt = start, endAt = end,
        sourceText = title, createdAt = now.toInstant(), updatedAt = now.toInstant(),
    )

    @Test fun momentEventStaysUnderNowBriefly() {
        val dropOff = event("Drop-off", at(20, 10).minusSeconds(10 * 60), null)
        assertEquals(Section.NOW, buildTimeline(listOf(dropOff), now).single().section)
        val earlier = event("Earlier", at(20, 10).minusSeconds(20 * 60), null)
        assertTrue(buildTimeline(listOf(earlier), now).isEmpty())
        val later = event("Later", at(21, 8), null)
        assertEquals(Section.TOMORROW, buildTimeline(listOf(later), now).single().section)
    }

    @Test fun groupsAndSorts() {
        val items = listOf(
            task("later", at(25, 9)),
            task("today late", at(20, 17)),
            task("overdue", at(19, 17)),
            event("meeting now", at(20, 9), at(20, 11)),
            event("finished", at(20, 8), at(20, 9)),
            task("today early", at(20, 12)),
            task("tomorrow", at(21, 9)),
        )
        val timeline = buildTimeline(items, now).associate { s -> s.section to s.items.map { it.title } }
        assertEquals(
            mapOf(
                Section.OVERDUE to listOf("overdue"),
                Section.NOW to listOf("meeting now"),
                Section.TODAY to listOf("today early", "today late"),
                Section.TOMORROW to listOf("tomorrow"),
                Section.LATER to listOf("later"),
            ),
            timeline,
        )
    }

    @Test fun doneGroupedByCompletionDay() {
        val items = listOf(
            task("yesterday", at(19, 9)).copy(doneAt = at(19, 9)),
            task("today early", at(20, 9)).copy(doneAt = at(20, 8)),
            task("today late", at(20, 9)).copy(doneAt = at(20, 9)),
        )
        assertEquals(
            listOf("Today" to listOf("today late", "today early"), "Yesterday" to listOf("yesterday")),
            buildDoneList(items, now).map { g -> g.label to g.items.map { it.title } },
        )
    }

    @Test fun undatedTasksGoToAnytimeOldestFirst() {
        val items = listOf(
            task("newer", at(20, 9)).copy(dueAt = null, createdAt = at(19, 9)),
            task("older", at(20, 9)).copy(dueAt = null, createdAt = at(1, 9)),
            task("dated", at(20, 12)),
        )
        val timeline = buildTimeline(items, now)
        assertEquals(Section.ANYTIME, timeline.last().section)
        assertEquals(listOf("older", "newer"), timeline.last().items.map { it.title })
    }

    @Test fun ageOfUndatedItems() {
        val today = now.toLocalDate()
        assertEquals("added today", Format.age(today, today))
        assertEquals("added yesterday", Format.age(today.minusDays(1), today))
        assertEquals("added 5 days ago", Format.age(today.minusDays(5), today))
        assertEquals("added 3 weeks ago", Format.age(today.minusDays(21), today))
    }

    @Test fun doneItemsAreHidden() {
        val items = listOf(task("done", at(20, 12)).copy(doneAt = now.toInstant()))
        assertEquals(emptyList<TimelineSection>(), buildTimeline(items, now))
    }
}
