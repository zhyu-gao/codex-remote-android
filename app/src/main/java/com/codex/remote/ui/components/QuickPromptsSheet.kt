package com.codex.remote.ui.components

import android.content.Context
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
import androidx.compose.ui.draw.clip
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
    var dialogOpen by remember { mutableStateOf(false) }
    var editingIdx by remember { mutableStateOf<Int?>(null) }
    var draftTitle by remember { mutableStateOf("") }
    var draftText by remember { mutableStateOf("") }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = CardWhite,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 6.dp)
                .padding(bottom = 12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.width(4.dp).height(18.dp).clip(PillShape).background(BrandGradient))
                Spacer(Modifier.width(8.dp))
                Text("快捷指令", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = TextMain)
            }
            Text("点击填入输入框，支持添加和编辑自定义提示词", fontSize = 11.5.sp, color = TextMuted, modifier = Modifier.padding(top = 3.dp))
            Spacer(Modifier.height(10.dp))
            Column(modifier = Modifier.fillMaxWidth().heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                val all = PRESETS + customs
                for ((idx, q) in all.withIndex()) {
                    val isCustom = idx >= PRESETS.size
                    val customIndex = idx - PRESETS.size
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = SurfaceElevated,
                        border = SoftBorder,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onPick(q.text); onDismiss() }
                                .padding(horizontal = 11.dp, vertical = 10.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        q.title,
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = TextMain,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false),
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    StatusPill(
                                        if (isCustom) "自定义" else "预设",
                                        if (isCustom) StatusBlueBg else StatusSlateBg,
                                        if (isCustom) PrimaryBlue else TextMuted,
                                        fontSize = 9.5.sp,
                                    )
                                }
                                Text(
                                    q.text,
                                    fontSize = 11.sp,
                                    color = TextMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(top = 3.dp),
                                )
                            }
                            if (isCustom) {
                                TextButton(
                                    onClick = {
                                        editingIdx = customIndex
                                        draftTitle = q.title
                                        draftText = q.text
                                        dialogOpen = true
                                    },
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                ) { Text("编辑", fontSize = 11.sp, color = PrimaryBlue) }
                                TextButton(
                                    onClick = {
                                        customs = customs.filterIndexed { i, _ -> i != customIndex }
                                        saveCustoms(prefs, customs)
                                    },
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                ) { Text("删除", fontSize = 11.sp, color = DangerRed) }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Surface(
                    shape = PillShape,
                    color = StatusBlueBg,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            editingIdx = null
                            draftTitle = ""
                            draftText = ""
                            dialogOpen = true
                        },
                ) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 10.dp)) {
                        Text("+ 添加自定义指令", fontSize = 13.sp, color = PrimaryBlue, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }

    if (dialogOpen) {
        AlertDialog(
            onDismissRequest = { dialogOpen = false },
            containerColor = CardWhite,
            title = { Text(if (editingIdx == null) "添加快捷指令" else "编辑快捷指令", color = TextMain, fontWeight = FontWeight.Bold) },
            text = {
                Column {
                    OutlinedTextField(
                        value = draftTitle,
                        onValueChange = { draftTitle = it },
                        placeholder = { Text("名称，如：发布前检查", fontSize = 12.sp, color = TextMuted) },
                        singleLine = true,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = draftText,
                        onValueChange = { draftText = it },
                        placeholder = { Text("提示词内容…", fontSize = 12.sp, color = TextMuted) },
                        minLines = 3,
                        maxLines = 5,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = draftTitle.isNotBlank() && draftText.isNotBlank(),
                    onClick = {
                        val item = QuickPrompt(draftTitle.trim(), draftText.trim())
                        val eIdx = editingIdx
                        customs = if (eIdx != null && eIdx in customs.indices) {
                            customs.mapIndexed { i, old -> if (i == eIdx) item else old }
                        } else {
                            customs + item
                        }
                        saveCustoms(prefs, customs)
                        draftTitle = ""
                        draftText = ""
                        editingIdx = null
                        dialogOpen = false
                    },
                ) { Text("保存", color = PrimaryBlue, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { dialogOpen = false }) { Text("取消", color = TextMuted) }
            },
        )
    }
}
