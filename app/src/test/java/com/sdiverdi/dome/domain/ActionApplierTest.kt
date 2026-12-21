package com.sdiverdi.dome.domain

import com.sdiverdi.dome.data.Area
import com.sdiverdi.dome.data.Item
import com.sdiverdi.dome.data.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

class ActionApplierTest {
    private val zone = ZoneId.of("America/Los_Angeles")
    private val now = ZonedDateTime.of(2026, 12, 20, 10, 0, 0, 0, zone)

    private fun local(day: Int, hour: Int, minute: Int = 0) = LocalDateTime.of(2026, 12, day, hour, minute)
    private fun at(day: Int, hour: Int, minute: Int = 0): Instant = local(day, hour, minute).atZone(zone).toInstant()

    private val milk = Item(
        kind = Kind.TASK, title = "Buy milk", area = Area.PERSONAL, dueAt = at(21, 17),
        sourceText = "", createdAt = at(1, 9), updatedAt = at(1, 9),
    )
    private val dentist = Item(
        kind = Kind.EVENT, title = "Dentist", area = Area.PERSONAL, startAt = at(24, 15), endAt = at(24, 16),
        sourceText = "", createdAt = at(1, 9), updatedAt = at(1, 9),
    )
    private val called = Item(
        kind = Kind.TASK, title = "Call mom", area = Area.PERSONAL, doneAt = at(20, 9),
        sourceText = "", createdAt = at(1, 9), updatedAt = at(1, 9),
    )
    private val adding = InterpretContext(now)
    private fun holding(item: Item) = InterpretContext(now, target = item)

    private fun apply(context: InterpretContext, vararg actions: Action) = ActionApplier.apply(actions.toList(), context, "text")
    private fun ok(context: InterpretContext, vararg actions: Action) = apply(context, *actions) as ApplyResult.Ok
    private fun rejected(context: InterpretContext, vararg actions: Action) = apply(context, *actions) as ApplyResult.Rejected
    private fun after(context: InterpretContext, vararg actions: Action) = ok(context, *actions).changes.single().after!!

    @Test fun addTask() {
        val r = ok(adding, Action(Op.ADD_TASK, title = "Pay rent", due = local(25, 17), estimateMin = 15, area = Area.WORK))
        val item = r.changes.single().after!!
        assertNull(r.changes.single().before)
        assertEquals(Kind.TASK, item.kind)
        assertEquals(at(25, 17), item.dueAt)
        assertEquals(15, item.estimateMin)
        assertEquals(Area.WORK, item.area)
        assertTrue(r.message, r.message.startsWith("Added: Pay rent"))
    }

    @Test fun addSeveral() {
        val r = ok(adding, Action(Op.ADD_TASK, title = "Bread"), Action(Op.ADD_TASK, title = "Milk"))
        assertEquals(listOf("Bread", "Milk"), r.changes.map { it.after!!.title })
        assertTrue(r.message, r.message.startsWith("2 changes"))
    }

    @Test fun undatedTaskStaysUndated() {
        assertNull(after(adding, Action(Op.ADD_TASK, title = "Look into bikes")).dueAt)
    }

    @Test fun eventWithoutEndIsAMoment() {
        val item = after(adding, Action(Op.ADD_EVENT, title = "Drop-off", start = local(21, 8, 45)))
        assertEquals(at(21, 8, 45), item.startAt)
        assertNull(item.endAt)
    }

    @Test fun momentEventMovesWithoutGainingAnEnd() {
        val dropOff = after(adding, Action(Op.ADD_EVENT, title = "Drop-off", start = local(21, 8, 45)))
        val moved = after(holding(dropOff), Action(Op.UPDATE, start = local(22, 9)))
        assertEquals(at(22, 9), moved.startAt)
        assertNull(moved.endAt)
    }

    @Test fun eventBecomesTaskWithDue() {
        val item = after(holding(dentist), Action(Op.UPDATE, due = local(24, 15)))
        assertEquals(Kind.TASK, item.kind)
        assertEquals(at(24, 15), item.dueAt)
        assertNull(item.startAt)
        assertNull(item.endAt)
    }

    @Test fun rejectsBadAdds() {
        rejected(adding, Action(Op.ADD_EVENT, title = "Haircut"))
        rejected(adding, Action(Op.ADD_EVENT, title = "Haircut", start = local(24, 15), end = local(24, 14)))
        rejected(adding, Action(Op.ADD_TASK, title = " "))
        rejected(adding, Action(Op.ADD_TASK, title = "Far", due = LocalDateTime.of(2040, 1, 1, 9, 0)))
        rejected(adding, Action(Op.ADD_TASK, title = "Long", estimateMin = 0))
        rejected(adding)
    }

    @Test fun micCannotChangeItems() {
        rejected(adding, Action(Op.UPDATE, due = local(22, 9)))
        rejected(adding, Action(Op.COMPLETE))
        rejected(adding, Action(Op.DELETE))
    }

    @Test fun holdingCannotAdd() {
        rejected(holding(milk), Action(Op.ADD_TASK, title = "Something else"))
        rejected(holding(milk), Action(Op.COMPLETE), Action(Op.ADD_TASK, title = "Something else"))
    }

    @Test fun movingEventStartKeepsLength() {
        val c = ok(holding(dentist), Action(Op.UPDATE, start = local(24, 16))).changes.single()
        assertEquals(dentist, c.before)
        assertEquals(at(24, 16), c.after!!.startAt)
        assertEquals(at(24, 17), c.after!!.endAt)
        assertEquals("Dentist", c.after!!.title)
    }

    @Test fun updateTaskDueAndClearDue() {
        assertEquals(at(22, 9), after(holding(milk), Action(Op.UPDATE, due = local(22, 9))).dueAt)
        assertNull(after(holding(milk), Action(Op.UPDATE, clearDue = true)).dueAt)
    }

    @Test fun taskWithStartBecomesEvent() {
        val item = after(holding(milk), Action(Op.UPDATE, start = local(21, 12)))
        assertEquals(Kind.EVENT, item.kind)
        assertNull(item.dueAt)
        assertEquals(at(21, 12), item.startAt)
        assertNull(item.endAt)
    }

    @Test fun completeReopenDelete() {
        assertEquals(now.toInstant(), after(holding(milk), Action(Op.COMPLETE)).doneAt)
        assertNull(after(holding(called), Action(Op.REOPEN)).doneAt)
        rejected(holding(milk), Action(Op.REOPEN))
        rejected(holding(called), Action(Op.COMPLETE))
        val del = ok(holding(dentist), Action(Op.DELETE)).changes.single()
        assertEquals(dentist, del.before)
        assertNull(del.after)
        rejected(holding(dentist), Action(Op.DELETE), Action(Op.COMPLETE))
    }

    @Test fun severalChangesToTheHeldItemUndoTogether() {
        val r = ok(holding(milk), Action(Op.UPDATE, title = "Buy oat milk"), Action(Op.COMPLETE))
        val c = r.changes.single()
        assertEquals(milk, c.before)
        assertEquals("Buy oat milk", c.after!!.title)
        assertTrue(c.after!!.doneAt != null)
        assertTrue(r.message, r.message.startsWith("2 changes"))
    }
}
