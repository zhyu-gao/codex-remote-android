package com.codex.remote.notify

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class ChatTarget(val deviceId: String, val sessionId: String, val title: String)

/** Routes clicks on task notifications into the matching chat screen. */
object NotifRouter {
    private val _target = MutableStateFlow<ChatTarget?>(null)
    val target: StateFlow<ChatTarget?> = _target.asStateFlow()

    private val _screen = MutableStateFlow<String?>(null)
    val screen: StateFlow<String?> = _screen.asStateFlow()

    fun route(deviceId: String, sessionId: String, title: String) {
        _target.value = ChatTarget(deviceId, sessionId, title.ifBlank { "会话" })
    }

    fun routeScreen(name: String) {
        _screen.value = name
    }

    fun consume() {
        _target.value = null
    }

    fun consumeScreen() {
        _screen.value = null
    }
}
