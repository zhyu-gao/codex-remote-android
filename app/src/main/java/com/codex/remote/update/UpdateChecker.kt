package com.codex.remote.update

import android.content.Context
import android.os.Environment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

data class UpdateInfo(
    val versionName: String,
    val tagName: String,
    val releaseName: String,
    val notes: String,
    val htmlUrl: String,
    val apkUrl: String,
    val apkName: String,
    val apkSize: Long,
    val sha256Url: String?,
)

class UpdateChecker(private val context: Context) {

    // Dedicated client: NEVER attach AuthRepo's interceptor here, so gateway credentials
    // (Bearer token / x-codex-client) are never sent to api.github.com or release asset hosts.
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun currentVersion(): String {
        return try {
            val pi = context.packageManager.getPackageInfo(context.packageName, 0)
            pi.versionName ?: "1.0.0"
        } catch (_: Exception) {
            "1.0.0"
        }
    }

    fun getIgnoredTag(): String? = prefs.getString(KEY_IGNORED_TAG, null)
    fun setIgnoredTag(tag: String?) {
        prefs.edit().putString(KEY_IGNORED_TAG, tag).apply()
    }

    fun getSourceMode(): String = prefs.getString(KEY_SOURCE_MODE, ApkMirrors.MODE_AUTO) ?: ApkMirrors.MODE_AUTO
    fun setSourceMode(mode: String) {
        prefs.edit().putString(KEY_SOURCE_MODE, mode).apply()
    }

    suspend fun fetchLatestRelease(): UpdateInfo = withContext(Dispatchers.IO) {
        var lastErr: Exception? = null
        for (url in ApkMirrors.apiUrlCandidates()) {
            try {
                val req = Request.Builder()
                    .url(url)
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", "CodexRemote-Android-Updater")
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        throw IllegalStateException(
                            if (resp.code == 403 || resp.code == 429) "GitHub 接口请求频率受限（HTTP ${resp.code}）"
                            else "获取最新版本失败（HTTP ${resp.code}）"
                        )
                    }
                    val body = resp.body?.string() ?: throw IllegalStateException("响应内容为空")
                    return@withContext parseReleaseJson(body)
                }
            } catch (e: Exception) {
                lastErr = e
            }
        }
        throw lastErr ?: IllegalStateException("检查更新失败")
    }

    fun parseReleaseJson(jsonText: String): UpdateInfo = parseReleaseJsonStatic(jsonText)

    private fun targetDir(): File {
        val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir
        val updateDir = File(dir, "updates")
        if (!updateDir.exists()) updateDir.mkdirs()
        return updateDir
    }

    fun targetApkFile(info: UpdateInfo): File = File(targetDir(), info.apkName)

    fun isAlreadyDownloaded(info: UpdateInfo): Boolean {
        val f = targetApkFile(info)
        if (!f.exists() || f.length() <= 0L) return false
        if (info.apkSize > 0L && f.length() != info.apkSize) return false
        if (prefs.getString(KEY_DOWNLOADED_TAG, null) == info.tagName) return true
        // File name is version-specific (CodexRemote-x.y.z.apk); size match is also good.
        return info.apkName.contains(info.versionName)
    }

    suspend fun downloadApk(
        info: UpdateInfo,
        mode: String = getSourceMode(),
        onProgress: (Float) -> Unit,
        onSourceChange: (String) -> Unit = {},
    ): File {
        val outFile = targetApkFile(info)
        val tmpFile = File(outFile.parentFile, outFile.name + ".part")

        return withContext(Dispatchers.IO) {
            // Resolve expected SHA-256 once from any reachable checksum source.
            var expectedSha: String? = null
            for (shaUrl in ApkMirrors.shaUrlCandidates(info.apkUrl, info.sha256Url)) {
                try {
                    val text = fetchText(shaUrl)
                    val found = findExpectedSha(text, info.apkName)
                    if (!found.isNullOrEmpty()) {
                        expectedSha = found
                        break
                    }
                } catch (_: Exception) {
                    // Try next checksum source.
                }
            }

            val plan = ApkMirrors.downloadPlan(mode, info.apkUrl, info.apkName)
            var lastErr: Exception? = null
            for ((idx, pair) in plan.withIndex()) {
                val label = pair.first
                val url = pair.second
                onSourceChange(if (idx == 0 || plan.size == 1) label else "自动切换：$label")
                onProgress(0f)
                if (tmpFile.exists()) tmpFile.delete()
                try {
                    val req = Request.Builder()
                        .url(url)
                        .header("User-Agent", "CodexRemote-Android-Updater")
                        .build()
                    httpClient.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) throw IllegalStateException("下载安装包失败（HTTP ${resp.code}）")
                        val body = resp.body ?: throw IllegalStateException("下载响应为空")
                        val total = if (info.apkSize > 0) info.apkSize else body.contentLength()
                        var readTotal = 0L
                        var lastEmit = 0L
                        body.byteStream().use { input ->
                            FileOutputStream(tmpFile).use { output ->
                                val buf = ByteArray(64 * 1024)
                                while (true) {
                                    val n = input.read(buf)
                                    if (n < 0) break
                                    output.write(buf, 0, n)
                                    readTotal += n
                                    val now = System.currentTimeMillis()
                                    if (now - lastEmit >= 120 || (total > 0 && readTotal == total)) {
                                        lastEmit = now
                                        val p = if (total > 0) (readTotal.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
                                        onProgress(p)
                                    }
                                }
                                output.fd.sync()
                            }
                        }
                        if (info.apkSize > 0L && readTotal != info.apkSize) {
                            throw IllegalStateException("下载不完整（${readTotal}/${info.apkSize} 字节）")
                        }
                    }

                    val exp = expectedSha
                    if (!exp.isNullOrEmpty()) {
                        val actual = sha256Hex(tmpFile)
                        if (!actual.equals(exp, ignoreCase = true)) {
                            throw IllegalStateException("SHA256 校验不匹配")
                        }
                    }

                    if (outFile.exists()) outFile.delete()
                    if (!tmpFile.renameTo(outFile)) {
                        tmpFile.copyTo(outFile, overwrite = true)
                        tmpFile.delete()
                    }
                    prefs.edit().putString(KEY_DOWNLOADED_TAG, info.tagName).apply()
                    onProgress(1f)
                    return@withContext outFile
                } catch (e: Exception) {
                    lastErr = e
                    if (tmpFile.exists()) tmpFile.delete()
                }
            }
            throw IllegalStateException("下载失败：" + (lastErr?.message ?: "网络异常") + "。可切换上方其它加速源重试，或点「浏览器下载」")
        }
    }

    private fun fetchText(url: String): String {
        val req = Request.Builder().url(url).header("User-Agent", "CodexRemote-Android-Updater").build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
            return resp.body?.string() ?: ""
        }
    }

    internal fun findExpectedSha(sumsText: String, fileName: String): String? =
        findExpectedShaStatic(sumsText, fileName)

    private fun sha256Hex(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    companion object {
        const val LATEST_API = "https://api.github.com/repos/zhyu-gao/codex-remote-android/releases/latest"
        const val RELEASES_PAGE = "https://github.com/zhyu-gao/codex-remote-android/releases/latest"
        private const val PREFS_NAME = "codex_remote_update"
        private const val KEY_IGNORED_TAG = "ignored_tag"
        private const val KEY_DOWNLOADED_TAG = "downloaded_tag"
        private const val KEY_SOURCE_MODE = "source_mode"
    }
}

