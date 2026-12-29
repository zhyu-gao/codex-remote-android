package com.codex.remote.ui.components

import android.content.Context
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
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
    manageOnly: Boolean = false,
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val prefs = remember { context.getSharedPreferences("codex_remote_quick_prompts", Context.MODE_PRIVATE) }
    var customs by remember { mutableStateOf(loadCustoms(prefs)) }
    var dialogOpen by remember { mutableStateOf(false) }
    var editingIdx by remember { mutableStateOf<Int?>(null) }
    var draftTitle by remember { mutableStateOf("") }
    var draftText by remember { mutableStateOf("") }
    var filterQuery by remember { mutableStateOf("") }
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
            Text(
                if (manageOnly) "管理预设与自定义提示词（在聊天页「+」中一键填入）" else "点击填入输入框，支持添加和编辑自定义提示词",
                fontSize = 11.5.sp,
                color = TextMuted,
                modifier = Modifier.padding(top = 3.dp),
            )
            Spacer(Modifier.height(10.dp))
            val totalPrompts = customs.size + PRESETS.size
            val fq = filterQuery.trim()
            if (totalPrompts > 6) {
                OutlinedTextField(
                    value = filterQuery,
                    onValueChange = { filterQuery = it },
                    placeholder = { Text("筛选快捷指令…", fontSize = 12.sp, color = TextMuted) },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null, tint = TextMuted, modifier = Modifier.size(16.dp)) },
                    trailingIcon = {
                        if (filterQuery.isNotEmpty()) {
                            IconButton(onClick = { filterQuery = "" }) {
                                Icon(Icons.Filled.Clear, contentDescription = "清除", tint = TextMuted, modifier = Modifier.size(15.dp))
                            }
                        }
                    },
                    singleLine = true,
                    shape = PillShape,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                )
            }
            val shownCustoms = customs.mapIndexedNotNull { idx, q ->
                if (fq.isEmpty() || q.title.contains(fq, ignoreCase = true) || q.text.contains(fq, ignoreCase = true)) idx to q else null
            }
            val shownPresets = PRESETS.filter { q ->
                fq.isEmpty() || q.title.contains(fq, ignoreCase = true) || q.text.contains(fq, ignoreCase = true)
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState())
                    .animateContentSize(),
            ) {
                if (fq.isNotEmpty() && shownCustoms.isEmpty() && shownPresets.isEmpty()) {
                    Text("没有匹配的快捷指令", fontSize = 12.5.sp, color = TextMuted, modifier = Modifier.padding(vertical = 18.dp))
                }
                if (shownCustoms.isNotEmpty()) {
                    Text(
                        "自定义 · ${shownCustoms.size}",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = PrimaryBlue,
                        modifier = Modifier.padding(top = 2.dp, bottom = 4.dp),
                    )
                    for ((customIndex, q) in shownCustoms) {
                        QuickPromptRow(
                            title = q.title,
                            text = q.text,
                            isCustom = true,
                            onPick = {
                                if (!manageOnly) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onPick(q.text)
                                    onDismiss()
                                }
                            },
                            onEdit = {
                                editingIdx = customIndex
                                draftTitle = q.title
                                draftText = q.text
                                dialogOpen = true
                            },
                            onDelete = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                customs = customs.filterIndexed { i, _ -> i != customIndex }
                                saveCustoms(prefs, customs)
                            },
                        )
                    }
                    if (shownPresets.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "预设指令 · ${shownPresets.size}",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = TextMuted,
                            modifier = Modifier.padding(bottom = 4.dp),
                        )
                    }
                }
                for (q in shownPresets) {
                    QuickPromptRow(
                        title = q.title,
                        text = q.text,
                        isCustom = false,
                        onPick = {
                            if (!manageOnly) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onPick(q.text)
                                onDismiss()
                            }
                        },
                        onEdit = {},
                        onDelete = {},
                    )
                }
                Spacer(Modifier.height(8.dp))
                Surface(
                    shape = PillShape,
                    color = StatusBlueBg,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(PillShape)
                        .clickable {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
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
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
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

@Composable
private fun QuickPromptRow(
    title: String,
    text: String,
    isCustom: Boolean,
    onPick: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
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
                .clip(RoundedCornerShape(12.dp))
                .clickable(onClick = onPick)
                .padding(horizontal = 11.dp, vertical = 10.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        title,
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
                    text,
                    fontSize = 11.sp,
                    color = TextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 3.dp),
                )
            }
            if (isCustom) {
                TextButton(
                    onClick = onEdit,
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                ) { Text("编辑", fontSize = 11.sp, color = PrimaryBlue) }
                TextButton(
                    onClick = onDelete,
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                ) { Text("删除", fontSize = 11.sp, color = DangerRed) }
            }
        }
    }
}
