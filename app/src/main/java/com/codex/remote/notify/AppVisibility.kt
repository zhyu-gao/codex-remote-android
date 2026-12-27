package com.codex.remote.notify

/** Tracks whether the app is in the foreground and which chat screen is currently visible. */
object AppVisibility {
    @Volatile
    var foreground: Boolean = false

    @Volatile
    var visibleChatKey: String? = null

    fun key(deviceId: String, sessionId: String): String = "$deviceId|$sessionId"
}
