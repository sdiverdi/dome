package com.sdiverdi.dome.ai

import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.sdiverdi.dome.data.Area
import com.sdiverdi.dome.data.Item
import com.sdiverdi.dome.data.Kind
import com.sdiverdi.dome.domain.InterpretContext
import com.sdiverdi.dome.domain.Interpretation
import com.sdiverdi.dome.domain.Op
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Real phrases against the real API. Costs money, so it only runs when asked:
 *   DOME_EVAL=1 ./gradlew testDebugUnitTest --tests '*PhraseEvalTest*'
 * DOME_EVAL_ONLY=3,7 runs only those phrases. Credentials: ANTHROPIC_API_KEY or `ant auth login`.
 * Model: DOME_EVAL_MODEL, default claude-opus-5-5.
 */
class PhraseEvalTest {
    private val zone = ZoneId.of("America/Los_Angeles")
    // Sunday.
    private val now = ZonedDateTime.of(2026, 12, 20, 10, 0, 0, 0, zone)
    private fun at(month: Int, day: Int, hour: Int, minute: Int = 0) =
        LocalDateTime.of(if (month == 1) 2027 else 2026, month, day, hour, minute)
    private fun inst(day: Int, hour: Int) = at(12, day, hour).atZone(zone).toInstant()

    private fun item(kind: Kind, title: String, area: Area = Area.PERSONAL, due: Int? = null, start: Int? = null, done: Boolean = false) =
        Item(
            kind = kind, title = title, area = area,
            dueAt = due?.let { inst(it / 100, it % 100) },
            startAt = start?.let { inst(it / 100, it % 100) },
            endAt = start?.let { inst(it / 100, it % 100 + 1) },
            doneAt = if (done) inst(20, 9) else null,
            sourceText = title, createdAt = inst(19, 9), updatedAt = inst(19, 9),
        )

    private val milk = item(Kind.TASK, "Buy milk", due = 2117)
    private val dentist = item(Kind.EVENT, "Dentist", start = 2415)
    private val q3 = item(Kind.TASK, "Send Q3 numbers to Dana", Area.WORK, due = 2512)
    private val bike = item(Kind.TASK, "Look into a new bike")
    private val calledMom = item(Kind.TASK, "Call mom", done = true)
    private val gabby = item(Kind.TASK, "Gabby to D&D", due = 2108)

    /** [holding]: the item held while speaking; null means the mic (add mode). */
    private class Case(val text: String, val holding: Item? = null, val check: (Interpretation) -> String?)

    private fun one(r: Interpretation, op: Op): com.sdiverdi.dome.domain.Action? =
        r.actions.singleOrNull()?.takeIf { it.op == op }

    private fun expect(cond: Boolean, what: String) = if (cond) null else what

