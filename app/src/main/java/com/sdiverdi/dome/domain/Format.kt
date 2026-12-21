package com.sdiverdi.dome.domain

import com.sdiverdi.dome.data.Item
import com.sdiverdi.dome.data.Kind
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Short human-readable times, e.g. "3 PM", "3:30 PM", "Thu", "Jan 5". */
object Format {
    private val withMinutes = DateTimeFormatter.ofPattern("h:mm a", Locale.US)
    private val hourOnly = DateTimeFormatter.ofPattern("h a", Locale.US)
    private val weekday = DateTimeFormatter.ofPattern("EEE", Locale.US)
    private val monthDay = DateTimeFormatter.ofPattern("MMM d", Locale.US)

    fun time(instant: Instant, zone: ZoneId): String {
        val t = instant.atZone(zone)
        return (if (t.minute == 0) hourOnly else withMinutes).format(t)
    }

    /** [day] for use mid-sentence: "today"/"tomorrow" in lower case. */
    fun dayInline(date: LocalDate, today: LocalDate): String =
        day(date, today).let { if (it == "Today" || it == "Tomorrow") it.lowercase() else it }

    fun day(date: LocalDate, today: LocalDate): String = when {
        date == today -> "Today"
        date == today.plusDays(1) -> "Tomorrow"
        date.isAfter(today) && date.isBefore(today.plusDays(7)) -> weekday.format(date)
        else -> monthDay.format(date)
    }

    /** How long ago an undated item was added, e.g. "added 3 weeks ago". */
    fun age(added: LocalDate, today: LocalDate): String {
        val days = java.time.temporal.ChronoUnit.DAYS.between(added, today)
        return when {
            days <= 0 -> "added today"
            days == 1L -> "added yesterday"
            days < 14 -> "added $days days ago"
            days < 60 -> "added ${days / 7} weeks ago"
            else -> "added ${days / 30} months ago"
        }
    }

    fun estimate(minutes: Int): String = when {
        minutes < 60 -> "${minutes}m"
        minutes % 60 == 0 -> "${minutes / 60}h"
        else -> "${minutes / 60}h${minutes % 60}m"
    }

    private val pastDayFormat = DateTimeFormatter.ofPattern("EEE MMM d", Locale.US)

    fun pastDay(date: LocalDate): String = pastDayFormat.format(date)

    /** The when-part of an item, e.g. "3 PM – 4 PM" or "due 5 PM · ~1h". */
    /** An event's line under its title, next to its start time: day (if wanted) and end. Null if nothing to add. */
    fun eventDetail(item: Item, zone: ZoneId, today: LocalDate, withDay: Boolean): String? {
        val start = item.startAt ?: return null
        return listOfNotNull(
            if (withDay) day(start.atZone(zone).toLocalDate(), today) else null,
            item.endAt?.let { "until " + time(it, zone) },
        ).joinToString(" · ").ifEmpty { null }
    }

    fun schedule(item: Item, zone: ZoneId, today: LocalDate, withDay: Boolean): String {
        fun dayPrefix(i: Instant) = if (withDay) day(i.atZone(zone).toLocalDate(), today) + " " else ""
        return when (item.kind) {
            Kind.EVENT -> {
                val start = item.startAt ?: return ""
                val end = item.endAt
                dayPrefix(start) + time(start, zone) + (end?.let { " – " + time(it, zone) } ?: "")
            }
            Kind.TASK -> {
                val due = item.dueAt?.let {
                    val day = if (withDay) dayInline(it.atZone(zone).toLocalDate(), today) + " " else ""
                    "due " + day + time(it, zone)
                }
                    ?: age(item.createdAt.atZone(zone).toLocalDate(), today)
                listOfNotNull(due, item.estimateMin?.let { "~" + estimate(it) }).joinToString(" · ")
            }
        }
    }

    /** The one-line confirmation shown after a command, e.g. "Added: Dentist · Thu 3 PM – 4 PM · Personal". */
    fun confirmation(item: Item, zone: ZoneId, today: LocalDate): String =
        listOf(
            "Added: ${item.title}",
            if (item.kind == Kind.TASK && item.dueAt == null) {
                listOfNotNull("anytime", item.estimateMin?.let { "~" + estimate(it) }).joinToString(" · ")
            } else {
                schedule(item, zone, today, withDay = true)
            },
        )
            .filter { it.isNotEmpty() }
            .joinToString(" · ")
}
