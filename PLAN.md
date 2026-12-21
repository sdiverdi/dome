# DoMe — Requirements & Plan

App name **DoMe**, package `com.sdiverdi.dome`.

A personal Android app on a Moto G 2025 that keeps work and personal todos in one place. **One text input is the whole interface:** you type or say what you want, and the app works out whether to add, edit, complete or answer a question. It tells you what to do next and notifies you when it's time.

## Decisions

| Topic | Decision |
|---|---|
| Platform | Android only. Kotlin + Jetpack Compose (Material 3). Min SDK 26, compile SDK 36.1, AGP 9.1.1, Gradle 9.3.1 |
| Dependency wiring | Passed by hand through one `AppContainer`, without Hilt (small app; one less code generator) |
| Audience | Just me, sideloaded |
| Capture | Only on the phone, typed or dictated |
| Storage | Room (SQLite) on the phone. No cloud sync |
| Interpreting text | Claude API (cloud) behind a swappable interface. Default model `claude-opus-5-5` at low effort; `claude-haiku-5-5` is a setting for lower cost |
| Calendar | Reads the personal Google calendar already synced to the phone, through Android's built-in calendar access. No Google sign-in; it never writes to the calendar |
| Work calendar | Not accessible. Work meetings are typed or dictated in as events |
| Overdue items | Stay in place, marked overdue, until I deal with them. No automatic nagging to reschedule |

## Interaction model

### The input
- The app opens straight to the input with the keyboard up, plus a mic button that uses Android speech recognition.
- Every line I enter is a **command**, and the interpreter decides what kind:
  - **Add:** "dentist thu 3–4pm", "send Q3 numbers to Dana by Fri noon, ~1h"
  - **Edit:** "push the dentist to 4", "Q3 numbers is more like 2 hours"
  - **Complete or delete:** "done with Q3 numbers", "cancel the dentist"
  - **Ask:** "what's next?", "what's left today?", "am I free at 2?"
- **Confirm, don't ask.** The result is shown as one line, such as *"Added: Send Q3 numbers · due Fri 12:00 · ~1h · Work"*, with **Undo**. Mistakes are fixed by typing another command. There are no forms or pickers.
- **Three levels of timing**, chosen from how I phrase things:
  - **An exact time** ("dentist thu 3–4", "call mom at 3"): a due time or a start and end.
  - **A rough timeframe** ("this week", "before Christmas", "next month"): due at the end of that period (e.g. Fri 17:00 for "this week").
  - **No timing at all** ("look into a new bike"): no due date. The item goes under **Anytime**. Urgent wording ("need to … today", "asap") means today instead.
- **Defaults when information is missing.** A day without a time is due at 17:00 that day, or 23:59 if that is today and 17:00 has passed. Every default is shown in the confirmation line.
- **Ambiguity.** If an edit could match more than one item, the app shows the candidates as chips and I tap one. That is the only time it asks a question.
- **Capture is never lost.** The raw text is saved to the database first. It is then interpreted, retried later when offline, and shown as a "pending" item until it has been processed.

### Quick capture entry points
- A Quick Settings tile and an app shortcut (long-press the icon) that open the input with the mic ready.
- A home screen widget containing just an input bar.
- Share text from any app into the todo app.

### The timeline (seeing everything)
- Shown above the input bar, which sits at the bottom of the screen just above the keyboard: **Overdue** → **Now** → **Today** → **Tomorrow** → **Later** → **Anytime**.
- **Anytime** items never become overdue and never trigger reminders. They are listed oldest first with their age ("added 3 weeks ago").
- Mixes tasks, my events, and Google Calendar events (shown as read-only and visually distinct).
- **Swipe right** to mark an item done, or long-press to delete it. Nothing else in the timeline is editable directly.
- A **Done** tab (next to **To do**) lists completed items by the day they were completed. Swiping right there restores an item.
- Every change shows a confirmation with **Undo**.
- Work and Personal are not shown anywhere in the app (decided Dec 20, 2026). The `area` column stays in the database but nothing displays it.

## Data model

```kotlin
enum class Kind { TASK, EVENT }
enum class Area { WORK, PERSONAL }

@Entity
data class Item(
    @PrimaryKey val id: String,   // UUID
    val kind: Kind,
    val title: String,
    val area: Area,               // inferred by the interpreter
    val dueAt: Instant?,          // TASK: deadline (null = Anytime)
    val estimateMin: Int?,        // TASK: optional
    val startAt: Instant?,        // EVENT: required
    val endAt: Instant?,          // EVENT: required
    val doneAt: Instant?,
    val snoozedUntil: Instant?,
    val sourceText: String,       // the original command, for debugging and undo
    val createdAt: Instant,
    val updatedAt: Instant,
)

@Entity
data class Command(               // the inbox of raw input
    @PrimaryKey val id: String,
    val text: String,
    val createdAt: Instant,
    val status: Status,           // PENDING, APPLIED, FAILED, ANSWERED
    val resultJson: String?,      // the action the interpreter returned
)
```

## Interpreter

