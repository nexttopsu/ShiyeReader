package com.shiye.reader.data

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/** 全局提示事件（根 Scaffold 统一用 Snackbar 呈现，跨页面可见） */
sealed interface AppEvent {
    data class Message(val text: String) : AppEvent
    data class AskSwitch(val entry: DbEntry, val alreadyImported: Boolean = false) : AppEvent
}

object AppMessages {
    private val _events = MutableSharedFlow<AppEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<AppEvent> = _events.asSharedFlow()

    fun message(text: String) {
        _events.tryEmit(AppEvent.Message(text))
    }

    fun askSwitch(entry: DbEntry, alreadyImported: Boolean = false) {
        _events.tryEmit(AppEvent.AskSwitch(entry, alreadyImported))
    }
}
