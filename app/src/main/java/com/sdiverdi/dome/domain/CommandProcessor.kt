package com.sdiverdi.dome.domain

import com.sdiverdi.dome.data.Command
import com.sdiverdi.dome.data.CommandDao
import com.sdiverdi.dome.data.CommandStatus
import com.sdiverdi.dome.data.ItemDao
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Clock
import java.time.Duration
import java.time.ZonedDateTime

sealed interface Outcome {
    /** Items changed; undo reverts [changes]. */
    data class Applied(val message: String, val changes: List<Change>, val showNext: Boolean = false) : Outcome
    /** A question was answered, or the user asked what to do next. */
    data class Answered(val message: String?, val showNext: Boolean) : Outcome
    /** Not understood or invalid; the text stays in the list to edit. */
    data class Failed(val message: String) : Outcome
    /** The interpreter couldn't be reached; the text is kept and retried later. */
    data class Queued(val message: String) : Outcome
}

/**
 * Turns a line of input into changes. The raw text is stored first so it is never lost,
 * then interpreted and applied.
 */
class CommandProcessor(
    private val commandDao: CommandDao,
    private val itemDao: ItemDao,
    private val interpreter: CommandInterpreter,
    private val clock: Clock,
) {
    /** One command at a time, so retries and new input never interpret the same text twice. */
    private val mutex = Mutex()

    suspend fun submit(text: String): Outcome {
        val command = Command(text = text, createdAt = clock.instant())
        commandDao.insert(command)
        return mutex.withLock { process(command) }
    }

    /** Interprets commands saved earlier but not processed (app closed, or offline). */
    suspend fun processPending(): List<Outcome> = mutex.withLock {
        val outcomes = mutableListOf<Outcome>()
        for (command in commandDao.getPending()) {
            val outcome = process(command)
            outcomes += outcome
            if (outcome is Outcome.Queued) break // still offline; try again later
        }
        outcomes
    }

    /** Reverts an applied command's changes. */
    suspend fun undo(changes: List<Change>) {
        for (c in changes.asReversed()) {
            if (c.before == null) itemDao.delete(c.after!!.id) else itemDao.upsert(c.before)
        }
    }

    private suspend fun process(command: Command): Outcome {
        val now = ZonedDateTime.now(clock)
        val context = InterpretContext(
            now = now,
            items = itemDao.getOpen() + itemDao.getDoneSince(now.toInstant().minus(RECENT_DONE)),
            lastAdded = itemDao.getLastAdded(),
        )
        val interpretation = try {
            interpreter.interpret(command.text, context)
        } catch (e: InterpreterUnavailable) {
            commandDao.update(command.copy(status = CommandStatus.PENDING, resultJson = e.message))
            return Outcome.Queued("Saved. ${e.message}, will retry.")
        }

        if (interpretation.needsClarification || (interpretation.actions.isEmpty() && interpretation.reply == null && !interpretation.showNext)) {
            val message = interpretation.reply ?: "Not understood"
            commandDao.update(command.copy(status = CommandStatus.FAILED, resultJson = message))
            return Outcome.Failed(message)
        }
        if (interpretation.actions.isEmpty()) {
            commandDao.update(command.copy(status = CommandStatus.ANSWERED, resultJson = interpretation.reply))
            return Outcome.Answered(interpretation.reply, interpretation.showNext)
        }
        return when (val result = ActionApplier.apply(interpretation.actions, context, command.text)) {
            is ApplyResult.Rejected -> {
                commandDao.update(command.copy(status = CommandStatus.FAILED, resultJson = result.message))
                Outcome.Failed(result.message)
            }
            is ApplyResult.Ok -> {
                for (c in result.changes) {
                    if (c.after == null) itemDao.delete(c.before!!.id) else itemDao.upsert(c.after)
                }
                commandDao.update(command.copy(status = CommandStatus.APPLIED, resultJson = result.message))
                Outcome.Applied(result.message, result.changes, interpretation.showNext)
            }
        }
    }

    companion object {
        /** Completed items the interpreter is shown, so "not done" or "undo that" can find them. */
        val RECENT_DONE: Duration = Duration.ofDays(2)
    }
}
