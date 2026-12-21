package com.sdiverdi.dome.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.sdiverdi.dome.DoMeApp
import com.sdiverdi.dome.data.Command
import com.sdiverdi.dome.data.CommandDao
import com.sdiverdi.dome.data.Item
import com.sdiverdi.dome.data.ItemDao
import com.sdiverdi.dome.domain.CommandProcessor
import com.sdiverdi.dome.domain.Outcome
import com.sdiverdi.dome.domain.DoneGroup
import com.sdiverdi.dome.domain.NextUp
import com.sdiverdi.dome.domain.Planner
import com.sdiverdi.dome.domain.TimelineSection
import com.sdiverdi.dome.domain.buildDoneList
import com.sdiverdi.dome.domain.buildTimeline
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.Duration
import java.time.ZonedDateTime

enum class Tab(val label: String) { NEXT("Next up"), TODO("To do"), DONE("Done") }

data class HomeUiState(
    val now: ZonedDateTime,
    val tab: Tab = Tab.NEXT,
    val nextUp: NextUp = NextUp(),
    val sections: List<TimelineSection> = emptyList(),
    val unresolved: List<Command> = emptyList(),
    val done: List<DoneGroup> = emptyList(),
    /** A command is being interpreted. */
    val busy: Boolean = false,
)

/** A snackbar message, optionally with an Undo action; [long] keeps answers on screen longer. */
data class UiMessage(val text: String, val long: Boolean = false, val undo: (suspend () -> Unit)? = null)

class HomeViewModel(
    private val processor: CommandProcessor,
    private val itemDao: ItemDao,
    private val commandDao: CommandDao,
    private val clock: Clock,
) : ViewModel() {

    private val tab = MutableStateFlow(Tab.NEXT)
    private val inFlight = MutableStateFlow(0)

    /** Re-evaluates the timeline every 30 s so items move into Overdue/Now on time. */
    private val ticker: Flow<ZonedDateTime> = flow {
        while (true) {
            emit(ZonedDateTime.now(clock))
            delay(30_000)
        }
    }

    private val base = combine(
        itemDao.observeOpen(), itemDao.observeDone(), commandDao.observeUnresolved(), ticker, tab,
    ) { open, done, unresolved, now, tab ->
        HomeUiState(now, tab, Planner.nextUp(open, now), buildTimeline(open, now), unresolved, buildDoneList(done, now))
    }

    val uiState: StateFlow<HomeUiState> = combine(base, inFlight) { state, n -> state.copy(busy = n > 0) }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeUiState(ZonedDateTime.now(clock)))

    init {
        viewModelScope.launch { processor.processPending() }
    }

    private val _messages = Channel<UiMessage>(Channel.BUFFERED)
    val messages: Flow<UiMessage> = _messages.receiveAsFlow()

    fun submit(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            inFlight.value++
            val outcome = try { processor.submit(trimmed) } finally { inFlight.value-- }
            when (outcome) {
                is Outcome.Applied -> {
                    if (outcome.showNext) tab.value = Tab.NEXT
                    _messages.send(UiMessage(outcome.message) { processor.undo(outcome.changes) })
                }
                is Outcome.Answered -> {
                    if (outcome.showNext) tab.value = Tab.NEXT
                    outcome.message?.let { _messages.send(UiMessage(it, long = true)) }
                }
                is Outcome.Failed -> _messages.send(UiMessage("Not understood: " + outcome.message, long = true))
                is Outcome.Queued -> _messages.send(UiMessage(outcome.message))
            }
        }
    }

    fun selectTab(selected: Tab) {
        tab.value = selected
    }

    fun complete(item: Item) = viewModelScope.launch {
        val now = clock.instant()
        itemDao.upsert(item.copy(doneAt = now, updatedAt = now))
        _messages.send(UiMessage("Done: ${item.title}") { itemDao.upsert(item) })
    }

    /** Hides a suggestion from Next up for an hour; it stays in To do. */
    fun skip(item: Item) = viewModelScope.launch {
        val now = clock.instant()
        itemDao.upsert(item.copy(snoozedUntil = now.plus(SKIP_DURATION), updatedAt = now))
        _messages.send(UiMessage("Skipped for an hour: ${item.title}") { itemDao.upsert(item) })
    }

    fun restore(item: Item) = viewModelScope.launch {
        itemDao.upsert(item.copy(doneAt = null, updatedAt = clock.instant()))
        _messages.send(UiMessage("Restored: ${item.title}") { itemDao.upsert(item) })
    }

    fun delete(item: Item) = viewModelScope.launch {
        itemDao.delete(item.id)
        _messages.send(UiMessage("Deleted: ${item.title}") { itemDao.upsert(item) })
    }

    fun dismiss(command: Command) = viewModelScope.launch { commandDao.delete(command.id) }

    fun runUndo(undo: suspend () -> Unit) = viewModelScope.launch { undo() }

    companion object {
        val SKIP_DURATION: Duration = Duration.ofHours(1)

        val Factory = viewModelFactory {
            initializer {
                val c = (this[APPLICATION_KEY] as DoMeApp).container
                HomeViewModel(c.commandProcessor, c.itemDao, c.commandDao, c.clock)
            }
        }
    }
}
