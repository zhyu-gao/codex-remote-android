package com.codex.remote.ui.components

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codex.remote.ui.theme.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
private data class QuickPrompt(val title: String, val text: String)

private val PRESETS = listOf(
    QuickPrompt("查看当前状态", "/status"),
    QuickPrompt("总结本轮改动", "总结本轮已完成的代码改动，列出关键文件和验证结果。"),
    QuickPrompt("运行测试并修复", "运行项目测试，如有失败请定位原因并修复。"),
    QuickPrompt("审查最近 diff", "审查最近的代码改动，指出潜在问题与改进建议。"),
    QuickPrompt("继续刚才的任务", "继续完成刚才未完成的任务，并简要说明进展。"),
    QuickPrompt("只做计划不改动", "先给出实现计划与影响范围，暂不修改任何文件。"),
)

private fun loadCustoms(prefs: android.content.SharedPreferences): List<QuickPrompt> {
    val raw = prefs.getString("custom_prompts", "").orEmpty()
    if (raw.isEmpty()) return emptyList()
    return runCatching { Json.decodeFromString<List<QuickPrompt>>(raw) }.getOrDefault(emptyList())
}

private fun saveCustoms(prefs: android.content.SharedPreferences, items: List<QuickPrompt>) {
    prefs.edit().putString("custom_prompts", Json.encodeToString(items)).apply()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuickPromptsSheet(
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("codex_remote_quick_prompts", Context.MODE_PRIVATE) }
    var customs by remember { mutableStateOf(loadCustoms(prefs)) }
    var adding by remember { mutableStateOf(false) }
    var newTitle by remember { mutableStateOf("") }
    var newText by remember { mutableStateOf("") }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.width(4.dp).height(18.dp).background(PrimaryBlue, RoundedCornerShape(2.dp)))
                Spacer(Modifier.width(8.dp))
                Text("快捷指令", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = TextMain)
            }
            Text("点击填入输入框，可自定义常用提示词", fontSize = 11.5.sp, color = TextMuted, modifier = Modifier.padding(top = 2.dp))
            Spacer(Modifier.height(8.dp))
            Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                for ((idx, q) in (PRESETS + customs).withIndex()) {
                    val isCustom = idx >= PRESETS.size
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = Color(0xFFF8FAFC),
                        border = BorderStroke(1.dp, Color(0xFFE6ECF5)),
                        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                                .clickable { onPick(q.text); onDismiss() }
                                .padding(horizontal = 10.dp, vertical = 9.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(q.title, fontSize = 13.5.sp, fontWeight = FontWeight.Medium, color = TextMain, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(q.text, fontSize = 11.sp, color = TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
                            }
                            if (isCustom) {
                                TextButton(
                                    onClick = {
                                        customs = customs.filterNot { it.title == q.title && it.text == q.text }
                                        saveCustoms(prefs, customs)
                                    },
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                ) { Text("删除", fontSize = 11.sp, color = TextMuted) }
                            }
                        }
                    }
                }
                TextButton(onClick = { adding = true }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) {
                    Text("+ 添加自定义指令", fontSize = 13.sp)
                }
            }
        }
    }

    if (adding) {
        AlertDialog(
            onDismissRequest = { adding = false },
            title = { Text("添加快捷指令") },
            text = {
                Column {
                    OutlinedTextField(
                        value = newTitle, onValueChange = { newTitle = it },
                        placeholder = { Text("名称，如：发布前检查", fontSize = 12.sp) },
                        singleLine = true, modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = newText, onValueChange = { newText = it },
                        placeholder = { Text("提示词内容…", fontSize = 12.sp) },
                        minLines = 3, maxLines = 5, modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = newTitle.isNotBlank() && newText.isNotBlank(),
                    onClick = {
                        val item = QuickPrompt(newTitle.trim(), newText.trim())
                        customs = customs + item
                        saveCustoms(prefs, customs)
                        newTitle = ""
                        newText = ""
                        adding = false
                    },
                ) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { adding = false }) { Text("取消") } },
        )
    }
}
