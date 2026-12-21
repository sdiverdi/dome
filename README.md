# DoMe

A personal Android todo app run by voice. Hold the mic and say something new ("dentist thursday 3 to 4", "pay rent this week"), or hold an existing item and say what to change ("push to 4", "done", "takes an hour"). Claude turns what you say into tasks and events. A Next up tab suggests what to do now, and notifications remind you when it's time.

- **Tasks** can be done any time until they're due, or have no due date. **Events** happen at a time.
- **Swipes follow the tabs:** in To do, swipe right to mark an item done. In Done, swipe left to send it back to To do, or right to delete it. Every change can be undone.
- **Reminders:** events notify 10 minutes before they start; tasks notify at their latest start (due minus estimate).
- Data stays on the phone. Speech uses Android's built-in recognizer; only the transcript is sent to Claude.

See [PLAN.md](PLAN.md) for the full design and decisions.

## Setup

Requirements: Android Studio (for the Android SDK and its bundled JDK) and an Android 8.0+ phone.

### `local.properties`

Create `local.properties` in the project root. It is ignored by git and must never be committed, because it holds your API key.

```properties
# Path to the Android SDK. Android Studio writes this line for you.
sdk.dir=C\:\\Users\\<you>\\AppData\\Local\\Android\\Sdk

# Claude API key, built into the app. Create one at https://platform.claude.com (API keys).
# Leave it out to build without Claude: the app then uses a simple offline parser
# (`title @ day time`) and holding items to edit them doesn't work.
anthropic.apiKey=sk-ant-...

# Optional: the Claude model. Defaults to claude-opus-5-5.
# claude-haiku-5-5 is much cheaper and passes the phrase tests.
claude.model=claude-haiku-5-5

# Signing key. Every build is signed with it, so a build from any computer installs as an
# update instead of needing an uninstall (which deletes the app's data). keystore/ is not in
# git: back up the .jks file and its password somewhere safe. Without these lines, builds use
# the machine's debug key.
dome.storeFile=keystore/dome.jks
dome.storePassword=...
dome.keyAlias=dome
dome.keyPassword=...
```

To make a new key (only if you have no backup of the old one; the phone will then need an uninstall):

```sh
keytool -genkeypair -keystore keystore/dome.jks -storetype PKCS12 -alias dome -keyalg RSA -keysize 4096 -validity 36500 -dname "CN=DoMe"
```

The API key is compiled into the app. Anyone with the installed APK could extract it, so only install builds on your own devices, and set a monthly spending limit on the key's workspace in the Claude Console.

### Build and install

With the phone connected over USB with USB debugging on:

```sh
./gradlew installDebug
```

Or open the project in Android Studio and press Run. From a terminal on Windows, point `JAVA_HOME` at Android Studio's JDK first, e.g. `JAVA_HOME="C:/Program Files/Android/Android Studio/jbr"`.

On first launch the app asks for notification permission (for reminders) and, the first time you hold the mic, microphone permission.

## Tests

```sh
./gradlew testDebugUnitTest
```

`PhraseEvalTest` runs real phrases against the Claude API and checks the results. It costs a little money, so it is skipped unless asked for:

```sh
DOME_EVAL=1 DOME_EVAL_MODEL=claude-haiku-5-5 ./gradlew testDebugUnitTest --tests '*PhraseEvalTest*'
```

It uses `ANTHROPIC_API_KEY`, or your `ant auth login` sign-in. `DOME_EVAL_ONLY=3,7` runs only those phrases.

## Layout

| Path | What |
|---|---|
| `app/src/main/java/com/sdiverdi/dome/ui` | Compose screens, hold-to-talk gesture, speech capture |
| `.../domain` | Command processing, action validation, timeline, planner, formatting |
| `.../ai` | Claude prompt, output schema and interpreter |
| `.../notify` | Reminder timing, alarms and notifications |
| `.../data` | Room database (items and commands) |
