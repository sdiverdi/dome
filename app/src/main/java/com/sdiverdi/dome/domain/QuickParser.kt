package com.sdiverdi.dome.domain

import com.sdiverdi.dome.data.Area
import com.sdiverdi.dome.data.Kind
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.temporal.TemporalAdjusters

/** What the user asked to create, before it becomes an [com.sdiverdi.dome.data.Item]. */
data class Draft(
    val kind: Kind,
    val title: String,
    val area: Area,
    val due: ZonedDateTime? = null,
    val estimateMin: Int? = null,
    val start: ZonedDateTime? = null,
    val end: ZonedDateTime? = null,
)

sealed interface ParseResult {
    data class Ok(val draft: Draft) : ParseResult
    data class Error(val message: String) : ParseResult
}

/**
 * Temporary rule-based parser, used until the Claude interpreter exists.
 *
 * Syntax: `title [@ day] [time | start-end] [~estimate] [#work|#personal]`
 * - day: today, tomorrow/tmr, a weekday (mon…sun), or M/D
 * - time: 3pm, 3:30pm, 15:00; a range (3-4pm) makes an event
 * - estimate: ~30m, ~1h, ~1.5h, ~1h30m
 *
 * No `@` means an open-ended task with no due date (shown under Anytime).
 * A day with no time means 17:00 that day, or 23:59 if that is today and 17:00 has passed.
 * A time with no day that has already passed today means tomorrow.
 */
object QuickParser {
    private val areaRe = Regex("""(?i)(?:^|\s)#(work|w|personal|p)\b""")
    private val estimateRe = Regex("""(?i)(?:^|\s)~\s*(?:(\d+(?:\.\d+)?)\s*h)?\s*(?:(\d+)\s*m(?:in)?)?(?=\s|$)""")
    private val timeRe = Regex("""(\d{1,2})(?::(\d{2}))?\s*(am|pm|a|p)?""")
    private val rangeRe = Regex("""^${timeRe.pattern}\s*[-–]\s*${timeRe.pattern}$""")
    private val singleRe = Regex("""^${timeRe.pattern}$""")
    private val dateRe = Regex("""^(\d{1,2})/(\d{1,2})$""")

    val DEFAULT_DUE_TIME: LocalTime = LocalTime.of(17, 0)

    fun parse(input: String, now: ZonedDateTime): ParseResult {
        var text = input.trim()

        var area = Area.PERSONAL
        areaRe.find(text)?.let {
            if (it.groupValues[1].lowercase().startsWith("w")) area = Area.WORK
            text = text.removeRange(it.range)
        }

        var estimate: Int? = null
        estimateRe.find(text)?.let {
            val hours = it.groupValues[1].toDoubleOrNull() ?: 0.0
            val mins = it.groupValues[2].toIntOrNull() ?: 0
            val total = (hours * 60).toInt() + mins
            if (total > 0) {
                estimate = total
                text = text.removeRange(it.range)
            }
        }

        val at = text.lastIndexOf('@')
        val title = (if (at >= 0) text.substring(0, at) else text).trim().replace(Regex("""\s+"""), " ")
        val whenText = if (at >= 0) text.substring(at + 1).trim().lowercase() else ""
        if (title.isEmpty()) return ParseResult.Error("Nothing to add: the title is empty")

        val zone = now.zone
        val today = now.toLocalDate()
        val words = whenText.split(Regex("""\s+""")).filter { it.isNotEmpty() }.toMutableList()

        var day: LocalDate? = null
        if (words.isNotEmpty()) {
            day = parseDay(words.first(), today)
            if (day != null) words.removeAt(0) else if (words.size > 1) {
                day = parseDay(words.last(), today)
                if (day != null) words.removeAt(words.size - 1)
            }
        }
        val timeText = words.joinToString(" ")

        fun at(date: LocalDate, time: LocalTime) = ZonedDateTime.of(date, time, zone)

        if (whenText.isEmpty()) {
            return ParseResult.Ok(Draft(Kind.TASK, title, area, estimateMin = estimate))
        }

        if (timeText.isEmpty()) {
            val date = day ?: today
            val due = if (date == today && !at(date, DEFAULT_DUE_TIME).isAfter(now)) {
                at(date, LocalTime.of(23, 59))
            } else {
                at(date, DEFAULT_DUE_TIME)
            }
            return ParseResult.Ok(Draft(Kind.TASK, title, area, due = due, estimateMin = estimate))
        }

        rangeRe.find(timeText)?.let { m ->
            val g = m.groupValues
            val endMer = meridiem(g[6])
            val endTime = toTime(g[4], g[5], endMer) ?: return badTime(timeText)
            val startMer = meridiem(g[3]) ?: endMer?.let { mer ->
                // "3-4pm" → 3pm; "11-1pm" → 11am
                val startHour = g[1].toInt()
                if (mer == "pm" && startHour <= endTime.hour - 12) "pm" else if (mer == "pm") "am" else mer
            }
            val startTime = toTime(g[1], g[2], startMer) ?: return badTime(timeText)
            var date = day ?: today
            if (day == null && !at(date, endTime).isAfter(now)) date = date.plusDays(1)
            val start = at(date, startTime)
            var end = at(date, endTime)
            if (!end.isAfter(start)) end = end.plusDays(1)
            return ParseResult.Ok(Draft(Kind.EVENT, title, area, start = start, end = end))
        }

        singleRe.find(timeText)?.let { m ->
            val g = m.groupValues
            val time = toTime(g[1], g[2], meridiem(g[3])) ?: return badTime(timeText)
            var date = day ?: today
            if (day == null && !at(date, time).isAfter(now)) date = date.plusDays(1)
            return ParseResult.Ok(Draft(Kind.TASK, title, area, due = at(date, time), estimateMin = estimate))
        }

        return badTime(timeText)
    }

    private fun badTime(text: String) = ParseResult.Error("Couldn't read the time \"$text\"")

    private fun meridiem(s: String): String? = when (s.lowercase()) {
        "am", "a" -> "am"
        "pm", "p" -> "pm"
        else -> null
    }

    /** Hours without am/pm: 13–23 are 24-hour, 7–11 are morning, 12 and 1–6 are afternoon. */
    private fun toTime(h: String, m: String, mer: String?): LocalTime? {
        var hour = h.toInt()
        val minute = m.toIntOrNull() ?: 0
        if (minute > 59 || hour > 23) return null
        hour = when (mer) {
            "am" -> if (hour == 12) 0 else hour.takeIf { it <= 12 } ?: return null
            "pm" -> if (hour == 12) 12 else (hour + 12).takeIf { hour <= 12 } ?: return null
            else -> when (hour) {
                in 1..6 -> hour + 12
                else -> hour
            }
        }
        return LocalTime.of(hour, minute)
    }

    private fun parseDay(word: String, today: LocalDate): LocalDate? {
        when (word) {
            "today", "tod" -> return today
            "tomorrow", "tmr", "tmrw", "tom" -> return today.plusDays(1)
        }
        DayOfWeek.entries.firstOrNull { d ->
            val name = d.name.lowercase()
            word.length >= 3 && name.startsWith(word.removeSuffix("s").take(name.length))
        }?.let { return today.with(TemporalAdjusters.nextOrSame(it)) }
        dateRe.find(word)?.let {
            val (month, dom) = it.destructured
            val date = runCatching { LocalDate.of(today.year, month.toInt(), dom.toInt()) }.getOrNull() ?: return null
            return if (date.isBefore(today)) date.plusYears(1) else date
        }
        return null
    }
}
