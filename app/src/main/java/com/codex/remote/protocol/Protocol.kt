package com.codex.remote.protocol

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.*

val appJson: Json = Json {
    ignoreUnknownKeys = true
    isLenient = false
    encodeDefaults = false
}

val JsonElement?.asObj: JsonObject? get() = this as? JsonObject
val JsonElement?.asArr: JsonArray? get() = this as? JsonArray
val JsonObject.getObj: JsonObject? get() = this@getObj.asObj
fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
fun JsonObject.arr(key: String): JsonArray? = this[key] as? JsonArray
val JsonElement?.strOrNull: String? get() = (this as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
fun JsonObject.str(key: String): String = (this[key] as? JsonPrimitive)?.let { if (it.isString) it.contentOrNull else it.contentOrNull } ?: ""
fun JsonObject.strOrNull(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull
fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull

fun isPresent(el: JsonElement?): Boolean = el != null && el !is JsonNull

fun displayUserText(text: String): String {
    val startRegex = Regex("(?i)^([ \\t]*)&#(?:x20|32);", RegexOption.MULTILINE)
    if (!Regex("(?im)^([ \\t]*)&#(?:x20|32);").containsMatchIn(text)) return text
    var fence = ""
    val lines = text.split(Regex("\\r?\\n"))
    val out = lines.mapIndexed { i, orig ->
        var line = orig
        val marker = Regex("^[ \\t]*(`{3,}|~{3,})").find(line)?.groupValues?.get(1)
        if (fence.isNotEmpty()) {
            if (marker != null && marker[0] == fence[0] && marker.length >= fence.length) fence = ""
            return@mapIndexed line
        }
        if (marker != null) { fence = marker; return@mapIndexed line }
        val indented = Regex("(?i)^[ \\t]*&#(?:x20|32);").containsMatchIn(line)
        if (indented) {
            line = line.replace(Regex("(?i)^(?:[ \\t]|&#(?:x20|32);)+")) { m ->
                m.value.replace(Regex("(?i)&#(?:x20|32);"), " ")
            }
            line = line.replace(Regex("^([ \\t]+)\\\\#(?=\\s|$)")) { m -> m.groupValues[1] + "#" }
        }
        if (i + 1 < lines.size && (indented || Regex("(?i)^[ \\t]*&#(?:x20|32);").containsMatchIn(lines[i + 1]))) {
            line = line.replace(Regex("(^|[^\\\\])\\\\$")) { m -> m.groupValues[1] }
        }
        line
    }
    return out.joinToString("\n")
}

private fun mergeDelta(before: List<JsonElement>, delta: JsonObject?): List<JsonElement> {
    if (delta == null) return before
    val table = LinkedHashMap<String, JsonElement>()
    for (x in before) {
        val o = x as? JsonObject
        val id = o?.get("id")?.strOrNull ?: continue
        table[id] = x
    }
    for (x in delta.arr("changed") ?: emptyList()) {
        val o = x as? JsonObject ?: continue
        val id = o.strOrNull("id") ?: continue
        table[id] = x
    }
    val order = delta.arr("order")
    if (order != null) {
        val result = ArrayList<JsonElement>()
        for (idEl in order) {
            val id = (idEl as? JsonPrimitive)?.contentOrNull ?: continue
            table[id]?.let { result.add(it) }
        }
        return result
    }
    return table.values.toList()
}

fun applyPatch(base: JsonObject, patch: JsonObject): JsonObject {
    val out = LinkedHashMap<String, JsonElement>(base)
    for ((k, v) in patch) out[k] = v
    out["type"] = JsonPrimitive("agent.snapshot")
    out["projects"] = JsonArray(mergeDelta(base.arr("projects") ?: emptyList(), patch.obj("projects")))
    out["recent"] = JsonArray(mergeDelta(base.arr("recent") ?: emptyList(), patch.obj("recent")))
    return JsonObject(out)
}

data class TailMerge(val detail: JsonObject?, val gap: JsonObject? = null)

fun joinTail(detail: JsonObject?, tail: JsonObject): TailMerge {
    val dMsgs = detail?.arr("messages")
    if (dMsgs == null || dMsgs.isEmpty()) return TailMerge(detail = tail)
    val table = LinkedHashMap<String, JsonElement>()
    for (m in dMsgs) {
        val id = (m as? JsonObject)?.strOrNull("id") ?: continue
        table[id] = m
    }
    val tMsgs = tail.arr("messages") ?: JsonArray(emptyList())
    if (tMsgs.isNotEmpty() && tMsgs.none { table.containsKey((it as? JsonObject)?.strOrNull("id")) }) {
        if (isPresent(tail["nextCursor"])) return TailMerge(detail = detail, gap = tail)
        return TailMerge(detail = tail)
    }
    for (m in tMsgs) {
        val id = (m as? JsonObject)?.strOrNull("id") ?: continue
        table[id] = m
    }
    val merged = LinkedHashMap<String, JsonElement>(tail)
    merged["messages"] = JsonArray(table.values.toList())
    if (detail.containsKey("nextCursor")) merged["nextCursor"] = detail["nextCursor"]!! else merged.remove("nextCursor")
    return TailMerge(detail = JsonObject(merged))
}

fun olderTail(tail: JsonObject, page: JsonObject): JsonObject {
    val table = LinkedHashMap<String, JsonElement>()
    for (m in page.arr("messages") ?: emptyList()) {
        val id = (m as? JsonObject)?.strOrNull("id") ?: continue
        table[id] = m
    }
    for (m in tail.arr("messages") ?: emptyList()) {
        val id = (m as? JsonObject)?.strOrNull("id") ?: continue
        table[id] = m
    }
    val merged = LinkedHashMap<String, JsonElement>(tail)
    merged["messages"] = JsonArray(table.values.toList())
    if (page.containsKey("nextCursor")) merged["nextCursor"] = page["nextCursor"]!! else merged.remove("nextCursor")
    return JsonObject(merged)
}

data class Capabilities(
    val kind: String,
    val cockpit: Boolean,
    val accountBridge: Boolean,
    val agentVersion: String,
    val images: Boolean,
    val receipts: Boolean,
    val projectPaging: Boolean,
    val files: Boolean,
    val delta: Boolean,
)

fun agentCapabilities(source: JsonObject): Capabilities {
    val snapshot = source.obj("snapshot") ?: source
    val explicit = snapshot.obj("capabilities") ?: JsonObject(emptyMap())
    val instances = source.arr("instances")
    val instFirst = (instances?.firstOrNull() as? JsonObject)
    val instanceId = snapshot.str("instanceId").ifEmpty { source.str("instanceId").ifEmpty { instFirst?.str("id") ?: "" } }
    val agentVersion = snapshot.str("agentVersion").ifEmpty { source.str("agentVersion") }
    val declaredKind = snapshot.str("agentKind").ifEmpty {
        snapshot.str("clientKind").ifEmpty { explicit.str("kind") }
    }
    val cockpit = if (declaredKind.isNotEmpty()) declaredKind == "cockpit" else (instanceId == "__default__" && agentVersion.isNotEmpty())
    val modern = agentVersion.isNotEmpty() && !cockpit
    fun flag(key: String, fallback: Boolean) = explicit.bool(key) ?: fallback
    val supportsImages = snapshot.bool("supportsImages") ?: source.bool("supportsImages")
    val bridgeKind = declaredKind == "account-bridge"
    val accountBridge = explicit.bool("accountBridge") ?: bridgeKind
    return Capabilities(
        kind = when {
            bridgeKind -> "account-bridge"
            cockpit -> "cockpit"
            declaredKind.isNotEmpty() -> declaredKind
            agentVersion.isNotEmpty() -> "agent"
            else -> "legacy"
        },
        cockpit = cockpit,
        accountBridge = accountBridge,
        agentVersion = agentVersion,
        images = supportsImages == true && flag("images", true),
        receipts = flag("receipts", modern),
        projectPaging = flag("projectPaging", modern),
        files = flag("files", modern),
        delta = flag("delta", modern),
    )
}

private val uuidRegex = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$", RegexOption.IGNORE_CASE)

fun threadUuidFromSessionId(id: String?): String? {
    if (id == null || !id.startsWith("local:")) return null
    val raw = id.substring("local:".length)
    return if (uuidRegex.matches(raw)) raw.lowercase() else null
}

data class RequestMeta(val cursor: String? = null, val bridge: Boolean = false)

data class SessionUpdate(
    val detail: JsonObject? = null,
    val ignored: Boolean = false,
    val queued: Boolean = false,
    val mode: String = "",
    val prepended: Int = 0,
    val needNextCursor: String? = null,
    val needSyncLatest: Boolean = false,
    val gap: Boolean = false,
)

class SessionBuffer {
    var detail: JsonObject? = null
        private set
    private var bridge: JsonObject? = null
    private var queuedTail: JsonObject? = null
    var liveRequest: String? = null
        private set
    var historyRequest: String? = null
        private set

    val nextCursor: String?
        get() = detail?.strOrNull("nextCursor")

    fun reset() {
        detail = null; bridge = null; queuedTail = null; liveRequest = null; historyRequest = null
    }

    fun canStartLive(): Boolean = liveRequest == null && historyRequest == null && detail != null

    fun startLive(id: String) { liveRequest = id }
    fun cancelLive() { liveRequest = null }
    fun startHistory(id: String, cursor: String?) {
        historyRequest = id
    }
    fun cancelHistory() {
        historyRequest = null; bridge = null; queuedTail = null
    }

    private fun normalize(session: JsonObject): JsonObject {
        val msgs = session.arr("messages") ?: JsonArray(emptyList())
        val norm = buildJsonArray {
            for (mEl in msgs) {
                val m = mEl as? JsonObject
                if (m != null && m.str("role") == "user") {
                    val copy = LinkedHashMap<String, JsonElement>(m)
                    copy["content"] = JsonPrimitive(displayUserText(m.str("content")))
                    add(JsonObject(copy))
                } else add(mEl)
            }
        }
        val map = LinkedHashMap<String, JsonElement>(session)
        map["messages"] = norm
        return JsonObject(map)
    }

    fun receivePage(message: JsonObject, requestMeta: RequestMeta?): SessionUpdate {
        val itemIn = message.obj("session") ?: return SessionUpdate(ignored = true)
        val commandId = message.strOrNull("commandId")
        if (commandId != null && commandId != historyRequest && commandId != liveRequest) return SessionUpdate(ignored = true)
        val item = normalize(itemIn)

        if (commandId != null && commandId == liveRequest) liveRequest = null
        else if (commandId != null) historyRequest = null

        val metaCursor = requestMeta?.cursor
        if (metaCursor != null && metaCursor.isNotEmpty() && !(requestMeta.bridge)) {
            val cur = detail
            if (cur == null || cur.strOrNull("nextCursor") != metaCursor) return SessionUpdate(ignored = true)
            val existingIds = HashSet<String>()
            for (m in cur.arr("messages") ?: emptyList()) (m as? JsonObject)?.strOrNull("id")?.let { existingIds.add(it) }
            val older = ArrayList<JsonElement>()
            for (m in item.arr("messages") ?: emptyList()) {
                val id = (m as? JsonObject)?.strOrNull("id")
                if (id == null || !existingIds.contains(id)) older.add(m)
            }
            val combined = ArrayList<JsonElement>(older)
            combined.addAll(cur.arr("messages") ?: emptyList())
            val nextMap = LinkedHashMap<String, JsonElement>(cur)
            nextMap["messages"] = JsonArray(combined)
            if (item.containsKey("nextCursor")) nextMap["nextCursor"] = item["nextCursor"]!! else nextMap["nextCursor"] = JsonNull
            detail = JsonObject(nextMap)
            val res = SessionUpdate(detail = detail, prepended = older.size, mode = "older")
            val bCur = bridge?.strOrNull("nextCursor")
            return if (bCur != null) res.copy(needNextCursor = bCur) else res
        }

        if (bridge != null && !(requestMeta?.bridge == true)) {
            queuedTail = item
            return SessionUpdate(queued = true, detail = detail)
        }
        val tail = if (requestMeta?.bridge == true) olderTail(bridge ?: item, item) else item
        val merged = joinTail(detail, tail)
        val gap = merged.gap
        if (gap != null) {
            bridge = gap
            return SessionUpdate(detail = detail, gap = true, needNextCursor = gap.strOrNull("nextCursor"))
        }
        bridge = null
        detail = merged.detail
        if (queuedTail != null) {
            queuedTail = null
            return SessionUpdate(detail = detail, mode = "latest", needSyncLatest = true)
        }
        return SessionUpdate(detail = detail, mode = "latest")
    }
}
