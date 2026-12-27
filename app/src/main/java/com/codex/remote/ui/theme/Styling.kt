package com.codex.remote.ui.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 与启动器图标一致的蓝 → 靛紫品牌渐变 */
val BrandGradient = Brush.linearGradient(
    listOf(Color(0xFF2563EB), Color(0xFF4F46E5), Color(0xFF6D3FD6)),
)
val BrandButtonGradient = Brush.linearGradient(
    listOf(Color(0xFF2563EB), Color(0xFF4F46E5)),
)
val BrandSoftGradient = Brush.linearGradient(
    listOf(Color(0xFFF5F9FF), Color(0xFFF3F4FF)),
)
val HeroGradient = Brush.linearGradient(
    listOf(Color(0xFF1D4ED8), Color(0xFF3B4FD8), Color(0xFF5B3FD6)),
)
val UserBubbleGradient = Brush.linearGradient(
    listOf(Color(0xFFE8F2FF), Color(0xFFEEF0FF)),
)
val HeaderSoftGradient = Brush.linearGradient(
    listOf(Color(0xFFFBFCFF), Color(0xFFF4F7FF)),
)

val CardShape = RoundedCornerShape(18.dp)
val InnerCardShape = RoundedCornerShape(14.dp)
val PillShape = RoundedCornerShape(99.dp)
val SoftBorder = BorderStroke(1.dp, Color(0xFFE6ECF5))
val SoftShadowColor = Color(0x141E3A6B)
val SoftSpotColor = Color(0x0F1E3A6B)

/** 统一的柔和卡片阴影 */
fun Modifier.softCardShadow(elevation: Dp = 2.dp): Modifier = this.shadow(
    elevation = elevation,
    shape = CardShape,
    ambientColor = SoftShadowColor,
    spotColor = SoftSpotColor,
)

val StatusAmberBg = Color(0xFFFFFBEB)
val StatusAmberBorder = Color(0xFFFDE68A)
val StatusAmberText = Color(0xFFB45309)
val StatusGreenBg = Color(0xFFDCFCE7)
val StatusGreenText = Color(0xFF15803D)
val StatusBlueBg = Color(0xFFEFF6FF)
val StatusBlueBorder = Color(0xFFDBEAFE)
val StatusBlueText = Color(0xFF2563EB)
val StatusSlateBg = Color(0xFFF1F5F9)
val StatusSlateText = Color(0xFF64748B)

/** 统一状态徽章：浅底 + 语义色文字 + 圆角胶囊 */
@Composable
fun StatusPill(
    text: String,
    bg: Color,
    fg: Color,
    modifier: Modifier = Modifier,
    border: BorderStroke? = null,
    fontSize: androidx.compose.ui.unit.TextUnit = 10.sp,
) {
    Surface(
        shape = RoundedCornerShape(7.dp),
        color = bg,
        border = border,
        modifier = modifier,
    ) {
        Text(
            text,
            fontSize = fontSize,
            color = fg,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

/** 与图标呼应的终端品牌标记（> _） */
@Composable
fun BrandMark(
    size: Dp = 40.dp,
    rounded: Dp = 12.dp,
    showPrompt: Boolean = true,
) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(rounded))
            .background(HeroGradient),
        contentAlignment = Alignment.Center,
    ) {
        if (showPrompt) {
            Text(
                "›_",
                fontSize = (size.value * 0.44f).sp,
                color = Color(0xFF7DD3FC),
                fontWeight = FontWeight.Bold,
            )
        }
    }
}
