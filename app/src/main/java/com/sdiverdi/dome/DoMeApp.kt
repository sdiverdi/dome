package com.sdiverdi.dome

import android.app.Application
import com.sdiverdi.dome.data.AppContainer

class DoMeApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
