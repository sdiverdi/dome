package com.sdiverdi.dome.ai

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.sdiverdi.dome.data.Area
import com.sdiverdi.dome.data.Item
import com.sdiverdi.dome.data.Kind
import com.sdiverdi.dome.domain.Action
import com.sdiverdi.dome.domain.InterpretContext
import com.sdiverdi.dome.domain.Interpretation
import com.sdiverdi.dome.domain.Op
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit
import java.util.Locale

/** The prompt, the output schema and the reply parsing for [ClaudeInterpreter]. Pure, so it is unit-tested. */
object ClaudePrompt {

    /** Rules shared by both modes: how to read times and write titles. */
    private val TIMING = """
Timing. Each request comes with a calendar and a list of resolved defaults; copy dates and times from
them instead of working them out yourself.
- An exact time ("at 3", "8:45am", "by noon friday") is the due time.
- A day without a time ("tomorrow", "on thursday") is 17:00 that day; for today use the "today" default.
- A rough timeframe ("this week", "next week", "this weekend", "this month") is the matching default.
  Other periods end at 17:00 on their last day ("before Christmas" is Dec 24).
- A bare hour 1-6 is pm, 7-11 is am, unless the words say otherwise (e.g. "6am run"). A bare time that
  is already past today (see the defaults) means that time tomorrow.
- "friday" or "this friday" is the next Friday from today (today counts). "next friday" is the Friday
  in next week. Look weekdays up in the calendar.

Titles: short, natural, sentence case. Remove the timing words and filler ("I need to", "remind me to",
"add"), keep names and specifics. Fix obvious dictation errors and stray words ("um", a leading "what").
Keep the user's language.

All times are local wall-clock times written as YYYY-MM-DDTHH:MM.
""".trim()

    /** The mic (or typing): every input is new items. */
    val ADD_SYSTEM = """
You turn one line dictated or typed into DoMe, a personal todo app, into NEW items to add. Every input
describes something new. You are not shown existing items and you never change them: if the input
resembles something the user may already have (a weekly drop-off, a second appointment), it is still a
new item.

Item kinds. The difference is whether it happens AT a time or can be done any time BEFORE one:
- event: happens at a specific time. Meetings, appointments, classes, flights, calls set for a time,
  drop-offs and pick-ups, leaving for something, anything "at 3" that can't be done earlier. Set start;
  set end only when a duration or end time is given ("3 to 4", "for an hour"), otherwise end null.
- task: can be done any time until a deadline, or with no deadline at all. "by friday", "before 5",
  "this week", "tomorrow" (a day with no time), or no timing. Set due; optional estimate_min.
- A time with "at" usually means an event ("call grandma at 3", "Gabby to D&D 8:45 Tuesday"). A time
  with "by"/"before"/"due" means a task deadline ("send the report by 3").

When to set a task's due:
- Follow the timing rules below.
- No timing at all ("look into a new bike", "buy bread", "learn to make bread") means due null: an
  open-ended item. Never invent a deadline. Only "today", "asap", "now", "tonight" and similar make it
  due today.

estimate_min: only when the user gives a duration for a task ("~1h", "takes 30 min", "half an hour").
area: "work" when the item is clearly about a job (colleagues, clients, standups, reports, a work
project), otherwise "personal".

One line can hold several items ("buy milk and call mom at 3"): return one action each.

Capture must be instant: always add something when the input names a thing to do or attend. Only when
the input is unintelligible set needs_clarification to true with a short reason in reply and no actions.
Otherwise reply is null.

$TIMING
""".trim()

