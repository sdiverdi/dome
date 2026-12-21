package com.sdiverdi.dome.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import java.time.Instant
import java.util.UUID

enum class Kind { TASK, EVENT }

enum class Area { WORK, PERSONAL }

/** A task (deadline + optional estimate) or an event (fixed start/end). */
@Entity(tableName = "items", indices = [Index("doneAt")])
data class Item(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val kind: Kind,
    val title: String,
    val area: Area,
    /** TASK: the deadline. */
    val dueAt: Instant? = null,
    /** TASK: expected minutes to complete, if known. */
    val estimateMin: Int? = null,
    /** EVENT: start and end. */
    val startAt: Instant? = null,
    val endAt: Instant? = null,
    val doneAt: Instant? = null,
    val snoozedUntil: Instant? = null,
    /** The command text this item came from. */
    val sourceText: String,
    val createdAt: Instant,
    val updatedAt: Instant,
) {
    /** The time the item sorts by: a task's deadline or an event's start. */
    val anchor: Instant? get() = if (kind == Kind.EVENT) startAt else dueAt
}

enum class CommandStatus { PENDING, APPLIED, ANSWERED, FAILED }

/** Raw input, saved before it is interpreted so nothing typed is ever lost. */
@Entity(tableName = "commands", indices = [Index("status")])
data class Command(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val text: String,
    val createdAt: Instant,
    val status: CommandStatus = CommandStatus.PENDING,
    /** The item the user was holding while speaking, if any; the command is about it. */
    val targetItemId: String? = null,
    /** The interpreter's action as JSON, or an error message. */
    val resultJson: String? = null,
)
