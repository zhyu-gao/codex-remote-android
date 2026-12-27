package com.codex.remote.notify

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.codex.remote.App
import com.codex.remote.net.RemoteBridge
import com.codex.remote.protocol.str
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Handles inline Allow / Deny actions from heads-up approval notifications. */
class ApprovalActionReceiver : BroadcastReceiver() {
    companion object {
        const val ACTION_DECISION = "com.codex.remote.APPROVAL_DECISION"
        const val EXTRA_DEVICE_ID = "device_id"
        const val EXTRA_SESSION_ID = "session_id"
        const val EXTRA_PROMPT_ID = "prompt_id"
        const val EXTRA_DECISION = "decision"
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_DECISION) return
        val deviceId = intent.getStringExtra(EXTRA_DEVICE_ID).orEmpty()
        val sessionId = intent.getStringExtra(EXTRA_SESSION_ID).orEmpty()
        val promptId = intent.getStringExtra(EXTRA_PROMPT_ID).orEmpty()
        val decision = intent.getStringExtra(EXTRA_DECISION).orEmpty()
        if (deviceId.isEmpty() || sessionId.isEmpty() || promptId.isEmpty()) return
        if (decision != "accept" && decision != "decline" && decision != "dismiss") return
        val appCtx = context.applicationContext
        val approved = decision == "accept"
        val async = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            var ok = false
            try {
                val bridge = (appCtx as App).container.bridge
                if (!bridge.connected.value) {
                    bridge.start()
                    for (i in 0 until 20) {
                        if (bridge.connected.value) break
                        delay(200)
                    }
                }
                bridge.rawCommand(
                    deviceId = deviceId,
                    sessionId = sessionId,
                    action = "replyPrompt",
                    fields = buildJsonObject {
                        put("promptId", promptId)
                        put("decision", decision)
                    },
                    timeoutMs = 20_000,
                ).await()
                ok = true
                Notifier.clearApprovalNotification(appCtx, deviceId, sessionId, promptId)
                val key = RemoteBridge.promptKey(deviceId, sessionId)
                val rest = bridge.pendingPrompts.value[key].orEmpty().filter { it.str("id") != promptId }
                bridge.setSessionPrompts(deviceId, sessionId, rest)
            } catch (_: Exception) {
            } finally {
                Notifier.notifyDecisionResult(appCtx, "审批快捷操作", approved, ok)
                async.finish()
            }
        }
    }
}
