package com.sdiverdi.dome.ui

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.launch
import com.sdiverdi.dome.data.Area
import com.sdiverdi.dome.data.Command
import com.sdiverdi.dome.data.Item
import com.sdiverdi.dome.domain.Format
import com.sdiverdi.dome.domain.Section
import java.time.ZonedDateTime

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
                    duration = SnackbarDuration.Short,
                )
                if (result == SnackbarResult.ActionPerformed) msg.undo?.let(viewModel::runUndo)
            }
        }
    }

    Scaffold(
        topBar = { AreaFilterBar(state.areaFilter, viewModel::setAreaFilter) },
        bottomBar = {
            CommandInput(
                text = input,
                onTextChange = { input = it },
                onSubmit = {
                    viewModel.submit(input)
                    input = ""
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        if (state.sections.isEmpty() && state.unresolved.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                Text(
                    "Nothing to do. Type something below.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            return@Scaffold
        }
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(vertical = 8.dp),
        ) {
            for (section in state.sections) {
                item(key = section.section.name) { SectionHeader(section.section) }
                items(section.items, key = { it.id }) { item ->
                    ItemRow(
                        item = item,
                        now = state.now,
                        overdue = section.section == Section.OVERDUE,
                        withDay = section.section == Section.OVERDUE || section.section == Section.LATER,
                        onComplete = { viewModel.complete(item) },
                        onDelete = { viewModel.delete(item) },
                    )
                }
            }
            if (state.unresolved.isNotEmpty()) {
                item(key = "unresolved") { HeaderText("Not understood") }
                items(state.unresolved, key = { it.id }) { command ->
                    UnresolvedRow(
                        command = command,
                        onEdit = {
                            input = command.text
                            viewModel.dismiss(command)
                        },
                        onDismiss = { viewModel.dismiss(command) },
                    )
                }
            }
        }
    }
}

@Composable
private fun AreaFilterBar(selected: Area?, onSelect: (Area?) -> Unit) {
    Row(
        Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FilterChip(selected = selected == null, onClick = { onSelect(null) }, label = { Text("All") })
        FilterChip(selected = selected == Area.WORK, onClick = { onSelect(Area.WORK) }, label = { Text("Work") })
        FilterChip(selected = selected == Area.PERSONAL, onClick = { onSelect(Area.PERSONAL) }, label = { Text("Personal") })
    }
}

@Composable
private fun SectionHeader(section: Section) = HeaderText(
    section.label,
    color = if (section == Section.OVERDUE) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
)

@Composable
private fun HeaderText(text: String, color: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.primary) {
    Text(
        text,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.Bold,
        color = color,
    )
}

@Composable
private fun ItemRow(
    item: Item,
    now: ZonedDateTime,
    overdue: Boolean,
    withDay: Boolean,
    onComplete: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onComplete, onLongClick = onDelete)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = false, onCheckedChange = { onComplete() })
        Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
            Text(item.title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                Format.schedule(item, now.zone, now.toLocalDate(), withDay),
                style = MaterialTheme.typography.bodySmall,
                color = if (overdue) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            Format.area(item.area),
            modifier = Modifier.padding(horizontal = 12.dp),
            style = MaterialTheme.typography.labelSmall,
            color = if (item.area == Area.WORK) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.secondary,
        )
    }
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
private fun CommandInput(text: String, onTextChange: (String) -> Unit, onSubmit: () -> Unit) {
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { focusRequester.requestFocus() }

    Row(
        modifier = Modifier.fillMaxWidth().imePadding().padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OutlinedTextField(
            value = text,
            onValueChange = onTextChange,
            modifier = Modifier.weight(1f).focusRequester(focusRequester),
            placeholder = { Text("dentist @ thu 3-4pm") },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { if (text.isNotBlank()) onSubmit() }),
            singleLine = true,
        )
        TextButton(onClick = onSubmit, enabled = text.isNotBlank()) { Text("Add") }
    }
}
