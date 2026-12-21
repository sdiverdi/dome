package com.sdiverdi.dome.ai

import com.fasterxml.jackson.databind.ObjectMapper
import com.sdiverdi.dome.data.Area
import com.sdiverdi.dome.data.Item
import com.sdiverdi.dome.data.Kind
import com.sdiverdi.dome.domain.InterpretContext
import com.sdiverdi.dome.domain.Op
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

class ClaudePromptTest {
    private val zone = ZoneId.of("America/Los_Angeles")
    private val now = ZonedDateTime.of(2026, 12, 20, 10, 0, 0, 0, zone)

    @Test fun parsesActions() {
        val r = ClaudePrompt.parseReply(
            """{"actions":[
              {"op":"add_event","title":"Haircut","due":null,"start":"2026-12-24T15:00","end":"2026-12-24T16:00","estimate_min":null,"area":"personal"},
              {"op":"update","title":null,"due":"none","start":null,"end":null,"estimate_min":30,"area":null}
            ],"reply":null,"needs_clarification":false}""",
        )
        assertEquals(2, r.actions.size)
        val (add, upd) = r.actions
        assertEquals(Op.ADD_EVENT, add.op)
        assertEquals(LocalDateTime.of(2026, 12, 24, 15, 0), add.start)
        assertEquals(Area.PERSONAL, add.area)
        assertEquals(Op.UPDATE, upd.op)
        assertTrue(upd.clearDue)
        assertNull(upd.due)
        assertEquals(30, upd.estimateMin)
        assertNull(r.reply)
    }

    @Test fun parsesClarification() {
        val r = ClaudePrompt.parseReply("""{"actions":[],"reply":"Didn't catch a task","needs_clarification":true}""")
        assertTrue(r.actions.isEmpty())
        assertEquals("Didn't catch a task", r.reply)
        assertTrue(r.needsClarification)
    }

    @Test(expected = ClaudePrompt.BadReply::class) fun rejectsBadTime() {
        ClaudePrompt.parseReply("""{"actions":[{"op":"add_task","title":"x","due":"tomorrow"}]}""")
    }

    @Test(expected = ClaudePrompt.BadReply::class) fun rejectsUnknownOp() {
        ClaudePrompt.parseReply("""{"actions":[{"op":"explode"}]}""")
    }

    @Test(expected = ClaudePrompt.BadReply::class) fun rejectsNonJson() {
        ClaudePrompt.parseReply("Sure! Here you go")
    }

    @Test fun addMessageHasCalendarButNoItems() {
        val msg = ClaudePrompt.userMessage("buy milk", InterpretContext(now))
        assertTrue(msg, msg.startsWith("Now: Sunday 2026-12-20 10:00 (America/Los_Angeles)"))
        assertTrue(msg, msg.contains("Sun 2026-12-20 (today)\nMon 2026-12-21 (tomorrow)\n"))
        assertFalse(msg, msg.contains("Item being changed"))
        assertTrue(msg, msg.endsWith("Input: buy milk"))
    }

    @Test fun editMessageShowsOnlyTheHeldItem() {
        val t = now.toInstant()
        val dentist = Item(
            kind = Kind.EVENT, title = "Dentist", area = Area.WORK, sourceText = "", createdAt = t, updatedAt = t,
            startAt = now.plusDays(4).withHour(15).toInstant(), endAt = now.plusDays(4).withHour(16).toInstant(),
        )
        val msg = ClaudePrompt.userMessage("push to 4", InterpretContext(now, target = dentist))
        assertTrue(msg, msg.contains("\nItem being changed: [event] Dentist | 2026-12-24T15:00 to 2026-12-24T16:00 | work\n"))
        assertTrue(msg, msg.endsWith("Input: push to 4"))
    }

    @Test fun schemaOpsFollowTheMode() {
        val mapper = ObjectMapper()
        val add = mapper.writeValueAsString(ClaudePrompt.schema(adding = true))
        val edit = mapper.writeValueAsString(ClaudePrompt.schema(adding = false))
        assertTrue(add.contains("\"add_task\"") && !add.contains("\"update\""))
        assertTrue(edit.contains("\"update\"") && !edit.contains("\"add_task\""))
    }

    @Test fun defaultsOnSundayMorning() {
        val d = ClaudePrompt.defaults(now).toMap()
        assertEquals("2026-12-20T17:00", d["today, no time given"])
        assertEquals("2026-12-25T17:00", d["this week"])
        assertEquals("2026-12-25T17:00", d["next week"])
        assertEquals("2026-12-20T17:00", d["this weekend"])
        assertEquals("2026-12-31T17:00", d["this month"])
    }

    @Test fun defaultsOnWednesdayEvening() {
        val d = ClaudePrompt.defaults(ZonedDateTime.of(2026, 12, 23, 18, 0, 0, 0, zone)).toMap()
        assertEquals("2026-12-23T23:59", d["today, no time given"])
        assertEquals("2026-12-25T17:00", d["this week"])
        assertEquals("2027-01-01T17:00", d["next week"])
        assertEquals("2026-12-27T17:00", d["this weekend"])
    }

    @Test fun schemaIsStrict() {
        val json = ObjectMapper().writeValueAsString(ClaudePrompt.schema(adding = true))
        assertTrue(json.contains("\"additionalProperties\":false"))
    }
}
