package com.sdiverdi.dome.domain

import com.sdiverdi.dome.data.Area
import com.sdiverdi.dome.data.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class QuickParserTest {
    private val zone = ZoneId.of("America/Los_Angeles")

    // Sunday, Dec 20 2026, 10:00
    private val now = ZonedDateTime.of(2026, 12, 20, 10, 0, 0, 0, zone)

    private fun parse(text: String, at: ZonedDateTime = now): Draft {
        val result = QuickParser.parse(text, at)
        assertTrue("expected Ok for '$text' but got $result", result is ParseResult.Ok)
        return (result as ParseResult.Ok).draft
    }

    private fun t(day: Int, hour: Int, minute: Int = 0, month: Int = 12, year: Int = 2026) =
        ZonedDateTime.of(year, month, day, hour, minute, 0, 0, zone)

    @Test fun plainTitleHasNoDueDate() {
        val d = parse("look into a new bike")
        assertEquals(Kind.TASK, d.kind)
        assertEquals("look into a new bike", d.title)
        assertNull(d.due)
        assertEquals(Area.PERSONAL, d.area)
    }

    @Test fun todayWithoutTimeIsDue5pm() = assertEquals(t(20, 17), parse("buy milk @ today").due)

    @Test fun todayAfter5pmIsDueEndOfDay() {
        assertEquals(t(20, 23, 59), parse("buy milk @ today", t(20, 18)).due)
    }

    @Test fun timeOnly() = assertEquals(t(20, 15), parse("call mom @ 3pm").due)

    @Test fun timeWithMinutes() = assertEquals(t(20, 15, 30), parse("call mom @ 3:30pm").due)

    @Test fun twentyFourHourTime() = assertEquals(t(20, 15), parse("call mom @ 15:00").due)

    @Test fun bareHourGuessesAfternoon() = assertEquals(t(20, 14), parse("call mom @ 2").due)

    @Test fun passedTimeWithoutDayMeansTomorrow() = assertEquals(t(21, 9), parse("standup @ 9am").due)

    @Test fun tomorrowNoTime() = assertEquals(t(21, 17), parse("taxes @ tomorrow").due)

    @Test fun dayAfterTime() = assertEquals(t(21, 15), parse("taxes @ 3pm tmr").due)

    @Test fun weekday() = assertEquals(t(24, 12), parse("lunch @ thu 12pm").due)

    @Test fun sameWeekdayMeansToday() = assertEquals(t(20, 17), parse("chores @ sun").due)

    @Test fun monthDayInPastRollsToNextYear() = assertEquals(t(5, 17, month = 1, year = 2027), parse("renew @ 1/5").due)

    @Test fun rangeMakesEvent() {
        val d = parse("dentist @ thu 3-4pm")
        assertEquals(Kind.EVENT, d.kind)
        assertEquals(t(24, 15), d.start)
        assertEquals(t(24, 16), d.end)
        assertNull(d.due)
    }

    @Test fun rangeAcrossNoon() {
        val d = parse("offsite @ mon 11-1pm")
        assertEquals(t(21, 11), d.start)
        assertEquals(t(21, 13), d.end)
    }

    @Test fun estimateAndArea() {
        val d = parse("send Q3 numbers @ fri 12pm ~1h30m #work")
        assertEquals("send Q3 numbers", d.title)
        assertEquals(90, d.estimateMin)
        assertEquals(Area.WORK, d.area)
        assertEquals(t(25, 12), d.due)
    }

    @Test fun decimalHours() = assertEquals(90, parse("report ~1.5h").estimateMin)

    @Test fun badTimeIsError() {
        assertTrue(QuickParser.parse("dentist @ sometime soon", now) is ParseResult.Error)
    }

    @Test fun emptyTitleIsError() {
        assertTrue(QuickParser.parse("@ 3pm", now) is ParseResult.Error)
    }
}