fun parseReleaseJsonStatic(jsonText: String): UpdateInfo {
    val root = com.codex.remote.protocol.appJson.parseToJsonElement(jsonText).jsonObject
    val tag = root.strOr("tag_name", "")
    if (tag.isEmpty()) throw IllegalStateException("未找到版本号 tag_name")
    val assets = root["assets"] as? JsonArray ?: JsonArray(emptyList())
    var apkName = ""
    var apkUrl = ""
    var apkSize = 0L
    var shaUrl: String? = null
    for (el in assets) {
        val a = el as? JsonObject ?: continue
        val name = a.strOr("name", "")
        val url = a.strOr("browser_download_url", "")
        when {
            name.endsWith(".apk", ignoreCase = true) -> {
                if (apkUrl.isEmpty() || name.startsWith("CodexRemote", ignoreCase = true)) {
                    apkName = name
                    apkUrl = url
                    apkSize = (a["size"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toLongOrNull() ?: 0L
                }
            }
            name.equals("SHA256SUMS.txt", ignoreCase = true) -> {
                if (url.isNotEmpty()) shaUrl = url
            }
        }
    }
    if (apkUrl.isEmpty()) throw IllegalStateException("最新 Release 暂未上传 APK 安装包")
    val cleanTag = tag.removePrefix("v").removePrefix("V")
    return UpdateInfo(
        versionName = cleanTag,
        tagName = tag,
        releaseName = root.strOr("name", tag).ifEmpty { tag },
        notes = root.strOr("body", "").trim(),
        htmlUrl = root.strOr("html_url", "https://github.com/zhyu-gao/codex-remote-android/releases/latest"),
        apkUrl = apkUrl,
        apkName = apkName,
        apkSize = apkSize,
        sha256Url = shaUrl,
    )
}

fun findExpectedShaStatic(sumsText: String, fileName: String): String? {
    for (line in sumsText.lines()) {
        val t = line.trim()
        if (t.endsWith(fileName) || t.endsWith("*$fileName")) {
            val token = t.split(Regex("\\s+")).firstOrNull().orEmpty()
            if (token.length == 64 && token.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) return token
        }
    }
    return null
}

private fun JsonObject.strOr(key: String, default: String): String {
    val v = this[key] as? kotlinx.serialization.json.JsonPrimitive ?: return default
    return try { v.content } catch (_: Exception) { default }
}
