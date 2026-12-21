package com.sdiverdi.dome.domain

import com.sdiverdi.dome.data.Item
import com.sdiverdi.dome.data.Kind
import java.time.ZonedDateTime

/** An event with no end (a moment, like a drop-off) stays listed under Now this long after it starts. */
val POINT_EVENT_GRACE: java.time.Duration = java.time.Duration.ofMinutes(15)

enum class Section(val label: String) {
    OVERDUE("Overdue"),
    NOW("Now"),
    TODAY("Today"),
    TOMORROW("Tomorrow"),
    LATER("Later"),
    ANYTIME("Anytime"),
}

data class TimelineSection(val section: Section, val items: List<Item>)

/**
 * Groups open items for display. Tasks past their deadline are overdue and stay
 * until dealt with; events that have ended drop off the timeline; tasks with no
 * due date go under Anytime.
 */
fun buildTimeline(items: List<Item>, now: ZonedDateTime): List<TimelineSection> {
    val nowInstant = now.toInstant()
    val today = now.toLocalDate()
    val grouped = items
        .asSequence()
        .filter { it.doneAt == null }
        .mapNotNull { item ->
            val section = when (item.kind) {
                Kind.TASK -> {
                    val due = item.dueAt ?: return@mapNotNull item to Section.ANYTIME
                    if (due.isBefore(nowInstant)) Section.OVERDUE else daySection(due, now, today)
                }
                Kind.EVENT -> {
                    val start = item.startAt ?: return@mapNotNull null
                    val end = item.endAt ?: start.plus(POINT_EVENT_GRACE)
                    when {
                        !end.isAfter(nowInstant) -> return@mapNotNull null
                        !start.isAfter(nowInstant) -> Section.NOW
                        else -> daySection(start, now, today)
                    }
                }
            }
            item to section
        }
        .groupBy({ it.second }, { it.first })

    return Section.entries.mapNotNull { section ->
        // Anytime items have no anchor, so they are listed oldest first.
        grouped[section]?.sortedWith(compareBy({ it.anchor }, { it.createdAt }))?.let { TimelineSection(section, it) }
    }
}

private fun daySection(instant: java.time.Instant, now: ZonedDateTime, today: java.time.LocalDate): Section {
    val date = instant.atZone(now.zone).toLocalDate()
    return when (date) {
        today -> Section.TODAY
        today.plusDays(1) -> Section.TOMORROW
        else -> if (date.isBefore(today)) Section.TODAY else Section.LATER
    }
}

data class DoneGroup(val label: String, val items: List<Item>)

/** Completed items grouped by the day they were completed, most recent first. */
fun buildDoneList(items: List<Item>, now: ZonedDateTime): List<DoneGroup> {
    val today = now.toLocalDate()
    return items
        .filter { it.doneAt != null }
        .sortedByDescending { it.doneAt }
        .groupBy { it.doneAt!!.atZone(now.zone).toLocalDate() }
        .map { (date, group) ->
            val label = when (date) {
                today -> "Today"
                today.minusDays(1) -> "Yesterday"
                else -> Format.pastDay(date)
            }
            DoneGroup(label, group)
        }
}
