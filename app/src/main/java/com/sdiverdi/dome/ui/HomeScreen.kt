package com.sdiverdi.dome.ui

import androidx.compose.foundation.background
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.Button
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import com.sdiverdi.dome.BuildConfig
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sdiverdi.dome.data.Command
import com.sdiverdi.dome.data.CommandStatus
import com.sdiverdi.dome.data.Item
import com.sdiverdi.dome.domain.Format
import com.sdiverdi.dome.domain.Section
import kotlinx.coroutines.launch

@Composable
fun HomeScreen(viewModel: HomeViewModel = viewModel(factory = HomeViewModel.Factory)) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var input by rememberSaveable { mutableStateOf("") }

    LaunchedEffect(Unit) {
        viewModel.messages.collect { msg ->
            // A new confirmation replaces the one showing instead of queueing behind it.
            snackbar.currentSnackbarData?.dismiss()
            launch {
                val result = snackbar.showSnackbar(
                    message = msg.text,
                    actionLabel = if (msg.undo != null) "Undo" else null,
                    duration = if (msg.long) SnackbarDuration.Long else SnackbarDuration.Short,
                )
                if (result == SnackbarResult.ActionPerformed) msg.undo?.let(viewModel::runUndo)
            }
        }
    }

    Scaffold(
        topBar = {
            PrimaryTabRow(selectedTabIndex = state.tab.ordinal, modifier = Modifier.statusBarsPadding()) {
                for (tab in Tab.entries) {
                    Tab(selected = state.tab == tab, onClick = { viewModel.selectTab(tab) }, text = { Text(tab.label) })
                }
            }
        },
        bottomBar = {
            CommandInput(
                text = input,
                busy = state.busy,
                onTextChange = { input = it },
                onSubmit = {
                    viewModel.submit(input)
                    input = ""
                    if (state.tab == Tab.DONE) viewModel.selectTab(Tab.TODO)
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        val modifier = Modifier.fillMaxSize().padding(padding)
        when (state.tab) {
            Tab.NEXT -> NextUpPane(
                state = state,
                onDone = viewModel::complete,
                onSkip = viewModel::skip,
                modifier = modifier,
            )
            Tab.TODO -> if (state.sections.isEmpty() && state.unresolved.isEmpty()) {
                EmptyMessage("Nothing to do. Type something below.", modifier)
            } else {
                LazyColumn(modifier, contentPadding = PaddingValues(vertical = 8.dp)) {
                    todoList(state, viewModel, onEdit = { command ->
                        input = command.text
                        viewModel.dismiss(command)
                    })
                }
            }
            Tab.DONE -> if (state.done.isEmpty()) {
                EmptyMessage("Nothing done yet. Swipe an item right to complete it.", modifier)
            } else {
                LazyColumn(modifier, contentPadding = PaddingValues(vertical = 8.dp)) {
                    for (group in state.done) {
                        item(key = "done-" + group.label) { HeaderText(group.label) }
                        items(group.items, key = { it.id }) { item ->
                            SwipeRow(actionLabel = "Restore", onSwipe = { viewModel.restore(item) }) {
                                ItemContent(
                                    item = item,
                                    subtitle = "Done " + Format.time(item.doneAt!!, state.now.zone) +
                                        " · " + Format.schedule(item, state.now.zone, state.now.toLocalDate(), withDay = true),
                                    onLongPress = { viewModel.delete(item) },
                                    dimmed = true,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun LazyListScope.todoList(state: HomeUiState, viewModel: HomeViewModel, onEdit: (Command) -> Unit) {
    for (section in state.sections) {
        item(key = section.section.name) {
            HeaderText(
                section.section.label,
                if (section.section == Section.OVERDUE) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            )
        }
        val withDay = section.section == Section.OVERDUE || section.section == Section.LATER
        items(section.items, key = { it.id }) { item ->
            SwipeRow(actionLabel = "Done", onSwipe = { viewModel.complete(item) }) {
                ItemContent(
                    item = item,
                    subtitle = Format.schedule(item, state.now.zone, state.now.toLocalDate(), withDay),
                    subtitleColor = if (section.section == Section.OVERDUE) MaterialTheme.colorScheme.error else null,
                    onLongPress = { viewModel.delete(item) },
                )
            }
        }
    }
    val (waiting, failed) = state.unresolved.partition { it.status == CommandStatus.PENDING }
    if (waiting.isNotEmpty()) {
        item(key = "waiting") { HeaderText("Waiting to be processed") }
        items(waiting, key = { it.id }) { command ->
            UnresolvedRow(command, onEdit = { onEdit(command) }, onDismiss = { viewModel.dismiss(command) })
        }
    }
    if (failed.isNotEmpty()) {
        item(key = "unresolved") { HeaderText("Not understood") }
        items(failed, key = { it.id }) { command ->
            UnresolvedRow(command, onEdit = { onEdit(command) }, onDismiss = { viewModel.dismiss(command) })
        }
    }
}

/** A row that triggers [onSwipe] when swiped to the right. */
@Composable
private fun SwipeRow(actionLabel: String, onSwipe: () -> Unit, content: @Composable () -> Unit) {
    val state = rememberSwipeToDismissBoxState()
    LaunchedEffect(state.currentValue) {
        if (state.currentValue == SwipeToDismissBoxValue.StartToEnd) {
            onSwipe()
            // If the row is still on screen afterwards (e.g. Undo), it should not stay swiped.
            state.snapTo(SwipeToDismissBoxValue.Settled)
        }
    }
    SwipeToDismissBox(
        state = state,
        enableDismissFromEndToStart = false,
        backgroundContent = {
            Box(
                Modifier.fillMaxSize().background(MaterialTheme.colorScheme.primaryContainer).padding(horizontal = 24.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(actionLabel, color = MaterialTheme.colorScheme.onPrimaryContainer, fontWeight = FontWeight.Bold)
            }
        },
    ) {
        Box(Modifier.background(MaterialTheme.colorScheme.background)) { content() }
    }
}

@Composable
private fun ItemContent(
    item: Item,
    subtitle: String,
    onLongPress: () -> Unit,
    subtitleColor: Color? = null,
    dimmed: Boolean = false,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = {}, onLongClick = onLongPress)
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Text(
            item.title,
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            color = if (dimmed) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
        )
        Text(
            subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = subtitleColor ?: MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun EmptyMessage(text: String, modifier: Modifier) {
    Box(modifier.padding(32.dp), contentAlignment = Alignment.Center) {
        Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun HeaderText(text: String, color: Color = MaterialTheme.colorScheme.primary) {
    Text(
        text,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.Bold,
        color = color,
    )
}

@Composable
private fun UnresolvedRow(command: Command, onEdit: () -> Unit, onDismiss: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().combinedClickable(onClick = onEdit, onLongClick = onDismiss).padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(command.text, style = MaterialTheme.typography.bodyLarge)
            Text(
                command.resultJson ?: "Waiting to be processed",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        TextButton(onClick = onEdit) { Text("Edit") }
    }
}

@Composable
private fun CommandInput(text: String, busy: Boolean, onTextChange: (String) -> Unit, onSubmit: () -> Unit) {
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { focusRequester.requestFocus() }

    // Sit above the keyboard when it is open, and above the system navigation bar when it is not.
    Column(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars))) {
    // A thin bar while a command is being interpreted; input stays usable meanwhile.
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth()) else Spacer(Modifier.height(4.dp))
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OutlinedTextField(
            value = text,
            onValueChange = onTextChange,
            modifier = Modifier.weight(1f).focusRequester(focusRequester),
            placeholder = {
                Text(if (BuildConfig.ANTHROPIC_API_KEY.isNotBlank()) "Add, change or ask anything" else "dentist @ thu 3-4pm, or just an idea")
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { if (text.isNotBlank()) onSubmit() }),
            singleLine = true,
        )
        TextButton(onClick = onSubmit, enabled = text.isNotBlank()) { Text("Add") }
    }
    }
}

@Composable
private fun NextUpPane(
    state: HomeUiState,
    onDone: (Item) -> Unit,
    onSkip: (Item) -> Unit,
    modifier: Modifier,
) {
    val next = state.nextUp
    val zone = state.now.zone
    val today = state.now.toLocalDate()
    Column(
        modifier.verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        next.current?.let { event ->
            InfoLine("Now", "${event.title} until ${Format.time(event.endAt ?: event.startAt!!, zone)}")
        }

        val suggestion = next.suggestion
        if (suggestion == null) {
            Text(
                "Nothing to do right now.",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 24.dp),
            )
        } else {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (next.current != null) "After that" else "Next up",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                    Text(
                        suggestion.title,
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                    Text(
                        next.reason,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { onDone(suggestion) }) { Text("Done") }
                        OutlinedButton(onClick = { onSkip(suggestion) }) { Text("Not now") }
                    }
                }
            }
        }

        next.nextEvent?.let { event ->
            val start = event.startAt!!
            val mins = java.time.Duration.between(state.now.toInstant(), start).toMinutes().toInt()
            val whenText = if (mins < 120) "in ${Format.estimate(maxOf(mins, 1))}" else
                Format.day(start.atZone(zone).toLocalDate(), today) + " " + Format.time(start, zone)
            InfoLine("Next event", "${event.title} $whenText")
        }

        if (next.then.isNotEmpty()) {
            Text(
                "Then",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(top = 8.dp),
            )
            for (item in next.then) {
                Column {
                    Text(item.title, style = MaterialTheme.typography.bodyLarge)
                    Text(
                        Format.schedule(item, zone, today, withDay = true),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun InfoLine(label: String, text: String) {
    Row(verticalAlignment = Alignment.Top) {
        Text(
            label,
            modifier = Modifier.width(96.dp),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary,
        )
        Text(text, style = MaterialTheme.typography.bodyLarge)
    }
}
