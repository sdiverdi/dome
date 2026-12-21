package com.sdiverdi.dome.domain

import com.sdiverdi.dome.data.Area
import com.sdiverdi.dome.data.Item
import com.sdiverdi.dome.data.Kind
import java.time.LocalDateTime
import java.time.ZonedDateTime

enum class Op { ADD_TASK, ADD_EVENT, UPDATE, COMPLETE, DELETE, REOPEN }

/** One change asked for by a command. Times are local wall-clock times in the phone's zone. */
data class Action(
    val op: Op,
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
    /** Why nothing could be done, when [needsClarification]. */
    val reply: String? = null,
    val needsClarification: Boolean = false,
)

/**
 * What the interpreter is shown besides the text. Without a [target] (the mic, or typing) the
 * input only adds new items. With one (the item held while speaking) it only changes that item.
 */
data class InterpretContext(
    val now: ZonedDateTime,
    val target: Item? = null,
) {
    val adding: Boolean get() = target == null
}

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
        // The rule-based parser can't edit; holding an item needs Claude.
        if (!context.adding) Interpretation(reply = "Changing an item needs Claude", needsClarification = true)
        else when (val r = QuickParser.parse(text, context.now)) {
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
