package com.codex.remote.net

import android.content.Context
import com.codex.remote.protocol.appJson
import com.codex.remote.protocol.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.*

class AuthRepo(context: Context) {
    private val prefs = context.getSharedPreferences("codex_remote_auth", Context.MODE_PRIVATE)

    val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(70, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .pingInterval(25, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                val token = getToken()
                val b = chain.request().newBuilder()
                    .header("x-codex-client", "android-native")
                    .header("User-Agent", "CodexRemote-Android/1.0")
                if (token.isNotEmpty()) b.header("Authorization", "Bearer $token")
                chain.proceed(b.build())
            }
            .build()
    }

    fun getBase(): String {
        val custom = prefs.getString(KEY_BASE, null)
        return (if (!custom.isNullOrBlank()) custom.trim() else DEFAULT_BASE).trimEnd('/')
    }

    fun setBase(url: String) {
        if (url.isNotBlank()) prefs.edit().putString(KEY_BASE, url.trim().trimEnd('/')).apply()
        else prefs.edit().remove(KEY_BASE).apply()
    }

    fun getToken(): String = prefs.getString(KEY_TOKEN, "") ?: ""

    fun setToken(token: String) {
        if (token.isNotEmpty()) prefs.edit().putString(KEY_TOKEN, token).apply()
        else prefs.edit().remove(KEY_TOKEN).apply()
    }

    private fun apiUrl(path: String) = "${getBase()}/api/$path"

    suspend fun login(baseUrl: String, username: String, password: String): Unit = withContext(Dispatchers.IO) {
        setBase(baseUrl)
        val body = buildJsonObject { put("username", username.trim()); put("password", password) }
            .toString().toRequestBody("application/json; charset=utf-8".toMediaType())
        val req = Request.Builder().url(apiUrl("login")).post(body).build()
        httpClient.newCall(req).execute().use { resp ->
            val text = resp.body?.string() ?: ""
            if (resp.code == 200) {
                val obj = runCatching { appJson.parseToJsonElement(text) as JsonObject }.getOrNull()
                val sid = obj?.str("sid") ?: ""
                if (sid.isNotEmpty()) {
                    setToken(sid)
                    return@use
                }
            }
            val err = runCatching { (appJson.parseToJsonElement(text) as? JsonObject)?.str("error") }.getOrNull()
            throw IllegalStateException(err?.takeIf { it.isNotBlank() } ?: "登录失败（HTTP ${resp.code}）")
        }
    }

    suspend fun checkSession(): Boolean = withContext(Dispatchers.IO) {
        if (getToken().isEmpty()) return@withContext false
        try {
            val req = Request.Builder().url(apiUrl("session")).get().build()
            httpClient.newCall(req).execute().use { it.code == 204 }
        } catch (e: Exception) {
            false
        }
    }

    suspend fun me(): JsonObject? = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder().url(apiUrl("me")).get().build()
            httpClient.newCall(req).execute().use {
                if (it.code != 200) null else runCatching { appJson.parseToJsonElement(it.body?.string() ?: "{}") as JsonObject }.getOrNull()
            }
        } catch (e: Exception) {
            null
        }
    }

    suspend fun logout() = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder().url(apiUrl("logout"))
                .post("{}".toRequestBody("application/json; charset=utf-8".toMediaType())).build()
            httpClient.newCall(req).execute().close()
        } catch (_: Exception) {}
        setToken("")
    }

    private suspend fun postApi(path: String, body: JsonObject): JsonObject? = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(apiUrl(path))
            .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType())).build()
        httpClient.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                val err = runCatching { (appJson.parseToJsonElement(text) as? JsonObject)?.str("error") }.getOrNull()
                throw IllegalStateException(err?.takeIf { it.isNotBlank() } ?: "请求失败（HTTP ${resp.code}）")
            }
            if (text.isBlank()) null
            else runCatching { appJson.parseToJsonElement(text) as? JsonObject }.getOrNull()
        }
    }

    private suspend fun getApi(path: String): JsonElement? = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(apiUrl(path)).get().build()
        httpClient.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                val err = runCatching { (appJson.parseToJsonElement(text) as? JsonObject)?.str("error") }.getOrNull()
                throw IllegalStateException(err?.takeIf { it.isNotBlank() } ?: "请求失败（HTTP ${resp.code}）")
            }
            if (text.isBlank()) null else runCatching { appJson.parseToJsonElement(text) }.getOrNull()
        }
    }

    suspend fun logins(): List<JsonObject> = withContext(Dispatchers.IO) {
        val el = getApi("logins")
        (el as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList()
    }

    suspend fun revokeLogin(id: String) = postApi("logins/revoke", buildJsonObject { put("id", id) })

    suspend fun changePassword(current: String, password: String) =
        postApi("password", buildJsonObject { put("current", current); put("password", password) })

    suspend fun pair(proof: String): JsonObject? =
        postApi("pair", buildJsonObject { put("proof", proof.trim()) })

    suspend fun unbind(deviceId: String) = postApi("unbind", buildJsonObject { put("id", deviceId) })

    suspend fun register(username: String, password: String, invite: String) =
        postApi("register", buildJsonObject { put("username", username.trim()); put("password", password); put("invite", invite.trim()) })

    companion object {
        const val DEFAULT_BASE = "https://115.159.41.122:8001"
        private const val KEY_BASE = "cr_api_base"
        private const val KEY_TOKEN = "cr_token"
    }
}