- An interface `CommandInterpreter.interpret(text, now, timezone, openItems, calendarEvents) → Action`. A different implementation (for example an on-device model) can replace it later.
- **The Claude implementation** makes one Messages API call that returns structured JSON. The prompt includes:
  - the current date, time and timezone
  - a short list of open items (id, title, time) so edits can refer to existing items
  - today's and tomorrow's calendar events, so questions can be answered
- **Action schema** (structured output): a list of actions `add_task`, `add_event`, `update`, `complete`, `delete`, `reopen` (items referenced by their number in the list sent), plus `reply` (an answer, or a clarifying question with `needs_clarification`) and `show_next` ("what should I do next" opens the Next up tab, which the deterministic planner fills). Every change can be undone.
- **Code checks every result before applying it:**
  - an event must end after it starts
  - an `id` must exist in the list
  - dates must be in a sensible range
- **API key** is built into the app at build time from `local.properties` (`anthropic.apiKey=...`, never committed; `claude.model=` optionally overrides the model). Anyone with the installed app file could extract it, which is acceptable for a personal sideloaded app; the Console workspace has a monthly spending limit. Moving to a hosted proxy later only changes where `ClaudeInterpreter` sends requests. With no key, the app uses the offline `QuickParser`.
- **Offline / API errors:** the text stays as "Waiting to be processed" and is retried when the network comes back or the app opens. Invalid or ambiguous replies go to "Not understood" with Edit.
- **Refusals:** server-side fallback (`fallbacks: "default"`) is on for Opus; a refusal still ends in "Not understood".
- **Phrase test set:** a file of real phrases paired with the expected action. It runs against the interpreter, catches regressions when the prompt changes, and can measure any on-device model later.

## Next up tab

The first tab, and the one shown when the app opens. It shows:
- **Now:** an event in progress, if any.
- **Next up:** a card with the planner's pick and the reason for it ("Overdue since Thu 5 PM", "Due today 5 PM. Start by 1 PM to finish in time", "fits in the 30m before Standup"), plus **Done** and **Not now** buttons. **Not now** hides the item from Next up for an hour; it stays in To do.
- **Next event:** the next event and when it starts.
- **Then:** the following picks that are due within the next 12 hours, in planner order. Overdue items count; Anytime items don't.
- The **Next event** line also only appears if the event starts within 12 hours. The Next up card itself can be further out, so there is always a suggestion.

## Planner and notifications (deterministic code, not the AI model)

- **Busy time** = my events plus Google Calendar events.
- **Task ordering:** by latest start (`dueAt − estimate`, default estimate 15 min), then by due time.
- **"What next"** = the first task that fits the free time before the next busy block. If no dated task fits, it suggests an Anytime item. If nothing fits at all, it says so and names the next event. The answer's wording comes from the model; the choice comes from this code.
- **Notifications:**
  - **Event:** 10 min before it starts (configurable).
  - **Task nudge:** at the start of a free gap when the task is the top pick, and no later than its latest start. **Done** / **Snooze 30m** / **Not now** buttons. Only one task nudge is active at a time.
  - Exact alarms (`setExactAndAllowWhileIdle`) are rescheduled after any change, after a reboot, and after a calendar change (`ContentObserver`).

## Architecture

```
ui (Compose: InputBar, Timeline, Settings) ── ViewModels (StateFlow)
domain: CommandProcessor, Planner, NotificationPolicy
data:   ItemRepository (Room), CommandInbox (Room), CalendarRepository (CalendarContract)
ai:     CommandInterpreter ← ClaudeInterpreter (Anthropic Java SDK; confirm it works on Android, otherwise use plain HTTP)
system: AlarmScheduler, NotificationReceiver, BootReceiver, QS TileService, widget (Glance), share target
```

**Permissions:** `INTERNET`, `RECORD_AUDIO`, `READ_CALENDAR`, `POST_NOTIFICATIONS`, `USE_EXACT_ALARM`, `RECEIVE_BOOT_COMPLETED`.

## Milestones

1. **Scaffold** ✅ Gradle project, Compose, Room (`Item` and `Command` tables), input bar that saves raw commands to the inbox. Remaining: run it on the Moto G.
2. **Input + inbox + timeline** ✅ Timeline (Overdue/Now/Today/Tomorrow/Later), To do / Done tabs, swipe right to complete or restore, long-press to delete, Undo on every change, and a temporary parser `title @ day time ~estimate #work`. Leftover pending commands are processed on launch; anything not understood is listed and can be edited.
3. **Claude interpreter:** the action schema, validation, the confirmation line with Undo, and the phrase test set (about 50 phrases).
4. **Calendar:** read the Google calendar and merge it into the timeline and busy time.
5. **Planner + "what next":** ✅ Planner and Next up tab, with unit tests for ordering and gap fitting. Remaining: include calendar events once milestone 4 is done.
6. **Notifications:** event reminders, task nudges, notification buttons, and rescheduling after reboot and changes.
7. **Voice + quick capture:** mic, Quick Settings tile, app shortcut, widget, share target.
8. **Polish:** offline queue behaviour, empty states, icon, release APK.

## Open items
- A Claude Console account for API access (`ant auth login` or an API key; the app needs a key stored on the device).
- Collect 20–30 phrases I would really say, to seed the phrase test set.
