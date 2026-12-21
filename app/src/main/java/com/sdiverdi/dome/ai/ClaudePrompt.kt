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

    val SYSTEM = """
You interpret one line typed or dictated into DoMe, a personal todo app, and turn it into actions.
The user wants capture to be instant: never ask a question when a sensible default exists.

Item kinds:
- task: something to do, with an optional deadline (due) and an optional estimate of how long it takes.
- event: something at a fixed time with a start and end (meetings, appointments, classes, flights).
  If only a start is given for an event, leave end null (the app uses one hour).

Timing for a task's due. Each request comes with a calendar and a list of resolved defaults; copy
dates and times from them instead of working them out yourself.
- An exact time ("at 3", "8:45am", "by noon friday") is the due time.
- A day without a time ("tomorrow", "on thursday") is 17:00 that day; for today use the "today" default.
- A rough timeframe ("this week", "next week", "this weekend", "this month") is the matching default.
  Other periods end at 17:00 on their last day ("before Christmas" is Dec 24).
- No timing at all ("look into a new bike", "buy bread", "learn to make bread") means due null: an
  open-ended item. Never invent a deadline. Only "today", "asap", "now", "tonight" and similar make it
  due today.
- A bare hour 1-6 is pm, 7-11 is am, unless the words say otherwise (e.g. "6am run"). A bare time that
  is already past today (see the defaults) means that time tomorrow.
- "friday" or "this friday" is the next Friday from today (today counts). "next friday" is the Friday
  in next week. Look weekdays up in the calendar.
- "leave at 8:45 for X" or "X, leave at 8:45" is a task "Leave for X" due at 8:45.

Titles: short, natural, sentence case. Remove the timing words and filler ("I need to", "remind me to",
"add"), keep names and specifics. Fix obvious dictation errors. Keep the user's language.

estimate_min: only when the user gives a duration for a task ("~1h", "takes 30 min", "half an hour").
area: "work" when the item is clearly about a job (colleagues, clients, standups, reports, a work
project), otherwise "personal".

Changing existing items: items are listed by number with each request. Use op update, complete, delete
or reopen with "item" set to that number. "it", "that" and "the last one" mean the most recently added
item unless something else fits better. For update, set only the fields that change and leave the
others null; set due to "none" to remove a deadline. Moving an event: set start (the app keeps its
length) or start and end. "done with X", "finished X", "X done" complete X. "not done"/"undo done" on a
completed item reopens it. Match items by meaning, not exact words.

One line can hold several items ("buy milk and call mom at 3"): return one action each.

Questions: when the line asks something ("when is the dentist?", "what's on tomorrow?", "how many work
things this week?") answer it in reply in one or two short sentences, with no actions, using only the
listed items. When it asks what to do next or what to work on, set show_next to true and leave reply
null; the app has a planner for that.

Only when a change refers to an item you can't identify, or two items fit equally, set
needs_clarification to true and put a short question in reply, with no actions.
Otherwise reply is null when there are actions: the app writes its own confirmation.

All times are local wall-clock times written as YYYY-MM-DDTHH:MM.
""".trim()

    /** JSON schema for structured output: strict, every field present, unused fields null. */
    val SCHEMA: Map<String, Any> = run {
        fun nullable(type: String, description: String? = null) = buildMap<String, Any> {
            put("type", listOf(type, "null"))
            if (description != null) put("description", description)
        }
        val action = mapOf(
            "type" to "object",
            "additionalProperties" to false,
            "required" to listOf("op", "item", "title", "due", "start", "end", "estimate_min", "area"),
            "properties" to mapOf(
                "op" to mapOf(
                    "type" to "string",
                    "enum" to listOf("add_task", "add_event", "update", "complete", "delete", "reopen"),
                ),
                "item" to nullable("integer", "Number of the listed item to change; null when adding"),
                "title" to nullable("string"),
                "due" to nullable("string", "Task deadline YYYY-MM-DDTHH:MM, or \"none\" to remove it"),
                "start" to nullable("string", "Event start YYYY-MM-DDTHH:MM"),
                "end" to nullable("string", "Event end YYYY-MM-DDTHH:MM"),
                "estimate_min" to nullable("integer"),
                "area" to mapOf("anyOf" to listOf(mapOf("type" to "string", "enum" to listOf("work", "personal")), mapOf("type" to "null"))),
            ),
        )
        mapOf(
            "type" to "object",
            "additionalProperties" to false,
            "required" to listOf("actions", "reply", "needs_clarification", "show_next"),
            "properties" to mapOf(
                "actions" to mapOf("type" to "array", "items" to action),
                "reply" to nullable("string"),
                "needs_clarification" to mapOf("type" to "boolean"),
                "show_next" to mapOf("type" to "boolean"),
            ),
        )
    }

    private val stamp = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm")
    private val calendarDay = DateTimeFormatter.ofPattern("EEE yyyy-MM-dd", Locale.US)
    private const val MAX_ITEMS = 200
    private const val CALENDAR_DAYS = 21

    /** The per-request message: the time, a calendar to resolve weekdays, the items, then the text. */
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
            append("\nItems:\n")
            val items = context.items.take(MAX_ITEMS)
            if (items.isEmpty()) append("(none)\n")
            items.forEachIndexed { i, item -> append(i + 1).append(". ").append(describe(item, zone)).append('\n') }
            val last = context.lastAdded?.let { a -> items.indexOfFirst { it.id == a.id } }?.takeIf { it >= 0 }
            if (last != null) append("Most recently added: ").append(last + 1).append('\n')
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
                ref = a.path("item").takeIf { it.isIntegralNumber }?.asInt(),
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
            showNext = root.path("show_next").asBoolean(false),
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
