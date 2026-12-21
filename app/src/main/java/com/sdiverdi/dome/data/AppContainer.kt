package com.sdiverdi.dome.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.sdiverdi.dome.BuildConfig
import com.sdiverdi.dome.ai.ClaudeInterpreter
import com.sdiverdi.dome.domain.CommandInterpreter
import com.sdiverdi.dome.domain.CommandProcessor
import com.sdiverdi.dome.domain.QuickInterpreter
import com.sdiverdi.dome.notify.ReminderScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.Duration

/** Hand-wired dependencies for the whole app. */
class AppContainer(context: Context) {
    val clock: Clock = Clock.systemDefaultZone()
    val database: AppDatabase = AppDatabase.build(context)
    val itemDao: ItemDao get() = database.itemDao()
    val commandDao: CommandDao get() = database.commandDao()

    /** Work that outlives a screen, such as retrying queued commands. */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Claude when the build has an API key, otherwise the offline rule-based parser. */
    val usesClaude: Boolean = BuildConfig.ANTHROPIC_API_KEY.isNotBlank()

    private val interpreter: CommandInterpreter =
        if (usesClaude) {
            ClaudeInterpreter(
                client = AnthropicOkHttpClient.builder()
                    .apiKey(BuildConfig.ANTHROPIC_API_KEY)
                    .timeout(Duration.ofSeconds(60))
                    .build(),
                model = BuildConfig.CLAUDE_MODEL,
            )
        } else {
            QuickInterpreter()
        }

    val commandProcessor = CommandProcessor(commandDao, itemDao, interpreter, clock)

    val reminders = ReminderScheduler(context, itemDao, clock)

    init {
        // Any change to the items re-arms reminders (and clears notifications for finished items).
        appScope.launch { itemDao.observeOpen().collect { reminders.check() } }

        // Commands typed while offline are interpreted as soon as a network is back.
        context.getSystemService(ConnectivityManager::class.java)?.registerDefaultNetworkCallback(
            object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    appScope.launch { commandProcessor.processPending() }
                }
            },
        )
    }
}
