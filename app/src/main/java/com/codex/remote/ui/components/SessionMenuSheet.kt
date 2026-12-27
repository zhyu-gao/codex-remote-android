package com.codex.remote.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codex.remote.ui.effortLabel
import com.codex.remote.ui.theme.*
import kotlinx.serialization.json.JsonObject

/**
 * 聊天页「＋」面板：收纳快捷指令、图片、语音，以及模型、推理强度、权限、切号等会话设置。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SessionMenuSheet(
    models: List<JsonObject>,
    selectedModelId: String,
    modelEnabled: Boolean,
    onSelectModel: (String) -> Unit,
    efforts: List<String>,
    selectedEffort: String,
    onSelectEffort: (String) -> Unit,
    access: String,
    onSelectAccess: (String) -> Unit,
    accountVisible: Boolean,
    accountLabel: String,
    accountNote: String,
    onOpenAccount: () -> Unit,
    isRunning: Boolean,
    onOpenQuick: () -> Unit,
    onPickImage: () -> Unit,
    onVoice: () -> Unit,
    onStop: () -> Unit,
    onDismiss: () -> Unit,
) {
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
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.width(4.dp).height(18.dp).background(PrimaryBlue, RoundedCornerShape(2.dp)))
                Spacer(Modifier.width(8.dp))
                Text("输入与会话", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = TextMain)
            }
            Spacer(Modifier.height(12.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                ActionTile("快捷指令", "常用提示词", onOpenQuick, Modifier.weight(1f))
                ActionTile("添加图片", "最多 4 张", onPickImage, Modifier.weight(1f))
                ActionTile("语音输入", "说话转文字", onVoice, Modifier.weight(1f))
            }

            SectionLabel("模型")
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (models.isEmpty()) {
                    Text("暂无可选模型", fontSize = 12.sp, color = TextMuted)
                }
                for (m in models) {
                    val mid = m.strOrNull("id") ?: m.str("name")
                    val label = m.str("name").ifEmpty { mid }
                    ChoiceChip(
                        label = label,
                        selected = mid == selectedModelId,
                        enabled = modelEnabled,
                        onClick = { onSelectModel(mid) },
                    )
                }
            }
            if (!modelEnabled) {
                Text("运行中不可切换模型", fontSize = 10.5.sp, color = TextMuted, modifier = Modifier.padding(top = 4.dp))
            }

            if (efforts.isNotEmpty()) {
                SectionLabel("推理强度")
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    for (e in efforts) {
                        ChoiceChip(
                            label = effortLabel(e),
                            selected = e == selectedEffort,
                            onClick = { onSelectEffort(e) },
                        )
                    }
                }
            }

            SectionLabel("权限")
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ChoiceChip(
                    label = "需确认",
                    selected = access != "full",
                    onClick = { onSelectAccess("ask") },
                )
                ChoiceChip(
                    label = "完全访问",
                    selected = access == "full",
                    onClick = { onSelectAccess("full") },
                )
            }

            if (accountVisible) {
                SectionLabel("账号")
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = StatusSlateBg,
                    modifier = Modifier.fillMaxWidth().clickable { onOpenAccount() },
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 13.dp, vertical = 11.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("切换账号", fontSize = 13.5.sp, fontWeight = FontWeight.Medium, color = TextMain)
                            Text(
                                listOf(accountLabel, accountNote).filter { it.isNotEmpty() }.joinToString(" · "),
                                fontSize = 11.5.sp,
                                color = TextMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                        }
                        Text("›", fontSize = 18.sp, color = TextMuted)
                    }
                }
            }

            if (isRunning) {
                Spacer(Modifier.height(14.dp))
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = Color(0xFFFEF2F2),
                    border = BorderStroke(1.dp, Color(0xFFFECACA)),
                    modifier = Modifier.fillMaxWidth().clickable { onStop() },
                ) {
                    Text(
                        "■ 停止当前任务",
                        fontSize = 13.5.sp,
                        color = DangerRed,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    )
                }
            }

            Spacer(Modifier.height(10.dp))
            Text("以上设置仅对本会话生效", fontSize = 10.5.sp, color = TextMuted)
        }
    }
}

@Composable
private fun ActionTile(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = Color(0xFFF8FAFC),
        border = BorderStroke(1.dp, Color(0xFFE6ECF5)),
        modifier = modifier.clickable { onClick() },
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 12.dp)) {
            Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = TextMain, maxLines = 1)
            Spacer(Modifier.height(2.dp))
            Text(subtitle, fontSize = 10.5.sp, color = TextMuted, maxLines = 1)
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text,
        fontSize = 11.5.sp,
        color = TextMuted,
        fontWeight = FontWeight.Medium,
        modifier = Modifier.padding(top = 14.dp, bottom = 6.dp),
    )
}

@Composable
private fun ChoiceChip(
    label: String,
    selected: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Surface(
        shape = PillShape,
        color = if (selected) PrimaryBlue else StatusSlateBg,
        modifier = Modifier.clickable(enabled = enabled) { onClick() },
    ) {
        Text(
            label,
            fontSize = 12.5.sp,
            color = if (selected) Color.White else TextMain,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
        )
    }
}

private fun JsonObject.str(key: String): String =
    (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull ?: ""

private fun JsonObject.strOrNull(key: String): String? =
    (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull
