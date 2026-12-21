package com.sdiverdi.dome.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.sdiverdi.dome.DoMeApp
import com.sdiverdi.dome.data.Command
import com.sdiverdi.dome.data.CommandDao
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Clock

class HomeViewModel(
    private val commandDao: CommandDao,
    private val clock: Clock,
) : ViewModel() {

    val recentCommands: StateFlow<List<Command>> = commandDao.observeRecent()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Saves the raw text first; interpretation comes in a later milestone. */
    fun submit(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            commandDao.insert(Command(text = trimmed, createdAt = clock.instant()))
        }
    }

    companion object {
        val Factory = viewModelFactory {
            initializer {
                val container = (this[APPLICATION_KEY] as DoMeApp).container
                HomeViewModel(container.commandDao, container.clock)
            }
        }
    }
}
