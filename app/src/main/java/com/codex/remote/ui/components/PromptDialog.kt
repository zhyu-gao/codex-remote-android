package com.codex.remote.ui.components

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.codex.remote.net.RemoteBridge
import com.codex.remote.protocol.*
import com.codex.remote.ui.theme.*
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*

private object PromptDraftStore {
    val qInputs = HashMap<String, List<String>>()
    val qSelected = HashMap<String, List<Set<String>>>()
    val formVals = HashMap<String, Map<String, String>>()

    fun clear(promptId: String) {
        qInputs.remove(promptId)
        qSelected.remove(promptId)
        formVals.remove(promptId)
    }
}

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
        if (o is JsonPrimitive) {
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
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val promptId = prompt.str("id")
    val kind = prompt.str("kind")
    val structured = prompt.bool("structured") == true
    val ocFields = prompt.arr("ocFields")
    val questionsArr = prompt.arr("questions") ?: JsonArray(emptyList())
    val isQuestions = kind == "questions" || questionsArr.isNotEmpty()
    val titles = mapOf("questions" to "等待你回答", "command" to "请求执行命令", "file" to "请求修改文件", "permissions" to "请求额外权限")
    val heading = prompt.str("heading").ifEmpty { titles[kind] ?: "等待授权" }

    val questions = remember(promptId) {
        questionsArr.mapNotNull {
            (it as? JsonObject)?.let { q ->
                PromptQ(q.str("title"), parsePromptOptions(q, structured), q.bool("secret") == true, q.bool("multiple") == true)
            }
        }
    }
    var inputs by remember(promptId) {
        mutableStateOf(PromptDraftStore.qInputs[promptId] ?: questions.map { "" })
    }
    var selected by remember(promptId) {
        mutableStateOf(PromptDraftStore.qSelected[promptId] ?: questions.map { setOf<String>() })
    }
    var formValues by remember(promptId) {
        mutableStateOf(
            PromptDraftStore.formVals[promptId]
                ?: (ocFields ?: JsonArray(emptyList())).map { (it as? JsonObject)?.str("key") ?: "" }.associateWith { "" },
        )
    }
    LaunchedEffect(promptId, inputs, selected, formValues) {
        PromptDraftStore.qInputs[promptId] = inputs
        PromptDraftStore.qSelected[promptId] = selected
        PromptDraftStore.formVals[promptId] = formValues
    }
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
                PromptDraftStore.clear(promptId)
                onReplied(promptId)
            } catch (e: Exception) {
                responding = false
                submitError = "${e.message ?: "提交未确认"}，请刷新核对是否已生效，避免重复提交。"
            }
        }
    }

    fun replyPrompt(decision: String, extra: JsonObject = JsonObject(emptyMap())) {
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        val map = LinkedHashMap<String, JsonElement>()
        map["promptId"] = JsonPrimitive(promptId)
        map["decision"] = JsonPrimitive(decision)
        for ((k, v) in extra) map[k] = v
        runCmd("replyPrompt", JsonObject(map))
    }

    fun submitQuestions() {
        if (isQuestions) {
            val answersArr = buildJsonArray { for (s in inputs) add(JsonPrimitive(s)) }
            val missing = questions.indices.any { i -> inputs[i].trim().isEmpty() && selected[i].isEmpty() }
            if (missing) { submitError = "请回答所有问题"; return }
            if (prompt.bool("async") != true) {
                val extra = buildJsonObject {
                    put("answers", answersArr)
                    if (structured) {
                        put("selections", buildJsonArray {
                            for (s in selected) add(buildJsonArray { for (v in s) add(JsonPrimitive(v)) })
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

    val saveRules = prompt.arr("saveRules")?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: emptyList()
    val allow = prompt.bool("allow") == true
    val deny = prompt.bool("deny") == true
    val allowLabel = prompt.str("allowLabel").ifEmpty { if (kind == "permissions") "本轮允许" else "允许一次" }
    val isWarn = kind == "permissions" || kind == "command"

    val hasDraft = inputs.any { it.isNotBlank() } || selected.any { it.isNotEmpty() } || formValues.values.any { it.isNotBlank() }

    Dialog(
        onDismissRequest = { if (!responding) onDismissLocal() },
        properties = DialogProperties(
            dismissOnClickOutside = !hasDraft && !isQuestions,
            dismissOnBackPress = !responding,
        ),
    ) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = CardWhite,
            border = SoftBorder,
            modifier = Modifier.fillMaxWidth().imePadding().heightIn(max = 580.dp),
        ) {
            Column {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(if (isWarn) StatusAmberBg else StatusBlueBg)
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                ) {
                    Box(
                        Modifier.size(28.dp).background(
                            if (isWarn) StatusAmberBadgeBg else StatusBlueBorder,
                            CircleShape,
                        ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            if (isQuestions) "?" else "!",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (isWarn) StatusAmberText else PrimaryBlue,
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            heading,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (isWarn) StatusAmberStrongText else PrimaryBlue,
                        )
                        if (hasDraft) {
                            Text("已自动暂存草稿", fontSize = 10.5.sp, color = TextMuted)
                        }
                    }
                    Text(
                        "×",
                        fontSize = 19.sp,
                        color = TextMuted,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clickable(enabled = !responding) { onDismissLocal() }
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
                Column(modifier = Modifier.padding(18.dp)) {
                    Column(modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                        val reason = prompt.str("reason")
                        val details = prompt.str("details")
                        val notice = prompt.str("notice")
                        if (reason.isNotEmpty() && !isQuestions && ocFields == null) {
                            Text(reason, fontSize = 14.sp, color = TextMain)
                            Spacer(Modifier.height(8.dp))
                        }
                        if (details.isNotEmpty() && !isQuestions && ocFields == null) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = CodeCardBg,
                                border = BorderStroke(1.dp, CodeCardBorder),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.fillMaxWidth().background(CodeCardHeaderBg).padding(horizontal = 10.dp, vertical = 5.dp),
                                    ) {
                                        Text("详情内容", fontSize = 10.5.sp, color = TextMuted, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                                        Text(
                                            "复制",
                                            fontSize = 10.5.sp,
                                            color = PrimaryBlue,
                                            fontWeight = FontWeight.Medium,
                                            modifier = Modifier.clickable {
                                                clipboard.setText(AnnotatedString(details))
                                                Toast.makeText(context, "已复制详情", Toast.LENGTH_SHORT).show()
                                            },
                                        )
                                    }
                                    Text(
                                        details,
                                        fontSize = 12.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = CodeCardText,
                                        modifier = Modifier.padding(10.dp),
                                    )
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                        }
                        if (notice.isNotEmpty() && !isQuestions) {
                            Text(notice, fontSize = 12.sp, color = TextMuted)
                            Spacer(Modifier.height(6.dp))
                        }

                        if (isQuestions) {
                            questions.forEachIndexed { qi, q ->
                                Spacer(Modifier.height(10.dp))
                                Text(q.title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = TextMain)
                                if (q.options.isNotEmpty()) {
                                    Text(
                                        if (q.multiple) "可多选，也可补充回答" else "单选，或填写其他回答",
                                        fontSize = 11.sp,
                                        color = TextMuted,
                                        modifier = Modifier.padding(vertical = 3.dp),
                                    )
                                    q.options.forEach { opt ->
                                        val isSel = selected[qi].contains(opt.value)
                                        val bg = if (isSel) SelectedRowBg else SurfaceElevated
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(vertical = 3.dp)
                                                .background(bg, RoundedCornerShape(10.dp))
                                                .border(1.dp, if (isSel) PrimaryBlue else BorderLight, RoundedCornerShape(10.dp))
                                                .clickable(enabled = !responding) {
                                                    val cur = selected[qi].toMutableSet()
                                                    val newInputs = inputs.toMutableList()
                                                    if (structured) {
                                                        if (q.multiple) { if (!cur.add(opt.value)) cur.remove(opt.value) }
                                                        else { cur.clear(); cur.add(opt.value); newInputs[qi] = "" }
                                                    } else {
                                                        newInputs[qi] = opt.label
                                                    }
                                                    selected = selected.toMutableList().also { it[qi] = cur }
                                                    inputs = newInputs
                                                }
                                                .padding(11.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(opt.label, fontSize = 13.sp, color = if (isSel) PrimaryBlue else TextMain, fontWeight = if (isSel) FontWeight.SemiBold else FontWeight.Normal, modifier = Modifier.weight(1f))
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
                                    placeholder = { Text(if (q.options.isNotEmpty()) "或输入其他回答" else "输入回答", fontSize = 12.sp, color = TextMuted) },
                                    singleLine = q.secret,
                                    shape = RoundedCornerShape(10.dp),
                                    visualTransformation = if (q.secret) PasswordVisualTransformation() else VisualTransformation.None,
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
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }

                        if (saveRules.isNotEmpty()) {
                            Spacer(Modifier.height(8.dp))
                            Text("保存规则：", fontSize = 12.sp, color = TextMuted)
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = SurfaceElevated,
                                border = SoftBorder,
                                modifier = Modifier.fillMaxWidth().padding(top = 3.dp),
                            ) {
                                Text(
                                    saveRules.joinToString("\n"),
                                    fontSize = 12.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = TextMain,
                                    modifier = Modifier.padding(8.dp),
                                )
                            }
                        }
                    }

                    if (submitError.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Text(submitError, fontSize = 12.sp, color = DangerRed)
                    }
                    Spacer(Modifier.height(14.dp))

                    if (isQuestions || ocFields != null) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (prompt.bool("dismissible") == true) {
                                OutlinedButton(onClick = { replyPrompt("dismiss") }, enabled = !responding, modifier = Modifier.weight(1f)) { Text("拒绝回答", color = DangerRed) }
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
            containerColor = CardWhite,
            title = { Text("确认始终允许", color = TextMain, fontWeight = FontWeight.Bold) },
            text = { Text("将保存以下授权规则，匹配的后续操作可自动执行：\n" + saveRules.joinToString("\n"), color = TextMain) },
            confirmButton = {
                TextButton(onClick = { confirmAlways = false; replyPrompt("always") }) { Text("确认", color = PrimaryBlue, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = { TextButton(onClick = { confirmAlways = false }) { Text("取消", color = TextMuted) } },
        )
    }
}
