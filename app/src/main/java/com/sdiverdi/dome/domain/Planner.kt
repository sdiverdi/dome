package com.sdiverdi.dome.domain

import com.sdiverdi.dome.data.Item
import com.sdiverdi.dome.data.Kind
import java.time.Duration
import java.time.Instant
import java.time.ZonedDateTime

data class NextUp(
    /** An event happening right now, if any. */
    val current: Item? = null,
    /** The task to work on next, if any. */
    val suggestion: Item? = null,
    /** Why [suggestion] was picked, e.g. "Overdue since Thu 5 PM". */
    val reason: String = "",
    /** The next event, if it starts within [Planner.HORIZON]. */
    val nextEvent: Item? = null,
    /** The tasks that would follow [suggestion], in order, limited to those due within [Planner.HORIZON]. */
    val then: List<Item> = emptyList(),
)

/**
 * Picks what to work on next. Deterministic: no AI involved.
 *
 * - Busy time is events. While an event is in progress it is shown as current, and
 *   the suggestion is for when it ends.
 * - Tasks are ordered by latest start (due minus estimate), so overdue and tight
 *   deadlines come first. Anytime tasks come after all dated tasks, oldest first.
 * - The first task whose estimate fits in the free time before the next event wins.
 *   If none fits, the most urgent task is suggested anyway.
 * - Snoozed tasks are skipped until their snooze ends.
 * - Only things within [HORIZON] are listed (the next event and the "then" list).
 *   The suggestion itself can be further out, so there is always something to do.
 */
object Planner {
    const val DEFAULT_ESTIMATE_MIN = 15
    val HORIZON: Duration = Duration.ofHours(12)

    fun nextUp(items: List<Item>, now: ZonedDateTime): NextUp {
        val nowI = now.toInstant()
        val open = items.filter { it.doneAt == null }

        val events = open.filter { it.kind == Kind.EVENT && it.startAt != null }
        val current = events
            .filter { !it.startAt!!.isAfter(nowI) && eventEnd(it).isAfter(nowI) }
            .minByOrNull { eventEnd(it) }
        val freeFrom = current?.let { eventEnd(it) } ?: nowI
        val nextEvent = events.filter { it.startAt!!.isAfter(nowI) }.minByOrNull { it.startAt!! }
        val freeUntil = nextEvent?.startAt?.takeIf { it.isAfter(freeFrom) }

        val tasks = open
            .filter { it.kind == Kind.TASK }
            .filter { it.snoozedUntil == null || !it.snoozedUntil.isAfter(nowI) }
        val ordered = tasks.filter { it.dueAt != null }.sortedWith(compareBy({ latestStart(it) }, { it.dueAt })) +
            tasks.filter { it.dueAt == null }.sortedBy { it.createdAt }

        val horizonEnd = nowI.plus(HORIZON)
        val nextEventSoon = nextEvent?.takeIf { it.startAt!!.isBefore(horizonEnd) }

        if (ordered.isEmpty()) return NextUp(current = current, nextEvent = nextEventSoon)

        val freeMin = freeUntil?.let { Duration.between(freeFrom, it).toMinutes() }
        val pick = ordered.firstOrNull { freeMin == null || estimate(it) <= freeMin } ?: ordered.first()
        val fits = freeMin == null || estimate(pick) <= freeMin

        return NextUp(
            current = current,
            suggestion = pick,
            reason = reason(pick, now, fits, freeMin, nextEventSoon),
            nextEvent = nextEventSoon,
            then = (ordered - pick).filter { it.dueAt != null && it.dueAt.isBefore(horizonEnd) },
        )
    }

    private fun estimate(item: Item) = item.estimateMin ?: DEFAULT_ESTIMATE_MIN

    private fun latestStart(item: Item): Instant = item.dueAt!!.minusSeconds(estimate(item) * 60L)

    private fun reason(item: Item, now: ZonedDateTime, fits: Boolean, freeMin: Long?, nextEvent: Item?): String {
        val zone = now.zone
        val today = now.toLocalDate()
        val nowI = now.toInstant()
        fun at(i: Instant) = Format.dayInline(i.atZone(zone).toLocalDate(), today) + " " + Format.time(i, zone)

        val main = when (val due = item.dueAt) {
            null -> "Nothing urgent, so here's one from Anytime (${Format.age(item.createdAt.atZone(zone).toLocalDate(), today)})"
            else -> when {
                due.isBefore(nowI) -> "Overdue since ${at(due)}"
                latestStart(item).isAfter(nowI) && item.estimateMin != null ->
                    "Due ${at(due)}. Start by ${Format.time(latestStart(item), zone)} to finish in time"
                else -> "Due ${at(due)}"
            }
        }
        val gap = when {
            freeMin == null || nextEvent == null -> null
            fits -> "fits in the ${Format.estimate(freeMin.toInt())} before ${nextEvent.title}"
            else -> "only ${Format.estimate(freeMin.toInt())} before ${nextEvent.title}, so you may not finish"
        }
        return listOfNotNull(main, gap).joinToString(". ").replaceFirstChar { it.uppercase() }
    }

    /** A moment-in-time event counts as happening for a short while after it starts. */
    private fun eventEnd(event: Item): java.time.Instant = event.endAt ?: event.startAt!!.plus(POINT_EVENT_GRACE)
}
