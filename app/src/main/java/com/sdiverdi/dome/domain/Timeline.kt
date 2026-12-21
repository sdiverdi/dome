package com.sdiverdi.dome.domain

import com.sdiverdi.dome.data.Area
import com.sdiverdi.dome.data.Item
import com.sdiverdi.dome.data.Kind
import java.time.ZonedDateTime

enum class Section(val label: String) {
    OVERDUE("Overdue"),
    NOW("Now"),
    TODAY("Today"),
    TOMORROW("Tomorrow"),
    LATER("Later"),
}

data class TimelineSection(val section: Section, val items: List<Item>)

/**
 * Groups open items for display. Tasks past their deadline are overdue and stay
 * until dealt with; events that have ended drop off the timeline.
 */
fun buildTimeline(items: List<Item>, now: ZonedDateTime, area: Area? = null): List<TimelineSection> {
    val nowInstant = now.toInstant()
    val today = now.toLocalDate()
    val grouped = items
        .asSequence()
        .filter { it.doneAt == null && (area == null || it.area == area) }
        .mapNotNull { item ->
            val section = when (item.kind) {
                Kind.TASK -> {
                    val due = item.dueAt ?: return@mapNotNull item to Section.TODAY
                    if (due.isBefore(nowInstant)) Section.OVERDUE else daySection(due, now, today)
                }
                Kind.EVENT -> {
                    val start = item.startAt ?: return@mapNotNull null
                    val end = item.endAt ?: start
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
