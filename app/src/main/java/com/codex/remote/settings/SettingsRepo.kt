package com.codex.remote.settings

import android.content.Context
import org.json.JSONObject

class SettingsRepo(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("codex_remote_settings", Context.MODE_PRIVATE)
    val themeFlow = kotlinx.coroutines.flow.MutableStateFlow(prefs.getString(KEY_THEME, "light") ?: "light")
    val accentColorFlow = kotlinx.coroutines.flow.MutableStateFlow(prefs.getString(KEY_ACCENT_COLOR, "blue") ?: "blue")
    val chatFontScaleFlow = kotlinx.coroutines.flow.MutableStateFlow(prefs.getString(KEY_CHAT_FONT_SCALE, "normal") ?: "normal")
    val voiceLangFlow = kotlinx.coroutines.flow.MutableStateFlow(prefs.getString(KEY_VOICE_LANG, "zh-CN") ?: "zh-CN")
    val predictionsFlow = kotlinx.coroutines.flow.MutableStateFlow(prefs.getBoolean(KEY_PREDICTIONS_ENABLED, true))

    var themeMode: String
        get() = prefs.getString(KEY_THEME, "light") ?: "light"
        set(value) {
            prefs.edit().putString(KEY_THEME, value).apply()
            themeFlow.value = value
        }

    var accentColor: String
        get() = prefs.getString(KEY_ACCENT_COLOR, "blue") ?: "blue"
        set(value) {
            prefs.edit().putString(KEY_ACCENT_COLOR, value).apply()
            accentColorFlow.value = value
        }

    var voiceLang: String
        get() = prefs.getString(KEY_VOICE_LANG, "zh-CN") ?: "zh-CN"
        set(value) {
            prefs.edit().putString(KEY_VOICE_LANG, value).apply()
            voiceLangFlow.value = value
        }

    var chatFontScale: String
        get() = prefs.getString(KEY_CHAT_FONT_SCALE, "normal") ?: "normal"
        set(value) {
            prefs.edit().putString(KEY_CHAT_FONT_SCALE, value).apply()
            chatFontScaleFlow.value = value
        }

    var predictionsEnabled: Boolean
        get() = prefs.getBoolean(KEY_PREDICTIONS_ENABLED, true)
        set(value) {
            prefs.edit().putBoolean(KEY_PREDICTIONS_ENABLED, value).apply()
            predictionsFlow.value = value
        }

    var appLockEnabled: Boolean
        get() = prefs.getBoolean(KEY_APP_LOCK, false)
        set(value) = prefs.edit().putBoolean(KEY_APP_LOCK, value).apply()

    var secureScreen: Boolean
        get() = prefs.getBoolean(KEY_SECURE_SCREEN, false)
        set(value) = prefs.edit().putBoolean(KEY_SECURE_SCREEN, value).apply()

    var lastUnlockAt: Long
        get() = prefs.getLong(KEY_LAST_UNLOCK, 0L)
        set(value) = prefs.edit().putLong(KEY_LAST_UNLOCK, value).apply()

    var dndEnabled: Boolean
        get() = prefs.getBoolean(KEY_DND, false)
        set(value) = prefs.edit().putBoolean(KEY_DND, value).apply()

    var dndStart: String
        get() = prefs.getString(KEY_DND_START, "23:00") ?: "23:00"
        set(value) = prefs.edit().putString(KEY_DND_START, value).apply()

    var dndEnd: String
        get() = prefs.getString(KEY_DND_END, "08:00") ?: "08:00"
        set(value) = prefs.edit().putString(KEY_DND_END, value).apply()

    var selectedInstanceJson: String
        get() = prefs.getString(KEY_INSTANCES, "{}") ?: "{}"
        set(value) = prefs.edit().putString(KEY_INSTANCES, value).apply()

    var starsJson: String
        get() = prefs.getString(KEY_STARS, "{}") ?: "{}"
        set(value) = prefs.edit().putString(KEY_STARS, value).apply()

    fun getInstance(deviceId: String): String = runCatching {
        JSONObject(selectedInstanceJson).optString(deviceId, "")
    }.getOrDefault("")

    fun getAllInstances(): Map<String, String> = runCatching {
        val root = JSONObject(selectedInstanceJson)
        val out = HashMap<String, String>()
        for (k in root.keys()) out[k] = root.optString(k, "")
        out
    }.getOrDefault(emptyMap())

    fun setInstance(deviceId: String, instanceId: String) {
        selectedInstanceJson = runCatching {
            JSONObject(selectedInstanceJson).apply { put(deviceId, instanceId) }.toString()
        }.getOrDefault("{}")
    }

    fun getStars(deviceId: String): Map<String, String> = runCatching {
        val root = JSONObject(starsJson)
        val obj = root.optJSONObject(deviceId) ?: return@runCatching emptyMap()
        val out = HashMap<String, String>()
        for (k in obj.keys()) out[k] = obj.optString(k, "")
        out
    }.getOrDefault(emptyMap())

    fun setStar(deviceId: String, sessionId: String, title: String): Map<String, String> {
        val current = HashMap(getStars(deviceId))
        if (title.isEmpty()) current.remove(sessionId) else current[sessionId] = title
        starsJson = runCatching {
            val root = JSONObject(starsJson)
            val obj = JSONObject()
            for ((k, v) in current) obj.put(k, v)
            root.put(deviceId, obj)
            root.toString()
        }.getOrDefault("{}")
        return current
    }

    fun isDndNow(nowMinutes: Int = java.util.Calendar.getInstance().let {
        it.get(java.util.Calendar.HOUR_OF_DAY) * 60 + it.get(java.util.Calendar.MINUTE)
    }): Boolean {
        if (!dndEnabled) return false
        val s = parseTime(dndStart) ?: return false
        val e = parseTime(dndEnd) ?: return false
        return if (s <= e) nowMinutes in s until e else nowMinutes >= s || nowMinutes < e
    }

    fun saveWidgetStatus(
        pendingCount: Int,
        runningTitle: String,
        targetDeviceId: String = "",
        targetSessionId: String = "",
        targetTitle: String = "",
    ) {
        prefs.edit()
            .putInt(KEY_WIDGET_PENDING, pendingCount)
            .putString(KEY_WIDGET_RUNNING, runningTitle)
            .putString(KEY_WIDGET_TARGET_DEV, targetDeviceId)
            .putString(KEY_WIDGET_TARGET_SID, targetSessionId)
            .putString(KEY_WIDGET_TARGET_TITLE, targetTitle)
            .putLong(KEY_WIDGET_AT, System.currentTimeMillis())
            .apply()
    }

    fun widgetPending(): Int = prefs.getInt(KEY_WIDGET_PENDING, 0)
    fun widgetRunning(): String = prefs.getString(KEY_WIDGET_RUNNING, "") ?: ""
    fun widgetTargetDevice(): String = prefs.getString(KEY_WIDGET_TARGET_DEV, "") ?: ""
    fun widgetTargetSession(): String = prefs.getString(KEY_WIDGET_TARGET_SID, "") ?: ""
    fun widgetTargetTitle(): String = prefs.getString(KEY_WIDGET_TARGET_TITLE, "") ?: ""

    companion object {
        private const val KEY_THEME = "theme_mode"
        private const val KEY_ACCENT_COLOR = "accent_color"
        private const val KEY_CHAT_FONT_SCALE = "chat_font_scale"
        private const val KEY_VOICE_LANG = "voice_lang"
        private const val KEY_PREDICTIONS_ENABLED = "predictions_enabled"
        private const val KEY_APP_LOCK = "app_lock"
        private const val KEY_SECURE_SCREEN = "secure_screen"
        private const val KEY_LAST_UNLOCK = "last_unlock_at"
        private const val KEY_DND = "dnd_enabled"
        private const val KEY_DND_START = "dnd_start"
        private const val KEY_DND_END = "dnd_end"
        private const val KEY_INSTANCES = "instance_selection"
        private const val KEY_STARS = "session_stars"
        private const val KEY_WIDGET_PENDING = "widget_pending"
        private const val KEY_WIDGET_RUNNING = "widget_running"
        private const val KEY_WIDGET_TARGET_DEV = "widget_target_dev"
        private const val KEY_WIDGET_TARGET_SID = "widget_target_sid"
        private const val KEY_WIDGET_TARGET_TITLE = "widget_target_title"
        private const val KEY_WIDGET_AT = "widget_at"

        @Volatile
        private var instance: SettingsRepo? = null
        fun get(context: Context): SettingsRepo = instance ?: synchronized(this) {
            instance ?: SettingsRepo(context).also { instance = it }
        }

        fun getDraftSessionIds(context: Context, deviceId: String): Set<String> {
            val prefs = context.applicationContext.getSharedPreferences("codex_remote_drafts", Context.MODE_PRIVATE)
            val prefix = "draft_${deviceId}_"
            val out = HashSet<String>()
            for ((k, v) in prefs.all) {
                if (k.startsWith(prefix) && (v as? String)?.isNotBlank() == true) {
                    out.add(k.removePrefix(prefix))
                }
            }
            return out
        }

        fun getDraftCount(context: Context): Int {
            val prefs = context.applicationContext.getSharedPreferences("codex_remote_drafts", Context.MODE_PRIVATE)
            return prefs.all.values.count { (it as? String)?.isNotBlank() == true }
        }

        fun fontScaleFactor(mode: String): Float = when (mode) {
            "compact" -> 0.90f
            "large" -> 1.14f
            else -> 1.0f
        }

        private fun parseTime(text: String): Int? {
            val parts = text.split(":")
            if (parts.size != 2) return null
            val h = parts[0].toIntOrNull() ?: return null
            val m = parts[1].toIntOrNull() ?: return null
            if (h !in 0..23 || m !in 0..59) return null
            return h * 60 + m
        }
    }
}
