package com.sdiverdi.dome.domain

import com.sdiverdi.dome.data.Area
import com.sdiverdi.dome.data.Item
import com.sdiverdi.dome.data.Kind
import java.time.Duration
import java.time.LocalDateTime
import java.time.ZonedDateTime

/** One item before and after a command; null means it did not exist / was deleted. */
data class Change(val before: Item?, val after: Item?)

sealed interface ApplyResult {
    data class Ok(val changes: List<Change>, val message: String) : ApplyResult
    data class Rejected(val message: String) : ApplyResult
}

/**
 * Checks an [Interpretation]'s actions and turns them into item changes. Nothing is
 * applied unless every action is valid, so a bad reply never half-changes the list.
 */
object ActionApplier {
    val DEFAULT_EVENT_LENGTH: Duration = Duration.ofHours(1)
    private const val MAX_ESTIMATE_MIN = 24 * 60

    fun apply(actions: List<Action>, context: InterpretContext, sourceText: String): ApplyResult {
        val now = context.now
        val zone = now.zone
        val stamp = now.toInstant()
        // Later actions see the results of earlier ones (e.g. add, then move it).
        val current = context.items.map { it.id to it }.toMap().toMutableMap()
        val changes = linkedMapOf<String, Change>()
        val messages = mutableListOf<String>()

        fun record(before: Item?, after: Item?) {
            val id = (after ?: before)!!.id
            val first = changes[id]?.before ?: before
            changes[id] = Change(first, after)
            if (after == null) current.remove(id) else current[id] = after
        }

        for (action in actions) {
            checkTime(action.due, now)?.let { return ApplyResult.Rejected(it) }
            checkTime(action.start, now)?.let { return ApplyResult.Rejected(it) }
            checkTime(action.end, now)?.let { return ApplyResult.Rejected(it) }
            if (action.estimateMin != null && action.estimateMin !in 1..MAX_ESTIMATE_MIN) {
                return ApplyResult.Rejected("Estimate out of range: ${action.estimateMin} min")
            }
            when (action.op) {
                Op.ADD_TASK, Op.ADD_EVENT -> {
                    val title = action.title?.trim().orEmpty()
                    if (title.isEmpty()) return ApplyResult.Rejected("No title for the new item")
                    val item = if (action.op == Op.ADD_EVENT) {
                        val start = action.start ?: return ApplyResult.Rejected("No start time for \"$title\"")
                        val end = action.end ?: start.plus(DEFAULT_EVENT_LENGTH)
                        if (!end.isAfter(start)) return ApplyResult.Rejected("\"$title\" ends before it starts")
                        Item(
                            kind = Kind.EVENT, title = title, area = action.area ?: Area.PERSONAL,
                            startAt = start.atZone(zone).toInstant(), endAt = end.atZone(zone).toInstant(),
                            sourceText = sourceText, createdAt = stamp, updatedAt = stamp,
                        )
                    } else {
                        Item(
                            kind = Kind.TASK, title = title, area = action.area ?: Area.PERSONAL,
                            dueAt = action.due?.atZone(zone)?.toInstant(), estimateMin = action.estimateMin,
                            sourceText = sourceText, createdAt = stamp, updatedAt = stamp,
                        )
                    }
                    record(null, item)
                    messages += "Added: " + describe(item, now)
                }
                Op.UPDATE, Op.COMPLETE, Op.DELETE, Op.REOPEN -> {
                    val ref = action.ref
                    val original = ref?.let { context.items.getOrNull(it - 1) }
                        ?: return ApplyResult.Rejected("No item #$ref to change")
                    val item = current[original.id]
                        ?: return ApplyResult.Rejected("\"${original.title}\" was already deleted")
                    when (action.op) {
                        Op.COMPLETE -> {
                            if (item.doneAt != null) return ApplyResult.Rejected("\"${item.title}\" is already done")
                            record(item, item.copy(doneAt = stamp, updatedAt = stamp))
                            messages += "Done: ${item.title}"
                        }
                        Op.REOPEN -> {
                            if (item.doneAt == null) return ApplyResult.Rejected("\"${item.title}\" isn't done")
                            record(item, item.copy(doneAt = null, updatedAt = stamp))
                            messages += "Restored: ${item.title}"
                        }
                        Op.DELETE -> {
                            record(item, null)
                            messages += "Deleted: ${item.title}"
                        }
                        else -> {
                            val updated = update(item, action, now)
                                ?: return ApplyResult.Rejected("Can't make \"${item.title}\" end before it starts")
                            record(item, updated.copy(updatedAt = stamp))
                            messages += "Updated: " + describe(updated, now)
                        }
                    }
                }
            }
        }
        if (changes.isEmpty()) return ApplyResult.Rejected("Nothing to change")
        val message = if (messages.size == 1) messages[0] else "${messages.size} changes. " + messages.joinToString("; ")
        return ApplyResult.Ok(changes.values.toList(), message)
    }

    /** Applies an UPDATE; a start time turns a task into an event, a deadline turns an event into a task. */
    private fun update(item: Item, action: Action, now: ZonedDateTime): Item? {
        val zone = now.zone
        var result = item.copy(
            title = action.title?.trim()?.takeIf { it.isNotEmpty() } ?: item.title,
            area = action.area ?: item.area,
            estimateMin = action.estimateMin ?: item.estimateMin,
        )
        if (action.start != null || action.end != null) {
            val oldStart = item.startAt?.atZone(zone)?.toLocalDateTime()
            val oldEnd = item.endAt?.atZone(zone)?.toLocalDateTime()
            val length = if (oldStart != null && oldEnd != null) Duration.between(oldStart, oldEnd) else DEFAULT_EVENT_LENGTH
            val start = action.start ?: oldStart ?: return null
            // Moving only the start keeps the event's length.
            val end = action.end ?: start.plus(length)
            if (!end.isAfter(start)) return null
            result = result.copy(
                kind = Kind.EVENT, dueAt = null,
                startAt = start.atZone(zone).toInstant(), endAt = end.atZone(zone).toInstant(),
            )
        } else if (action.due != null || action.clearDue) {
            result = result.copy(
                kind = Kind.TASK, startAt = null, endAt = null,
                dueAt = action.due?.atZone(zone)?.toInstant(),
            )
        }
        return result
    }

    private fun checkTime(t: LocalDateTime?, now: ZonedDateTime): String? {
        if (t == null) return null
        val local = now.toLocalDateTime()
        return if (t.isBefore(local.minusYears(1)) || t.isAfter(local.plusYears(5))) "Date out of range: $t" else null
    }

    private fun describe(item: Item, now: ZonedDateTime): String =
        Format.confirmation(item, now.zone, now.toLocalDate()).removePrefix("Added: ")
}
