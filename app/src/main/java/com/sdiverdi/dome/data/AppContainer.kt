package com.sdiverdi.dome.data

import android.content.Context
import com.sdiverdi.dome.domain.CommandProcessor
import java.time.Clock

/** Hand-wired dependencies for the whole app. */
class AppContainer(context: Context) {
    val clock: Clock = Clock.systemDefaultZone()
    val database: AppDatabase = AppDatabase.build(context)
    val itemDao: ItemDao get() = database.itemDao()
    val commandDao: CommandDao get() = database.commandDao()
    val commandProcessor = CommandProcessor(commandDao, itemDao, clock)
}