    /** Holding an item: every input is a change to that item. */
    val EDIT_SYSTEM = """
The user is holding one item of DoMe, a personal todo app, on screen and speaking a change to it. The
item is shown with each request. Every input is about that item, even though it never names it. Return
actions on it only; never add new items.

- "done", "finished", "did it" complete it. "not done", "undo done" reopen it (only if it is done).
- "delete", "remove", "never mind", "cancel" delete it.
- A new time moves it: for a task set due ("tomorrow", "friday at noon", "push to 4"); for an event set
  start, and end only when given (the app keeps the length otherwise). due "none" removes a task's
  deadline.
- Events happen at a time; tasks can be done any time before their due. "it's an event", "this happens
  at that time", "that's when it is" on a task: set start (to its due time unless another is given).
  "it's a task", "any time before then", "it's a deadline" on an event: set due (to its start unless
  another is given).
- "takes an hour", "about 20 minutes" set estimate_min.
- "rename to X", "call it X", "change it to X" set title. "this is work"/"personal" set area.
- In an update set only the fields that change and leave the others null.

If the input doesn't describe a change to the item, set needs_clarification to true with a short reason
in reply and no actions. Otherwise reply is null.

$TIMING
""".trim()

    /** JSON schema for structured output: strict, every field present, unused fields null. */
    fun schema(adding: Boolean): Map<String, Any> {
        fun nullable(type: String, description: String? = null) = buildMap<String, Any> {
            put("type", listOf(type, "null"))
            if (description != null) put("description", description)
        }
        val ops = if (adding) listOf("add_task", "add_event") else listOf("update", "complete", "delete", "reopen")
        val action = mapOf(
            "type" to "object",
            "additionalProperties" to false,
            "required" to listOf("op", "title", "due", "start", "end", "estimate_min", "area"),
            "properties" to mapOf(
                "op" to mapOf("type" to "string", "enum" to ops),
                "title" to nullable("string"),
                "due" to nullable("string", "Task deadline YYYY-MM-DDTHH:MM" + if (adding) "" else ", or \"none\" to remove it"),
                "start" to nullable("string", "Event start YYYY-MM-DDTHH:MM"),
                "end" to nullable("string", "Event end YYYY-MM-DDTHH:MM"),
                "estimate_min" to nullable("integer"),
                "area" to mapOf("anyOf" to listOf(mapOf("type" to "string", "enum" to listOf("work", "personal")), mapOf("type" to "null"))),
            ),
        )
        return mapOf(
            "type" to "object",
            "additionalProperties" to false,
            "required" to listOf("actions", "reply", "needs_clarification"),
            "properties" to mapOf(
                "actions" to mapOf("type" to "array", "items" to action),
                "reply" to nullable("string"),
                "needs_clarification" to mapOf("type" to "boolean"),
            ),
        )
    }

    private val stamp = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm")
    private val calendarDay = DateTimeFormatter.ofPattern("EEE yyyy-MM-dd", Locale.US)
    private const val CALENDAR_DAYS = 21

    /** The per-request message: the time, defaults, a calendar to resolve weekdays, the held item, then the text. */
    fun userMessage(text: String, context: InterpretContext): String {
        val now = context.now
        val zone = now.zone
        val today = now.toLocalDate()
        return buildString {
            append("Now: ").append(now.format(DateTimeFormatter.ofPattern("EEEE yyyy-MM-dd HH:mm", Locale.US)))
            append(" (").append(zone.id).append(")\n\nDefaults:\n")
            for ((name, value) in defaults(now)) append(name).append(": ").append(value).append('\n')
            append("\nCalendar:\n")
            for (i in 0 until CALENDAR_DAYS) {
                val d = today.plusDays(i.toLong())
                append(calendarDay.format(d))
                when (i) { 0 -> append(" (today)"); 1 -> append(" (tomorrow)") }
                append('\n')
            }
            context.target?.let { append("\nItem being changed: ").append(describe(it, zone)).append('\n') }
            append("\nInput: ").append(text)
        }
    }

