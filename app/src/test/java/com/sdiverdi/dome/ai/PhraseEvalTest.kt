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

    // Items 1-5 as the interpreter sees them; #4 was added last.
    private val items = listOf(
        item(Kind.TASK, "Buy milk", due = 2117),
        item(Kind.EVENT, "Dentist", start = 2415),
        item(Kind.TASK, "Send Q3 numbers to Dana", Area.WORK, due = 2512),
        item(Kind.TASK, "Look into a new bike"),
        item(Kind.TASK, "Call mom", done = true),
    )
    private val context = InterpretContext(now, items, lastAdded = items[3])

    private class Case(val text: String, val check: (Interpretation) -> String?)

    private fun one(r: Interpretation, op: Op): com.sdiverdi.dome.domain.Action? =
        r.actions.singleOrNull()?.takeIf { it.op == op }

    private fun expect(cond: Boolean, what: String) = if (cond) null else what

    private val cases = listOf(
        Case("d&d camp tomorrow leave at 8:45 a.m.") { r ->
            val a = one(r, Op.ADD_TASK) ?: return@Case "want one add_task"
            expect(a.due == at(12, 21, 8, 45) && a.title!!.contains("camp", true), "due tomorrow 8:45, title about camp")
        },
        Case("d&d camp Tuesday leave at 8:45 a.m.") { r ->
            expect(one(r, Op.ADD_TASK)?.due == at(12, 22, 8, 45), "task due Tue 8:45")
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
            if (r.actions.size != 2 || r.actions.any { it.op != Op.ADD_TASK }) return@Case "want two add_task"
            expect(r.actions[0].due == null && r.actions[1].due == at(12, 20, 15), "bread undated, grandma due today 15:00")
        },
        Case("push the dentist to 4") { r ->
            val a = one(r, Op.UPDATE) ?: return@Case "want one update"
            expect(a.ref == 2 && a.start == at(12, 24, 16), "update #2 start Thu 16:00")
        },
        Case("done with the milk") { r -> expect(one(r, Op.COMPLETE)?.ref == 1, "complete #1") },
        Case("actually I didn't call mom yet") { r -> expect(one(r, Op.REOPEN)?.ref == 5, "reopen #5") },
        Case("delete the bike thing") { r -> expect(one(r, Op.DELETE)?.ref == 4, "delete #4") },
        Case("move it to tomorrow") { r ->
            val a = one(r, Op.UPDATE) ?: return@Case "want one update"
            expect(a.ref == 4 && a.due == at(12, 21, 17), "update #4 due Mon 17:00")
        },
        Case("when is my dentist appointment?") { r ->
            expect(r.actions.isEmpty() && r.reply != null && !r.needsClarification, "an answer, no actions")
        },
        Case("what should I do next") { r -> expect(r.actions.isEmpty() && r.showNext, "show_next") },
        Case("pick up dry cleaning at 9") { r ->
            expect(one(r, Op.ADD_TASK)?.due == at(12, 21, 9), "due tomorrow 9:00 (9am passed)")
        },
        Case("renew passport next week") { r ->
            // On a Sunday, this week's Friday has passed, so "next week" is the coming week.
            expect(one(r, Op.ADD_TASK)?.due == at(12, 25, 17), "due Fri Dec 25 17:00")
        },
        Case("need to email Sarah today") { r ->
            expect(one(r, Op.ADD_TASK)?.due == at(12, 20, 17), "due today 17:00")
        },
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
            val r = runBlocking { interpreter.interpret(case.text, context) }
            val ms = System.currentTimeMillis() - start
            val problem = case.check(r)
            val line = "${i + 1}. ${if (problem == null) "PASS" else "FAIL"} (${ms}ms) ${case.text}\n     -> $r" +
                (problem?.let { "\n     expected: $it" } ?: "")
            println(line)
            if (problem != null) failures += line
        }
        println("Model $model: $inTok input tokens, $outTok output tokens")
        if (failures.isNotEmpty()) throw AssertionError("${failures.size} phrase(s) failed:\n" + failures.joinToString("\n"))
    }
}
