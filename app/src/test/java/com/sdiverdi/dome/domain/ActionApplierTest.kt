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
    private val context = InterpretContext(now, listOf(milk, dentist, called), lastAdded = dentist)

    private fun apply(vararg actions: Action) = ActionApplier.apply(actions.toList(), context, "text")
    private fun ok(vararg actions: Action) = apply(*actions) as ApplyResult.Ok
    private fun rejected(vararg actions: Action) = apply(*actions) as ApplyResult.Rejected

    @Test fun addTask() {
        val r = ok(Action(Op.ADD_TASK, title = "Pay rent", due = local(25, 17), estimateMin = 15, area = Area.WORK))
        val item = r.changes.single().after!!
        assertNull(r.changes.single().before)
        assertEquals(Kind.TASK, item.kind)
        assertEquals(at(25, 17), item.dueAt)
        assertEquals(15, item.estimateMin)
        assertEquals(Area.WORK, item.area)
        assertTrue(r.message, r.message.startsWith("Added: Pay rent"))
    }

    @Test fun undatedTaskStaysUndated() {
        assertNull(ok(Action(Op.ADD_TASK, title = "Look into bikes")).changes.single().after!!.dueAt)
    }

    @Test fun eventWithoutEndLastsAnHour() {
        val item = ok(Action(Op.ADD_EVENT, title = "Standup", start = local(21, 9, 30))).changes.single().after!!
        assertEquals(at(21, 10, 30), item.endAt)
    }

    @Test fun rejectsBadEvents() {
        rejected(Action(Op.ADD_EVENT, title = "Haircut"))
        rejected(Action(Op.ADD_EVENT, title = "Haircut", start = local(24, 15), end = local(24, 14)))
        rejected(Action(Op.ADD_TASK, title = " "))
        rejected(Action(Op.ADD_TASK, title = "Far", due = LocalDateTime.of(2040, 1, 1, 9, 0)))
        rejected(Action(Op.ADD_TASK, title = "Long", estimateMin = 0))
    }

    @Test fun rejectsUnknownItem() {
        rejected(Action(Op.COMPLETE, ref = 4))
        rejected(Action(Op.COMPLETE, ref = 0))
        rejected(Action(Op.DELETE))
    }

    @Test fun nothingIsAppliedIfOneActionIsBad() {
        rejected(Action(Op.ADD_TASK, title = "Fine"), Action(Op.DELETE, ref = 9))
    }

    @Test fun movingEventStartKeepsLength() {
        val r = ok(Action(Op.UPDATE, ref = 2, start = local(24, 16)))
        val c = r.changes.single()
        assertEquals(dentist, c.before)
        assertEquals(at(24, 16), c.after!!.startAt)
        assertEquals(at(24, 17), c.after!!.endAt)
        assertEquals("Dentist", c.after!!.title)
    }

    @Test fun updateTaskDueAndClearDue() {
        assertEquals(at(22, 9), ok(Action(Op.UPDATE, ref = 1, due = local(22, 9))).changes.single().after!!.dueAt)
        assertNull(ok(Action(Op.UPDATE, ref = 1, clearDue = true)).changes.single().after!!.dueAt)
    }

    @Test fun taskWithStartBecomesEvent() {
        val item = ok(Action(Op.UPDATE, ref = 1, start = local(21, 12))).changes.single().after!!
        assertEquals(Kind.EVENT, item.kind)
        assertNull(item.dueAt)
        assertEquals(at(21, 13), item.endAt)
    }

    @Test fun completeReopenDelete() {
        assertEquals(now.toInstant(), ok(Action(Op.COMPLETE, ref = 1)).changes.single().after!!.doneAt)
        assertNull(ok(Action(Op.REOPEN, ref = 3)).changes.single().after!!.doneAt)
        rejected(Action(Op.REOPEN, ref = 1))
        rejected(Action(Op.COMPLETE, ref = 3))
        val del = ok(Action(Op.DELETE, ref = 2)).changes.single()
        assertEquals(dentist, del.before)
        assertNull(del.after)
    }

    @Test fun severalActionsOnOneItemKeepTheOriginalForUndo() {
        val r = ok(Action(Op.UPDATE, ref = 1, title = "Buy oat milk"), Action(Op.COMPLETE, ref = 1))
        val c = r.changes.single()
        assertEquals(milk, c.before)
        assertEquals("Buy oat milk", c.after!!.title)
        assertTrue(c.after!!.doneAt != null)
        assertTrue(r.message, r.message.startsWith("2 changes"))
    }
}
