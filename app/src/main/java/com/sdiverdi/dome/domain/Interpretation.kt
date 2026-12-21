package com.sdiverdi.dome.domain

import com.sdiverdi.dome.data.Area
import com.sdiverdi.dome.data.Item
import com.sdiverdi.dome.data.Kind
import java.time.LocalDateTime
import java.time.ZonedDateTime

enum class Op { ADD_TASK, ADD_EVENT, UPDATE, COMPLETE, DELETE, REOPEN }

/**
 * One change asked for by a command. Times are local wall-clock times in the phone's zone.
 * [ref] is a 1-based index into the item list the interpreter was shown.
 */
data class Action(
    val op: Op,
    val ref: Int? = null,
    val title: String? = null,
    val due: LocalDateTime? = null,
    /** UPDATE: remove the deadline, making the task an Anytime item. */
    val clearDue: Boolean = false,
    val start: LocalDateTime? = null,
    val end: LocalDateTime? = null,
    val estimateMin: Int? = null,
    val area: Area? = null,
)

/** What a line of input means. */
data class Interpretation(
    val actions: List<Action> = emptyList(),
    /** An answer to a question, or the question to ask back when [needsClarification]. */
    val reply: String? = null,
    val needsClarification: Boolean = false,
    /** The user asked what to do next: show the Next up tab. */
    val showNext: Boolean = false,
)

/** What the interpreter is shown besides the text: the time and the items it may refer to. */
data class InterpretContext(
    val now: ZonedDateTime,
    /** Open items first, then recently completed ones; [Action.ref] indexes this list from 1. */
    val items: List<Item>,
    /** The item added most recently, which "it" usually refers to. */
    val lastAdded: Item?,
)

interface CommandInterpreter {
    /**
     * @throws InterpreterUnavailable when the interpreter can't be reached; the command
     *   stays pending and is retried later.
     */
    suspend fun interpret(text: String, context: InterpretContext): Interpretation
}

class InterpreterUnavailable(message: String, cause: Throwable? = null) : Exception(message, cause)

/** The offline fallback: the rule-based [QuickParser], which can only add items. */
class QuickInterpreter : CommandInterpreter {
    override suspend fun interpret(text: String, context: InterpretContext): Interpretation =
        when (val r = QuickParser.parse(text, context.now)) {
            is ParseResult.Error -> Interpretation(reply = r.message, needsClarification = true)
            is ParseResult.Ok -> {
                val d = r.draft
                val op = if (d.kind == Kind.EVENT) Op.ADD_EVENT else Op.ADD_TASK
                Interpretation(
                    actions = listOf(
                        Action(
                            op = op,
                            title = d.title,
                            due = d.due?.toLocalDateTime(),
                            start = d.start?.toLocalDateTime(),
                            end = d.end?.toLocalDateTime(),
                            estimateMin = d.estimateMin,
                            area = d.area,
                        ),
                    ),
                )
            }
        }
}