    /**
     * Dates the model is bad at working out, computed here. Weeks run Monday to Sunday; "this week"
     * means this week's Friday, or the coming one once it has passed.
     */
    fun defaults(now: java.time.ZonedDateTime): List<Pair<String, String>> {
        val today = now.toLocalDate()
        val time = now.toLocalTime()
        val five = java.time.LocalTime.of(17, 0)
        fun at(d: java.time.LocalDate, t: java.time.LocalTime = five) = stamp.format(d.atTime(t))
        fun nextOrSame(d: java.time.LocalDate, dow: java.time.DayOfWeek) = d.with(java.time.temporal.TemporalAdjusters.nextOrSame(dow))
        val monday = today.with(java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY))
        val thisFriday = monday.plusDays(4).let { if (it.isBefore(today) || (it == today && !time.isBefore(five))) it.plusWeeks(1) else it }
        val nextFriday = monday.plusWeeks(1).plusDays(4)
        val thisSunday = nextOrSame(today, java.time.DayOfWeek.SUNDAY)
        val endOfMonth = today.with(java.time.temporal.TemporalAdjusters.lastDayOfMonth())
        val hhmm = DateTimeFormatter.ofPattern("HH:mm").format(time)
        return listOf(
            "today, no time given" to if (time.isBefore(five)) at(today) else at(today, java.time.LocalTime.of(23, 59)),
            "past times" to "any time of day before $hhmm is already past today, so a bare time like that means tomorrow",
            "this week" to at(thisFriday),
            "next week" to at(nextFriday),
            "this weekend" to at(thisSunday),
            "next weekend" to at(thisSunday.plusWeeks(1)),
            "this month" to at(endOfMonth),
            "next month" to at(today.plusMonths(1).with(java.time.temporal.TemporalAdjusters.lastDayOfMonth())),
        )
    }

    private fun describe(item: Item, zone: ZoneId): String = buildString {
        fun t(i: java.time.Instant) = stamp.format(i.atZone(zone).toLocalDateTime())
        append(if (item.kind == Kind.EVENT) "[event] " else "[task] ").append(item.title)
        if (item.kind == Kind.EVENT) {
            item.startAt?.let { append(" | ").append(t(it)) }
            item.endAt?.let { append(" to ").append(t(it)) }
        } else {
            append(" | due ").append(item.dueAt?.let(::t) ?: "none")
            item.estimateMin?.let { append(" | ~").append(it).append("min") }
        }
        append(" | ").append(item.area.name.lowercase())
        item.doneAt?.let { append(" | DONE ").append(t(it)) }
    }

    private val mapper = ObjectMapper()

    class BadReply(message: String) : Exception(message)

    /** Parses the structured reply. @throws BadReply on anything malformed. */
    fun parseReply(json: String): Interpretation {
        val root = try { mapper.readTree(json) } catch (e: Exception) { throw BadReply("Not JSON: ${e.message}") }
        if (root == null || !root.isObject) throw BadReply("Not a JSON object")
        val actions = root.path("actions").map { a ->
            val op = when (val o = a.text("op")) {
                "add_task" -> Op.ADD_TASK
                "add_event" -> Op.ADD_EVENT
                "update" -> Op.UPDATE
                "complete" -> Op.COMPLETE
                "delete" -> Op.DELETE
                "reopen" -> Op.REOPEN
                else -> throw BadReply("Unknown op: $o")
            }
            val due = a.text("due")
            Action(
                op = op,
                title = a.text("title"),
                due = if (due == "none") null else parseTime(due),
                clearDue = due == "none",
                start = parseTime(a.text("start")),
                end = parseTime(a.text("end")),
                estimateMin = a.path("estimate_min").takeIf { it.isIntegralNumber }?.asInt(),
                area = when (a.text("area")) { "work" -> Area.WORK; "personal" -> Area.PERSONAL; else -> null },
            )
        }
        return Interpretation(
            actions = actions,
            reply = root.text("reply")?.takeIf { it.isNotBlank() },
            needsClarification = root.path("needs_clarification").asBoolean(false),
        )
    }

    private fun JsonNode.text(field: String): String? = path(field).takeIf { it.isTextual }?.asText()

    private fun parseTime(s: String?): LocalDateTime? = s?.let {
        try {
            LocalDateTime.parse(it).truncatedTo(ChronoUnit.MINUTES)
        } catch (e: DateTimeParseException) {
            throw BadReply("Bad time: $it")
        }
    }
}
