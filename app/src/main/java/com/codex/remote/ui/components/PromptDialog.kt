package com.codex.remote.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.codex.remote.net.RemoteBridge
import com.codex.remote.protocol.*
import com.codex.remote.ui.theme.*
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*

private data class PromptOpt(val label: String, val value: String, val desc: String)

private data class PromptQ(
    val title: String,
    val options: List<PromptOpt>,
    val secret: Boolean,
    val multiple: Boolean,
)

private fun parsePromptOptions(q: JsonObject, structured: Boolean): List<PromptOpt> {
    val out = ArrayList<PromptOpt>()
    for (o in q.arr("options") ?: emptyList()) {
        if (o is kotlinx.serialization.json.JsonPrimitive) {
            val label = o.contentOrNull ?: ""
            out.add(PromptOpt(label, label, ""))
        } else {
            val oo = o as? JsonObject ?: continue
            val label = oo.strOrNull("label") ?: oo.strOrNull("id") ?: continue
            val value = if (structured) (oo.strOrNull("id") ?: label) else label
            out.add(PromptOpt(label, value, oo.str("description")))
        }
    }
    return out
}

@Composable
fun PromptDialog(
    prompt: JsonObject,
    bridge: RemoteBridge,
    deviceId: String,
    instanceId: String,
    sessionId: String,
    currentTurnId: String?,
    isRunning: Boolean,
    onReplied: (promptId: String) -> Unit,
    onDismissLocal: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val promptId = prompt.str("id")
    val kind = prompt.str("kind")
    val structured = prompt.bool("structured") == true
    val ocFields = prompt.arr("ocFields")
    val questionsArr = prompt.arr("questions") ?: JsonArray(emptyList())
    val isQuestions = kind == "questions" || questionsArr.isNotEmpty()
    val titles = mapOf("questions" to "等待你回答", "command" to "请求执行命令", "file" to "请求修改文件", "permissions" to "请求额外权限")
    val heading = prompt.str("heading").ifEmpty { titles[kind] ?: "等待授权" }

    val questions = remember(promptId) { questionsArr.mapNotNull { (it as? JsonObject)?.let { q -> PromptQ(q.str("title"), parsePromptOptions(q, structured), q.bool("secret") == true, q.bool("multiple") == true) } } }
    var inputs by remember(promptId) { mutableStateOf(questions.map { "" }) }
    var selected by remember(promptId) { mutableStateOf(questions.map { setOf<String>() }) }
    var formValues by remember(promptId) { mutableStateOf((ocFields ?: JsonArray(emptyList())).map { (it as? JsonObject)?.str("key") ?: "" }.associateWith { "" }) }
    var responding by remember(promptId) { mutableStateOf(false) }
    var submitError by remember(promptId) { mutableStateOf("") }
    var confirmAlways by remember { mutableStateOf(false) }

    fun runCmd(action: String, fields: JsonObject) {
        if (responding) return
        scope.launch {
            responding = true
            submitError = ""
            try {
                bridge.rawCommand(deviceId = deviceId, instanceId = instanceId, sessionId = sessionId, action = action, fields = fields, timeoutMs = 25_000).await()
                onReplied(promptId)
            } catch (e: Exception) {
                responding = false
                submitError = "${e.message ?: "提交未确认"}，请刷新核对是否已生效，避免重复提交。"
            }
        }
    }

    fun replyPrompt(decision: String, extra: JsonObject = JsonObject(emptyMap())) {
        val map = LinkedHashMap<String, kotlinx.serialization.json.JsonElement>()
        map["promptId"] = kotlinx.serialization.json.JsonPrimitive(promptId)
        map["decision"] = kotlinx.serialization.json.JsonPrimitive(decision)
        for ((k, v) in extra) map[k] = v
        runCmd("replyPrompt", JsonObject(map))
    }

    fun submitQuestions() {
        if (isQuestions) {
            val answersArr = kotlinx.serialization.json.buildJsonArray { for (s in inputs) add(kotlinx.serialization.json.JsonPrimitive(s)) }
            val missing = questions.indices.any { i -> inputs[i].trim().isEmpty() && selected[i].isEmpty() }
            if (missing) { submitError = "请回答所有问题"; return }
            if (prompt.bool("async") != true) {
                val extra = buildJsonObject {
                    put("answers", answersArr)
                    if (structured) {
                        put("selections", kotlinx.serialization.json.buildJsonArray {
                            for (s in selected) add(kotlinx.serialization.json.buildJsonArray { for (v in s) add(kotlinx.serialization.json.JsonPrimitive(v)) })
                        })
                    }
                }
                replyPrompt("answer", extra)
                return
            }
            val answers = questions.indices.map { i ->
                inputs.getOrNull(i).orEmpty().ifBlank {
                    selected.getOrNull(i)?.firstOrNull() ?: ""
                }
            }
            val text = if (answers.size == 1) answers[0] else answers.mapIndexed { i, a -> "${questions[i].title}\n$a" }.joinToString("\n\n")
            if (text.length > 100000) { submitError = "回答过长，请缩短后提交"; return }
            val promptTurnId = prompt.strOrNull("turnId") ?: currentTurnId
            if (!currentTurnId.isNullOrEmpty() && !promptTurnId.isNullOrEmpty() && currentTurnId != promptTurnId && isRunning) {
                submitError = "当前轮次已更换，请刷新会话核对"
                return
            }
            if (!promptTurnId.isNullOrEmpty() && (isRunning || prompt.bool("active") == true)) {
                runCmd("replyAsync", buildJsonObject { put("turnId", promptTurnId); put("text", text) })
            } else {
                runCmd("sendMessage", buildJsonObject { put("text", text) })
            }
            return
        }
        if (ocFields != null) {
            val ans = buildJsonObject {
                for ((k, v) in formValues) if (v.trim().isNotEmpty()) put(k, v.trim())
            }
            replyPrompt("answer", buildJsonObject { put("formAnswer", ans) })
            return
        }
        replyPrompt("dismiss")
    }

    val saveRules = prompt.arr("saveRules")?.mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull } ?: emptyList()
    val allow = prompt.bool("allow") == true
    val deny = prompt.bool("deny") == true
    val allowLabel = prompt.str("allowLabel").ifEmpty { if (kind == "permissions") "本轮允许" else "允许一次" }

    Dialog(onDismissRequest = { if (!responding) onDismissLocal() }) {
        Surface(
            shape = RoundedCornerShape(22.dp), color = CardWhite,
            border = androidx.compose.foundation.BorderStroke(1.dp, BorderLight),
            modifier = Modifier.fillMaxWidth().imePadding().heightIn(max = 560.dp),
        ) {
            Column {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                        .background(if (kind == "permissions") StatusAmberBg else StatusBlueBg)
                        .padding(horizontal = 18.dp, vertical = 13.dp),
                ) {
                    Box(
                        Modifier.size(28.dp).background(
                            if (kind == "permissions") Color(0xFFFEF3C7) else Color(0xFFDBEAFE),
                            androidx.compose.foundation.shape.CircleShape,
                        ),
                        contentAlignment = Alignment.Center,
                    ) { Text("!", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = if (kind == "permissions") StatusAmberText else PrimaryBlue) }
                    Spacer(Modifier.width(10.dp))
                    Text(heading, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = if (kind == "permissions") Color(0xFF92400E) else PrimaryBlue)
                }
                Column(modifier = Modifier.padding(18.dp)) {

                Column(modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    val reason = prompt.str("reason")
                    val details = prompt.str("details")
                    val notice = prompt.str("notice")
                    if (reason.isNotEmpty() && !isQuestions && ocFields == null) { Text(reason, fontSize = 14.sp, color = TextMain); Spacer(Modifier.height(6.dp)) }
                    if (details.isNotEmpty() && !isQuestions && ocFields == null) {
                        Text(details, fontSize = 12.sp, color = TextMain, modifier = Modifier.background(Color(0xFFF8FAFC), RoundedCornerShape(8.dp)).padding(10.dp))
                        Spacer(Modifier.height(6.dp))
                    }
                    if (notice.isNotEmpty() && !isQuestions) { Text(notice, fontSize = 12.sp, color = TextMuted); Spacer(Modifier.height(6.dp)) }

                    if (isQuestions) {
                        questions.forEachIndexed { qi, q ->
                            Spacer(Modifier.height(10.dp))
                            Text(q.title, fontWeight = FontWeight.Medium, fontSize = 14.sp, color = TextMain)
                            if (q.options.isNotEmpty()) {
                                Text(if (q.multiple) "可多选，也可补充回答" else "单选，或填写其他回答", fontSize = 11.sp, color = TextMuted)
                                q.options.forEach { opt ->
                                    val isSel = selected[qi].contains(opt.value)
                                    val bg = if (isSel) Color(0xFFE0EDFF) else Color(0xFFFFFFFF)
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 3.dp)
                                            .background(bg, RoundedCornerShape(8.dp))
                                            .border(1.dp, if (isSel) PrimaryBlue else BorderLight, RoundedCornerShape(8.dp))
                                            .clickable(enabled = !responding) {
                                                val cur = selected[qi].toMutableSet()
                                                val newInputs = inputs.toMutableList()
                                                if (structured) {
                                                    if (q.multiple) { if (!cur.add(opt.value)) cur.remove(opt.value) }
                                                    else { cur.clear(); cur.add(opt.value); newInputs[qi] = ""; }
                                                } else {
                                                    newInputs[qi] = opt.label
                                                }
                                                selected = selected.toMutableList().also { it[qi] = cur }
                                                inputs = newInputs
                                            }
                                            .padding(10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(opt.label, fontSize = 13.sp, color = if (isSel) PrimaryBlue else TextMain, modifier = Modifier.weight(1f))
                                        if (opt.desc.isNotEmpty()) Text(opt.desc, fontSize = 11.sp, color = TextMuted)
                                    }
                                }
                            }
                            OutlinedTextField(
                                value = inputs.getOrElse(qi) { "" },
                                onValueChange = { v ->
                                    inputs = inputs.toMutableList().also { it[qi] = v }
                                    if (structured && !q.multiple && v.trim().isNotEmpty()) {
                                        selected = selected.toMutableList().also { it[qi] = emptySet() }
                                    }
                                },
                                placeholder = { Text(if (q.options.isNotEmpty()) "或输入其他回答" else "输入回答", fontSize = 12.sp) },
                                singleLine = q.secret,
                                visualTransformation = if (q.secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
                                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                            )
                        }
                    }

                    if (ocFields != null) {
                        for (fEl in ocFields) {
                            val f = fEl as? JsonObject ?: continue
                            val key = f.str("key")
                            if (key.isEmpty()) continue
                            val title = f.str("title").ifEmpty { key }
                            val required = f.bool("required") != false
                            Text(title + if (!required) "（选填）" else "", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = TextMain, modifier = Modifier.padding(top = 8.dp))
                            val desc = f.str("description")
                            if (desc.isNotEmpty()) Text(desc, fontSize = 11.sp, color = TextMuted)
                            OutlinedTextField(
                                value = formValues[key] ?: "",
                                onValueChange = { formValues = formValues.toMutableMap().also { m -> m[key] = it } },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }

                    if (saveRules.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Text("保存规则：", fontSize = 12.sp, color = TextMuted)
                        Text(saveRules.joinToString("\n"), fontSize = 12.sp, color = TextMain, modifier = Modifier.background(Color(0xFFF8FAFC), RoundedCornerShape(8.dp)).padding(8.dp))
                    }
                }

                if (submitError.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text(submitError, fontSize = 12.sp, color = DangerRed)
                }
                Spacer(Modifier.height(14.dp))

                // Action buttons
                if (isQuestions || ocFields != null) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (prompt.bool("dismissible") == true) {
                            OutlinedButton(onClick = { replyPrompt("dismiss") }, enabled = !responding, modifier = Modifier.weight(1f)) { Text("拒绝回答") }
                        }
                        Button(onClick = { submitQuestions() }, enabled = !responding, modifier = Modifier.weight(1.4f)) {
                            Text(if (responding) "提交中…" else "提交回答")
                        }
                    }
                } else {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (deny) {
                            OutlinedButton(onClick = { replyPrompt("decline") }, enabled = !responding, modifier = Modifier.weight(1f)) {
                                Text("拒绝", color = DangerRed)
                            }
                        }
                        if (allow) {
                            Button(onClick = { replyPrompt("accept") }, enabled = !responding, modifier = Modifier.weight(1f)) {
                                Text(if (responding) "…" else allowLabel, maxLines = 1)
                            }
                        }
                        if (saveRules.isNotEmpty()) {
                            OutlinedButton(onClick = { confirmAlways = true }, enabled = !responding, modifier = Modifier.weight(1f)) { Text("始终允许") }
                        }
                        if (!deny && !allow) {
                            Button(onClick = { replyPrompt("dismiss") }, enabled = !responding, modifier = Modifier.weight(1f)) { Text("关闭提示") }
                        }
                    }
                }
            }
        }
    }
    }

    if (confirmAlways) {
        AlertDialog(
            onDismissRequest = { confirmAlways = false },
            title = { Text("确认始终允许") },
            text = { Text("将保存以下授权规则，匹配的后续操作可自动执行：\n" + saveRules.joinToString("\n")) },
            confirmButton = {
                TextButton(onClick = { confirmAlways = false; replyPrompt("always") }) { Text("确认") }
            },
            dismissButton = { TextButton(onClick = { confirmAlways = false }) { Text("取消") } },
        )
    }
}