    private val cases = listOf(
        // The mic: everything is a new item.
        // Things that happen at a time are events, with no end unless one is given.
        Case("d&d camp tomorrow leave at 8:45 a.m.") { r ->
            val a = one(r, Op.ADD_EVENT) ?: return@Case "want one add_event"
            expect(a.start == at(12, 21, 8, 45) && a.end == null && a.title!!.contains("camp", true), "event tomorrow 8:45, no end")
        },
        Case("d&d camp Tuesday leave at 8:45 a.m.") { r ->
            expect(one(r, Op.ADD_EVENT)?.start == at(12, 22, 8, 45), "event Tue 8:45")
        },
        // Once changed an existing "Gabby to D&D" instead of adding a second one.
        Case("Gabby to D&D 8:45 a.m. Tuesday") { r ->
            val a = one(r, Op.ADD_EVENT) ?: return@Case "want one add_event"
            expect(a.start == at(12, 22, 8, 45) && a.end == null, "event Tue 8:45, no end")
        },
        Case("what Gabby to d&d tomorrow at 8:45 a.m.") { r ->
            val a = one(r, Op.ADD_EVENT) ?: return@Case "want one add_event"
            expect(a.start == at(12, 21, 8, 45) && !a.title!!.startsWith("what", true), "event tomorrow 8:45, no stray 'what'")
        },
        Case("send the report to Dana by 3") { r ->
            val a = one(r, Op.ADD_TASK) ?: return@Case "want one add_task"
            expect(a.due == at(12, 20, 15), "task due today 15:00")
        },
        Case("dentist again on friday 2 to 3") { r ->
            val a = one(r, Op.ADD_EVENT) ?: return@Case "want one add_event"
            expect(a.start == at(12, 25, 14) && a.end == at(12, 25, 15), "new event Fri 14-15")
        },
        Case("haircut thursday 3 to 4pm") { r ->
            val a = one(r, Op.ADD_EVENT) ?: return@Case "want one add_event"
            expect(a.start == at(12, 24, 15) && a.end == at(12, 24, 16), "event Thu 15-16")
        },
        Case("call the plumber") { r ->
            val a = one(r, Op.ADD_TASK) ?: return@Case "want one add_task"
            expect(a.due == null, "no due date")
        },
        Case("pay rent this week") { r ->
            expect(one(r, Op.ADD_TASK)?.due == at(12, 25, 17), "due Fri 17:00")
        },
        Case("standup tomorrow at 9:30") { r ->
            val a = one(r, Op.ADD_EVENT) ?: return@Case "want one add_event"
            expect(a.start == at(12, 21, 9, 30) && a.area == Area.WORK, "event Mon 9:30, work")
        },
        Case("write the design doc by friday, takes about 2 hours") { r ->
            val a = one(r, Op.ADD_TASK) ?: return@Case "want one add_task"
            expect(a.due == at(12, 25, 17) && a.estimateMin == 120 && a.area == Area.WORK, "due Fri 17:00, 120 min, work")
        },
        Case("buy bread and call grandma at 3") { r ->
            if (r.actions.size != 2) return@Case "want two adds"
            val (bread, call) = r.actions
            expect(
                bread.op == Op.ADD_TASK && bread.due == null && call.op == Op.ADD_EVENT && call.start == at(12, 20, 15),
                "bread undated task, grandma call event today 15:00",
            )
        },
        Case("pick up dry cleaning at 9") { r ->
            expect(one(r, Op.ADD_EVENT)?.start == at(12, 21, 9), "event tomorrow 9:00 (9am passed)")
        },
        Case("pick up dry cleaning before 6") { r ->
            expect(one(r, Op.ADD_TASK)?.due == at(12, 20, 18), "task due today 18:00")
        },
        Case("renew passport next week") { r ->
            // On a Sunday, this week's Friday has passed, so "next week" is the coming week.
            expect(one(r, Op.ADD_TASK)?.due == at(12, 25, 17), "due Fri Dec 25 17:00")
        },
        Case("need to email Sarah today") { r ->
            expect(one(r, Op.ADD_TASK)?.due == at(12, 20, 17), "due today 17:00")
        },
        // Holding an item: everything is a change to it.
        Case("tomorrow at 4", dentist) { r ->
            val a = one(r, Op.UPDATE) ?: return@Case "want one update"
            expect(a.start == at(12, 21, 16), "start Mon 16:00")
        },
        Case("push to 4", dentist) { r -> expect(one(r, Op.UPDATE)?.start == at(12, 24, 16), "start Thu 16:00") },
        // Gabby is due tomorrow 8:00 in this fixture.
        Case("tuesday", gabby) { r -> expect(one(r, Op.UPDATE)?.due?.toLocalDate() == at(12, 22, 8).toLocalDate(), "due Tue") },
        Case("it's an event, it happens at that time", gabby) { r ->
            expect(one(r, Op.UPDATE)?.start == at(12, 21, 8), "start at its due time, tomorrow 8:00")
        },
        Case("this is just a deadline", dentist) { r -> expect(one(r, Op.UPDATE)?.due == at(12, 24, 15), "due Thu 15:00") },
        Case("done", milk) { r -> expect(one(r, Op.COMPLETE) != null, "complete") },
        Case("takes about an hour", bike) { r -> expect(one(r, Op.UPDATE)?.estimateMin == 60, "estimate 60") },
        Case("never mind", q3) { r -> expect(one(r, Op.DELETE) != null, "delete") },
        Case("not done", calledMom) { r -> expect(one(r, Op.REOPEN) != null, "reopen") },
        Case("rename to research e-bikes", bike) { r ->
            expect(one(r, Op.UPDATE)?.title.orEmpty().contains("bike", true), "rename")
        },
        Case("make it friday at noon", bike) { r -> expect(one(r, Op.UPDATE)?.due == at(12, 25, 12), "due Fri 12:00") },
        Case("this is a work thing", milk) { r -> expect(one(r, Op.UPDATE)?.area == Area.WORK, "area work") },
    )

    @Test fun phrases() {
        assumeTrue("set DOME_EVAL=1 to run against the API", System.getenv("DOME_EVAL") == "1")
        val only = System.getenv("DOME_EVAL_ONLY")?.split(",")?.map { it.trim().toInt() }?.toSet()
        val model = System.getenv("DOME_EVAL_MODEL") ?: "claude-opus-5-5"
        var inTok = 0L
        var outTok = 0L
        val interpreter = ClaudeInterpreter(AnthropicOkHttpClient.fromEnv(), model) { i, o -> inTok += i; outTok += o }
        val failures = mutableListOf<String>()
        cases.forEachIndexed { i, case ->
            if (only != null && (i + 1) !in only) return@forEachIndexed
            val start = System.currentTimeMillis()
            val r = runBlocking { interpreter.interpret(case.text, InterpretContext(now, target = case.holding)) }
            val ms = System.currentTimeMillis() - start
            val problem = case.check(r)
            val line = "${i + 1}. ${if (problem == null) "PASS" else "FAIL"} (${ms}ms) ${case.text}${case.holding?.let { " [holding ${it.title}]" } ?: ""}\n     -> $r" +
                (problem?.let { "\n     expected: $it" } ?: "")
            println(line)
            if (problem != null) failures += line
        }
        println("Model $model: $inTok input tokens, $outTok output tokens")
        if (failures.isNotEmpty()) throw AssertionError("${failures.size} phrase(s) failed:\n" + failures.joinToString("\n"))
    }
}
