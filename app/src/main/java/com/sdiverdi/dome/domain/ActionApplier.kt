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
 * Checks an [Interpretation]'s actions and turns them into item changes. Nothing is applied
 * unless every action is valid, so a bad reply never half-changes the list. Adding mode only
 * allows new items; editing mode only allows changes to the held item.
 */
object ActionApplier {
    private const val MAX_ESTIMATE_MIN = 24 * 60
    private val ADD_OPS = setOf(Op.ADD_TASK, Op.ADD_EVENT)

    fun apply(actions: List<Action>, context: InterpretContext, sourceText: String): ApplyResult {
        if (actions.isEmpty()) return ApplyResult.Rejected("Nothing to do")
        val now = context.now
        val zone = now.zone
        val stamp = now.toInstant()
        var target = context.target
        val changes = mutableListOf<Change>()
        val messages = mutableListOf<String>()

        for (action in actions) {
            if (context.adding && action.op !in ADD_OPS) return ApplyResult.Rejected("The mic only adds new items. Hold an item to change it.")
            if (!context.adding && action.op in ADD_OPS) return ApplyResult.Rejected("Holding an item only changes it. Use the mic to add.")
            checkTime(action.due, now)?.let { return ApplyResult.Rejected(it) }
            checkTime(action.start, now)?.let { return ApplyResult.Rejected(it) }
            checkTime(action.end, now)?.let { return ApplyResult.Rejected(it) }
            if (action.estimateMin != null && action.estimateMin !in 1..MAX_ESTIMATE_MIN) {
                return ApplyResult.Rejected("Estimate out of range: ${action.estimateMin} min")
            }
            if (action.op in ADD_OPS) {
                val title = action.title?.trim().orEmpty()
                if (title.isEmpty()) return ApplyResult.Rejected("No title for the new item")
                val item = if (action.op == Op.ADD_EVENT) {
                    val start = action.start ?: return ApplyResult.Rejected("No start time for \"$title\"")
                    // No end given: a moment in time (a drop-off, a departure), not a block.
                    val end = action.end
                    if (end != null && !end.isAfter(start)) return ApplyResult.Rejected("\"$title\" ends before it starts")
                    Item(
                        kind = Kind.EVENT, title = title, area = action.area ?: Area.PERSONAL,
                        startAt = start.atZone(zone).toInstant(), endAt = end?.atZone(zone)?.toInstant(),
                        sourceText = sourceText, createdAt = stamp, updatedAt = stamp,
                    )
                } else {
                    Item(
                        kind = Kind.TASK, title = title, area = action.area ?: Area.PERSONAL,
                        dueAt = action.due?.atZone(zone)?.toInstant(), estimateMin = action.estimateMin,
                        sourceText = sourceText, createdAt = stamp, updatedAt = stamp,
                    )
                }
                changes += Change(null, item)
                messages += "Added: " + describe(item, now)
                continue
            }

            // Editing the held item; later actions see earlier ones' results.
            val item = target ?: return ApplyResult.Rejected("\"${context.target!!.title}\" was already deleted")
            val updated: Item? = when (action.op) {
                Op.COMPLETE -> {
                    if (item.doneAt != null) return ApplyResult.Rejected("\"${item.title}\" is already done")
                    messages += "Done: ${item.title}"
                    item.copy(doneAt = stamp, updatedAt = stamp)
                }
                Op.REOPEN -> {
                    if (item.doneAt == null) return ApplyResult.Rejected("\"${item.title}\" isn't done")
                    messages += "Restored: ${item.title}"
                    item.copy(doneAt = null, updatedAt = stamp)
                }
                Op.DELETE -> {
                    messages += "Deleted: ${item.title}"
                    null
                }
                else -> {
                    val u = update(item, action, now)
                        ?: return ApplyResult.Rejected("Can't make \"${item.title}\" end before it starts")
                    messages += "Updated: " + describe(u, now)
                    u.copy(updatedAt = stamp)
                }
            }
            target = updated
        }
        if (!context.adding) changes += Change(context.target, target)
        val message = if (messages.size == 1) messages[0] else "${messages.size} changes. " + messages.joinToString("; ")
        return ApplyResult.Ok(changes, message)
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
            val start = action.start ?: oldStart ?: return null
            // Moving only the start keeps the event's length (or keeps it a moment, with no end).
            val end = action.end
                ?: if (oldStart != null && oldEnd != null) start.plus(Duration.between(oldStart, oldEnd)) else null
            if (end != null && !end.isAfter(start)) return null
            result = result.copy(
                kind = Kind.EVENT, dueAt = null,
                startAt = start.atZone(zone).toInstant(), endAt = end?.atZone(zone)?.toInstant(),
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
