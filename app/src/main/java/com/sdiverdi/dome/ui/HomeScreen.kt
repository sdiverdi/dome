package com.sdiverdi.dome.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sdiverdi.dome.R
import com.sdiverdi.dome.data.Command
import com.sdiverdi.dome.data.CommandStatus
import com.sdiverdi.dome.data.Item
import com.sdiverdi.dome.data.Kind
import com.sdiverdi.dome.domain.Format
import com.sdiverdi.dome.domain.Section
import kotlinx.coroutines.launch

/** Starts and ends push-to-talk; [target] is the item held, or null for the mic button. */
class Talk(val start: (target: Item?) -> Unit, val release: () -> Unit, val targetId: String?)

@Composable
fun HomeScreen(viewModel: HomeViewModel = viewModel(factory = HomeViewModel.Factory)) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var input by rememberSaveable { mutableStateOf("") }
    var typing by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current

    val voice = remember {
        VoiceCapture(
            context,
            onResult = { text, target ->
                viewModel.submit(text, target)
                // A new item goes to To do; a change to a done item keeps the Done tab.
                if (viewModel.uiState.value.tab == Tab.DONE && target == null) viewModel.selectTab(Tab.TODO)
            },
            onNothingHeard = { viewModel.say("Didn't catch that. Hold while you speak.") },
        )
    }
    DisposableEffect(voice) { onDispose { voice.destroy() } }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) viewModel.say("Microphone ready. Hold to talk.") else viewModel.say("DoMe needs the microphone to listen.")
    }
    // Reminders need notification permission (Android 13+); ask once at launch.
    val notifyPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) viewModel.say("Reminders are off. Allow notifications for DoMe in Settings to get them.")
    }
    LaunchedEffect(Unit) {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) notifyPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    val talk = Talk(
        start = { target ->
            when {
                ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED ->
                    permission.launch(Manifest.permission.RECORD_AUDIO)
                !voice.available -> viewModel.say("No speech recognizer on this phone.")
                else -> {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    voice.start(target)
                }
            }
        },
        release = { voice.release() },
        targetId = voice.target?.id,
    )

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
            Column(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars))) {
                if (voice.active) ListeningCard(voice.transcript, voice.target)
                // A thin bar while a command is being interpreted.
                if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth()) else Spacer(Modifier.height(4.dp))
                if (typing) {
                    TextInput(
                        text = input,
                        onTextChange = { input = it },
                        onSubmit = {
                            viewModel.submit(input)
                            input = ""
                            if (state.tab == Tab.DONE) viewModel.selectTab(Tab.TODO)
                        },
                        onClose = { typing = false },
                    )
                } else {
                    TalkBar(talk, listening = voice.active && voice.target == null, onKeyboard = { typing = true })
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        val modifier = Modifier.fillMaxSize().padding(padding)
        when (state.tab) {
            Tab.NEXT -> NextUpPane(
                state = state,
                talk = talk,
                onDone = viewModel::complete,
                onSkip = viewModel::skip,
                modifier = modifier,
            )
            Tab.TODO -> if (state.sections.isEmpty() && state.unresolved.isEmpty()) {
                EmptyMessage("Nothing to do. Hold the mic and say what's on your mind.", modifier)
            } else {
                LazyColumn(modifier, contentPadding = PaddingValues(vertical = 8.dp)) {
                    todoList(state, viewModel, talk, onEdit = { command ->
                        input = command.text
                        typing = true
                        viewModel.dismiss(command)
                    })
                }
            }
            Tab.DONE -> if (state.done.isEmpty()) {
                EmptyMessage("Nothing done yet. Swipe an item right in To do to finish it.", modifier)
            } else {
                LazyColumn(modifier, contentPadding = PaddingValues(vertical = 8.dp)) {
                    for (group in state.done) {
                        item(key = "done-" + group.label) { HeaderText(group.label) }
                        items(group.items, key = { it.id }) { item ->
                            SwipeRow(
                                right = SwipeAction("Delete", destructive = true) { viewModel.delete(item) },
                                left = SwipeAction("Back to To do") { viewModel.restore(item) },
                            ) {
                                ItemContent(
                                    item = item,
                                    subtitle = "Done " + Format.time(item.doneAt!!, state.now.zone) +
                                        " · " + Format.schedule(item, state.now.zone, state.now.toLocalDate(), withDay = true),
                                    zone = state.now.zone,
                                    talk = talk,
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

private fun LazyListScope.todoList(state: HomeUiState, viewModel: HomeViewModel, talk: Talk, onEdit: (Command) -> Unit) {
    for (section in state.sections) {
        item(key = section.section.name) {
            HeaderText(
                section.section.label,
                if (section.section == Section.OVERDUE) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            )
        }
        val withDay = section.section == Section.OVERDUE || section.section == Section.LATER
        items(section.items, key = { it.id }) { item ->
            SwipeRow(
                right = SwipeAction("Done") { viewModel.complete(item) },
                left = null,
            ) {
                ItemContent(
                    item = item,
                    subtitle = if (item.kind == Kind.EVENT) Format.eventDetail(item, state.now.zone, state.now.toLocalDate(), withDay)
                    else Format.schedule(item, state.now.zone, state.now.toLocalDate(), withDay),
                    zone = state.now.zone,
                    subtitleColor = if (section.section == Section.OVERDUE) MaterialTheme.colorScheme.error else null,
                    talk = talk,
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

/** What a swipe in one direction does: its label, and whether it destroys (shown in red). */
private class SwipeAction(val label: String, val destructive: Boolean = false, val run: () -> Unit)

/**
 * A row with an action for each swipe direction. Swiping right moves an item toward the tab on
 * the right (To do → Done → deleted), swiping left moves it back. A null action disables that side.
 */
@Composable
private fun SwipeRow(
    right: SwipeAction?,
    left: SwipeAction?,
    content: @Composable () -> Unit,
) {
    val state = rememberSwipeToDismissBoxState()
    LaunchedEffect(state.currentValue) {
        when (state.currentValue) {
            SwipeToDismissBoxValue.StartToEnd -> right?.run?.invoke()
            SwipeToDismissBoxValue.EndToStart -> left?.run?.invoke()
            SwipeToDismissBoxValue.Settled -> return@LaunchedEffect
        }
        // If the row is still on screen afterwards (e.g. Undo), it should not stay swiped.
        state.snapTo(SwipeToDismissBoxValue.Settled)
    }
    SwipeToDismissBox(
        state = state,
        enableDismissFromStartToEnd = right != null,
        enableDismissFromEndToStart = left != null,
        backgroundContent = {
            val toRight = state.dismissDirection == SwipeToDismissBoxValue.StartToEnd
            val action = if (toRight) right else left
            if (action != null) {
                val colors = MaterialTheme.colorScheme
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(if (action.destructive) colors.errorContainer else colors.primaryContainer)
                        .padding(horizontal = 24.dp),
                    // The label sits on the side the row is moving away from.
                    contentAlignment = if (toRight) Alignment.CenterStart else Alignment.CenterEnd,
                ) {
                    Text(
                        action.label,
                        color = if (action.destructive) colors.onErrorContainer else colors.onPrimaryContainer,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        },
    ) {
        Box(Modifier.background(MaterialTheme.colorScheme.background)) { content() }
    }
}

/**
 * An item row. Events show their time in a column on the left, because they happen at it;
 * tasks show an open circle, because they can be done any time before their due. Press and
 * hold the row to speak a change to it.
 */
@Composable
private fun ItemContent(
    item: Item,
    subtitle: String?,
    zone: java.time.ZoneId,
    talk: Talk,
    subtitleColor: Color? = null,
    dimmed: Boolean = false,
) {
    val selected = talk.targetId == item.id
    Row(
        Modifier
            .fillMaxWidth()
            .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
            .holdToTalk(item.id, afterLongPress = true, onStart = { talk.start(item) }, onRelease = talk.release)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        KindMarker(item, zone, dimmed)
        Column(Modifier.weight(1f)) {
            Text(
                item.title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (item.kind == Kind.EVENT) FontWeight.Medium else null,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                color = if (dimmed) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            )
            if (subtitle != null) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = subtitleColor ?: MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** The left column of a row: an event's start time, or a task's open circle. */
@Composable
private fun KindMarker(item: Item, zone: java.time.ZoneId, dimmed: Boolean = false) {
    Box(Modifier.width(64.dp), contentAlignment = Alignment.CenterStart) {
        val start = item.startAt
        if (item.kind == Kind.EVENT && start != null) {
            val (clock, half) = Format.time(start, zone).split(Regex("[\\s\u202F]")).let { it[0] to it.getOrElse(1) { "" } }
            val color = if (dimmed) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.tertiary
            Column {
                Text(clock, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = color)
                Text(half, style = MaterialTheme.typography.labelSmall, color = color)
            }
        } else {
            Box(
                Modifier
                    .padding(start = 4.dp)
                    .size(20.dp)
                    .border(2.dp, MaterialTheme.colorScheme.outline, CircleShape),
            )
        }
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
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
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
        TextButton(onClick = onDismiss) { Text("Clear") }
    }
}

/** What is being heard, shown above the mic while holding. */
@Composable
private fun ListeningCard(transcript: String, target: Item?) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                if (target != null) "Listening · about \"${target.title}\"" else "Listening…",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                transcript.ifEmpty { "…" },
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
        }
    }
}

/** The big hold-to-talk button, with a keyboard fallback. */
@Composable
private fun TalkBar(talk: Talk, listening: Boolean, onKeyboard: () -> Unit) {
    Box(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
        IconButton(onClick = onKeyboard, modifier = Modifier.align(Alignment.CenterStart).padding(start = 16.dp)) {
            Icon(painterResource(R.drawable.ic_keyboard), contentDescription = "Type instead", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Surface(
            shape = CircleShape,
            color = if (listening) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary,
            shadowElevation = 4.dp,
            modifier = Modifier
                .align(Alignment.Center)
                .size(if (listening) 88.dp else 76.dp)
                .holdToTalk(Unit, afterLongPress = false, onStart = { talk.start(null) }, onRelease = talk.release),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    painterResource(R.drawable.ic_mic),
                    contentDescription = "Hold to talk",
                    tint = if (listening) MaterialTheme.colorScheme.onTertiary else MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(36.dp),
                )
            }
        }
        if (!listening) {
            Text(
                "Hold to talk",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.align(Alignment.CenterEnd).padding(end = 20.dp),
            )
        }
    }
}

@Composable
private fun TextInput(text: String, onTextChange: (String) -> Unit, onSubmit: () -> Unit, onClose: () -> Unit) {
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { focusRequester.requestFocus() }
    Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onClose) {
            Icon(painterResource(R.drawable.ic_mic), contentDescription = "Talk instead", tint = MaterialTheme.colorScheme.primary)
        }
        OutlinedTextField(
            value = text,
            onValueChange = onTextChange,
            modifier = Modifier.weight(1f).focusRequester(focusRequester),
            placeholder = { Text("Add, change or ask anything") },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { if (text.isNotBlank()) onSubmit() }),
            singleLine = true,
        )
        TextButton(onClick = onSubmit, enabled = text.isNotBlank()) { Text("Add") }
    }
}

@Composable
private fun NextUpPane(
    state: HomeUiState,
    talk: Talk,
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
            val selected = talk.targetId == suggestion.id
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.primaryContainer,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .holdToTalk(suggestion.id, afterLongPress = true, onStart = { talk.start(suggestion) }, onRelease = talk.release),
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
                val selected = talk.targetId == item.id
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                        .holdToTalk(item.id, afterLongPress = true, onStart = { talk.start(item) }, onRelease = talk.release),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    KindMarker(item, zone)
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
