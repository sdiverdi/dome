package com.sdiverdi.dome.domain

import com.sdiverdi.dome.data.Command
import com.sdiverdi.dome.data.CommandDao
import com.sdiverdi.dome.data.CommandStatus
import com.sdiverdi.dome.data.Item
import com.sdiverdi.dome.data.ItemDao
import java.time.Clock
import java.time.ZonedDateTime

sealed interface Outcome {
    data class Added(val item: Item, val message: String) : Outcome
    data class Failed(val message: String) : Outcome
}

/**
 * Turns a line of input into a change. The raw text is stored first so it is never
 * lost, then interpreted. For now interpretation is [QuickParser]; the Claude
 * interpreter replaces it in milestone 3.
 */
class CommandProcessor(
    private val commandDao: CommandDao,
    private val itemDao: ItemDao,
    private val clock: Clock,
) {
    suspend fun submit(text: String): Outcome {
        val command = Command(text = text, createdAt = clock.instant())
        commandDao.insert(command)
        return process(command)
    }

    /** Interprets commands saved earlier but never processed (e.g. app closed, or offline). */
    suspend fun processPending() {
        commandDao.getPending().forEach { process(it) }
    }

    private suspend fun process(command: Command): Outcome {
        val now = ZonedDateTime.now(clock)
        val text = command.text
        return when (val result = QuickParser.parse(text, now)) {
            is ParseResult.Error -> {
                commandDao.update(command.copy(status = CommandStatus.FAILED, resultJson = result.message))
                Outcome.Failed(result.message)
            }
            is ParseResult.Ok -> {
                val d = result.draft
                val item = Item(
                    kind = d.kind,
                    title = d.title,
                    area = d.area,
                    dueAt = d.due?.toInstant(),
                    estimateMin = d.estimateMin,
                    startAt = d.start?.toInstant(),
                    endAt = d.end?.toInstant(),
                    sourceText = text,
                    createdAt = now.toInstant(),
                    updatedAt = now.toInstant(),
                )
                itemDao.upsert(item)
                commandDao.update(command.copy(status = CommandStatus.APPLIED))
                Outcome.Added(item, Format.confirmation(item, now.zone, now.toLocalDate()))
            }
        }
    }
}
