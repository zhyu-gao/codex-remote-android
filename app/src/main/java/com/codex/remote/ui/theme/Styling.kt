package com.codex.remote.ui.theme

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 与启动器图标一致的品牌渐变（支持海蓝 / 靛紫 / 翠绿强调色） */
val BrandGradient: Brush
    @Composable get() = when (LocalAccentColor.current) {
        "indigo" -> Brush.linearGradient(listOf(Color(0xFF4F46E5), Color(0xFF6366F1), Color(0xFF7C3AED)))
        "emerald" -> Brush.linearGradient(listOf(Color(0xFF059669), Color(0xFF0D9488), Color(0xFF0284C7)))
        else -> Brush.linearGradient(listOf(Color(0xFF2563EB), Color(0xFF4F46E5), Color(0xFF6D3FD6)))
    }
val BrandButtonGradient: Brush
    @Composable get() = when (LocalAccentColor.current) {
        "indigo" -> Brush.linearGradient(listOf(Color(0xFF4F46E5), Color(0xFF7C3AED)))
        "emerald" -> Brush.linearGradient(listOf(Color(0xFF059669), Color(0xFF0D9488)))
        else -> Brush.linearGradient(listOf(Color(0xFF2563EB), Color(0xFF4F46E5)))
    }
val BrandSoftGradient: Brush
    @Composable get() {
        val dark = LocalDarkTheme.current
        return when (LocalAccentColor.current) {
            "indigo" -> if (dark) Brush.linearGradient(listOf(Color(0xFF191B3A), Color(0xFF1F1D42)))
            else Brush.linearGradient(listOf(Color(0xFFF5F3FF), Color(0xFFEEF2FF)))
            "emerald" -> if (dark) Brush.linearGradient(listOf(Color(0xFF0E2924), Color(0xFF0F2630)))
            else Brush.linearGradient(listOf(Color(0xFFECFDF5), Color(0xFFF0FDFA)))
            else -> if (dark) Brush.linearGradient(listOf(Color(0xFF142038), Color(0xFF192240)))
            else Brush.linearGradient(listOf(Color(0xFFF5F9FF), Color(0xFFF3F4FF)))
        }
    }

val HeroGradient: Brush
    @Composable get() = when (LocalAccentColor.current) {
        "indigo" -> Brush.linearGradient(listOf(Color(0xFF4338CA), Color(0xFF5B21B6), Color(0xFF6D28D9)))
        "emerald" -> Brush.linearGradient(listOf(Color(0xFF047857), Color(0xFF0F766E), Color(0xFF0369A1)))
        else -> Brush.linearGradient(listOf(Color(0xFF1D4ED8), Color(0xFF3B4FD8), Color(0xFF5B3FD6)))
    }
val OfflineHeroGradient = Brush.linearGradient(
    listOf(Color(0xFF475569), Color(0xFF334155)),
)
val UserBubbleGradient: Brush
    @Composable get() {
        val dark = LocalDarkTheme.current
        return when (LocalAccentColor.current) {
            "indigo" -> if (dark) Brush.linearGradient(listOf(Color(0xFF232552), Color(0xFF2A245B)))
            else Brush.linearGradient(listOf(Color(0xFFEEF2FF), Color(0xFFF3E8FF)))
            "emerald" -> if (dark) Brush.linearGradient(listOf(Color(0xFF123B32), Color(0xFF133640)))
            else Brush.linearGradient(listOf(Color(0xFFECFDF5), Color(0xFFE6FFFA)))
            else -> if (dark) Brush.linearGradient(listOf(Color(0xFF1B3459), Color(0xFF23325C)))
            else Brush.linearGradient(listOf(Color(0xFFE7F1FF), Color(0xFFEEF0FF)))
        }
    }

val HeaderSoftGradient: Brush
    @Composable get() = if (LocalDarkTheme.current)
        Brush.linearGradient(listOf(Color(0xFF10192B), Color(0xFF0C1424)))
    else Brush.linearGradient(listOf(Color(0xFFFCFDFF), Color(0xFFF3F6FE)))

val CardShape = RoundedCornerShape(18.dp)
val InnerCardShape = RoundedCornerShape(14.dp)
val PillShape = RoundedCornerShape(99.dp)
val SoftBorder: BorderStroke
    @Composable get() = BorderStroke(1.dp, if (LocalDarkTheme.current) Color(0xFF24334D) else Color(0xFFE4EBF4))
val SoftShadowColor: Color
    @Composable get() = if (LocalDarkTheme.current) Color(0x40000000) else Color(0x161E3A6B)
val SoftSpotColor: Color
    @Composable get() = if (LocalDarkTheme.current) Color(0x30000000) else Color(0x101E3A6B)

/** 统一的柔和卡片阴影 */
@Composable
fun Modifier.softCardShadow(elevation: Dp = 2.dp): Modifier = this.shadow(
    elevation = if (LocalDarkTheme.current) (elevation * 0.5f) else elevation,
    shape = CardShape,
    ambientColor = SoftShadowColor,
    spotColor = SoftSpotColor,
)

/* ---------- 语义化浅/深色表面与状态 Token ---------- */

val PrimaryFill: Color
    @Composable get() = when (LocalAccentColor.current) {
        "indigo" -> Color(0xFF4F46E5)
        "emerald" -> Color(0xFF059669)
        else -> Color(0xFF2563EB)
    }

val SurfaceSubtle: Color
    @Composable get() = if (LocalDarkTheme.current) Color(0xFF1C2940) else Color(0xFFF1F5F9)
val SurfaceElevated: Color
    @Composable get() = if (LocalDarkTheme.current) Color(0xFF18243A) else Color(0xFFF8FAFC)
val SurfaceInput: Color
    @Composable get() = if (LocalDarkTheme.current) Color(0xFF0F1829) else Color(0xFFFFFFFF)
val DividerSoft: Color
    @Composable get() = if (LocalDarkTheme.current) Color(0xFF1E2D46) else Color(0xFFEEF2F7)
val DisabledSurface: Color
    @Composable get() = if (LocalDarkTheme.current) Color(0xFF223047) else Color(0xFFE2E8F0)
val DisabledContent: Color
    @Composable get() = if (LocalDarkTheme.current) Color(0xFF64748B) else Color(0xFF94A3B8)
val SubtleChevron: Color
    @Composable get() = if (LocalDarkTheme.current) Color(0xFF475569) else Color(0xFFCBD5E1)
val SelectedRowBg: Color
    @Composable get() {
        val dark = LocalDarkTheme.current
        return when (LocalAccentColor.current) {
            "indigo" -> if (dark) Color(0xFF242450) else Color(0xFFEEF2FF)
            "emerald" -> if (dark) Color(0xFF10352C) else Color(0xFFECFDF5)
            else -> if (dark) Color(0xFF1A3052) else Color(0xFFF0F7FF)
        }
    }

val UserBubbleBorder: Color
    @Composable get() {
        val dark = LocalDarkTheme.current
        return when (LocalAccentColor.current) {
            "indigo" -> if (dark) Color(0xFF3F3E7A) else Color(0xFFC7D2FE)
            "emerald" -> if (dark) Color(0xFF1F5D4E) else Color(0xFFA7F3D0)
            else -> if (dark) Color(0xFF2E5080) else Color(0xFFC7DBFF)
        }
    }
val StreamBorderColor: Color
    @Composable get() {
        val dark = LocalDarkTheme.current
        return when (LocalAccentColor.current) {
            "indigo" -> if (dark) Color(0xFF4338CA) else Color(0xFFC7D2FE)
            "emerald" -> if (dark) Color(0xFF059669) else Color(0xFFA7F3D0)
            else -> if (dark) Color(0xFF2E558A) else Color(0xFFBFD7FF)
        }
    }

val CodeCardBg: Color
    @Composable get() = if (LocalDarkTheme.current) Color(0xFF0D1526) else Color(0xFFF8FAFC)
val CodeCardHeaderBg: Color
    @Composable get() = if (LocalDarkTheme.current) Color(0xFF162035) else Color(0xFFF1F5F9)
val CodeCardBorder: Color
    @Composable get() = if (LocalDarkTheme.current) Color(0xFF253552) else Color(0xFFE2E8F0)
val CodeCardText: Color
    @Composable get() = if (LocalDarkTheme.current) Color(0xFFE2E8F0) else Color(0xFF1E293B)

val CodeUserBg: Color
    @Composable get() = if (LocalDarkTheme.current) Color(0xFF0F1B30) else Color(0xFFFFFFFF)
val CodeUserHeaderBg: Color
    @Composable get() = if (LocalDarkTheme.current) Color(0xFF182A47) else Color(0xFFEFF6FF)
val CodeUserBorder: Color
    @Composable get() = if (LocalDarkTheme.current) Color(0xFF2E4D7B) else Color(0xFFBFDBFE)

val StatusAmberBg: Color
    @Composable get() = if (LocalDarkTheme.current) Color(0xFF34240B) else Color(0xFFFFFBEB)
val StatusAmberBorder: Color
    @Composable get() = if (LocalDarkTheme.current) Color(0xFF6B4C18) else Color(0xFFFDE68A)
val StatusAmberText: Color
    @Composable get() = if (LocalDarkTheme.current) Color(0xFFFCD34D) else Color(0xFFB45309)
val StatusAmberStrongText: Color
    @Composable get() = if (LocalDarkTheme.current) Color(0xFFFDE68A) else Color(0xFF92400E)
val StatusAmberBadgeBg: Color
    @Composable get() = if (LocalDarkTheme.current) Color(0xFF4B3510) else Color(0xFFFEF3C7)
val StatusAmberRowBg: Color
    @Composable get() = if (LocalDarkTheme.current) Color(0x88111B2E) else Color(0xB8FFFFFF)

val StatusOrangeBg: Color
    @Composable get() = if (LocalDarkTheme.current) Color(0xFF351D0E) else Color(0xFFFFF7ED)
val StatusOrangeBorder: Color
    @Composable get() = if (LocalDarkTheme.current) Color(0xFF6E3B18) else Color(0xFFFED7AA)
val StatusOrangeIconBg: Color
    @Composable get() = if (LocalDarkTheme.current) Color(0xFF4D2912) else Color(0xFFFFEDD5)
val StatusOrangeText: Color
    @Composable get() = if (LocalDarkTheme.current) Color(0xFFFDBA74) else Color(0xFF9A3412)
val StatusOrangeSubText: Color
    @Composable get() = if (LocalDarkTheme.current) Color(0xFFFED7AA) else Color(0xFF7C2D12)
val StatusOrangeAccent: Color
    @Composable get() = if (LocalDarkTheme.current) Color(0xFFFB923C) else Color(0xFFC2410C)

val StatusRedBg: Color
    @Composable get() = if (LocalDarkTheme.current) Color(0xFF3B1519) else Color(0xFFFEF2F2)
val StatusRedBorder: Color
    @Composable get() = if (LocalDarkTheme.current) Color(0xFF7F2329) else Color(0xFFFECACA)
val StatusRedBadgeBg: Color
    @Composable get() = if (LocalDarkTheme.current) Color(0xFF4C1D24) else Color(0xFFFEE2E2)
val StatusRedText: Color
    @Composable get() = if (LocalDarkTheme.current) Color(0xFFFCA5A5) else Color(0xFFDC2626)

val StatusGreenBg: Color
    @Composable get() = if (LocalDarkTheme.current) Color(0xFF103320) else Color(0xFFDCFCE7)
val StatusGreenText: Color
    @Composable get() = if (LocalDarkTheme.current) Color(0xFF4ADE80) else Color(0xFF15803D)

val StatusBlueBg: Color
    @Composable get() {
        val dark = LocalDarkTheme.current
        return when (LocalAccentColor.current) {
            "indigo" -> if (dark) Color(0xFF1F2149) else Color(0xFFEEF2FF)
            "emerald" -> if (dark) Color(0xFF0F2F28) else Color(0xFFECFDF5)
            else -> if (dark) Color(0xFF142A4C) else Color(0xFFEFF6FF)
        }
    }
val StatusBlueBorder: Color
    @Composable get() {
        val dark = LocalDarkTheme.current
        return when (LocalAccentColor.current) {
            "indigo" -> if (dark) Color(0xFF393A78) else Color(0xFFC7D2FE)
            "emerald" -> if (dark) Color(0xFF1D5C4C) else Color(0xFFA7F3D0)
            else -> if (dark) Color(0xFF25467A) else Color(0xFFDBEAFE)
        }
    }
val StatusBlueText: Color
    @Composable get() {
        val dark = LocalDarkTheme.current
        return when (LocalAccentColor.current) {
            "indigo" -> if (dark) Color(0xFFC7D2FE) else Color(0xFF4F46E5)
            "emerald" -> if (dark) Color(0xFF6EE7B7) else Color(0xFF059669)
            else -> if (dark) Color(0xFF93C5FD) else Color(0xFF2563EB)
        }
    }

val StatusSlateBg: Color
    @Composable get() = if (LocalDarkTheme.current) Color(0xFF1C2940) else Color(0xFFF1F5F9)
val StatusSlateText: Color
    @Composable get() = if (LocalDarkTheme.current) Color(0xFF94A3B8) else Color(0xFF64748B)

/** 统一状态徽章：浅底 + 语义色文字 + 圆角胶囊 */
@Composable
fun StatusPill(
    text: String,
    bg: Color,
    fg: Color,
    modifier: Modifier = Modifier,
    border: BorderStroke? = null,
    fontSize: TextUnit = 10.sp,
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

/** 呼吸脉冲状态圆点 */
@Composable
fun PulsingDot(
    color: Color,
    size: Dp = 8.dp,
    active: Boolean = true,
    modifier: Modifier = Modifier,
) {
    if (!active) {
        Box(modifier = modifier.size(size).background(color, CircleShape))
        return
    }
    val transition = rememberInfiniteTransition(label = "pulse-dot")
    val haloScale by transition.animateFloat(
        initialValue = 0.85f,
        targetValue = 1.85f,
        animationSpec = infiniteRepeatable(tween(1300), RepeatMode.Restart),
        label = "pulse-scale",
    )
    val haloAlpha by transition.animateFloat(
        initialValue = 0.55f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(tween(1300), RepeatMode.Restart),
        label = "pulse-alpha",
    )
    Box(modifier = modifier.size(size), contentAlignment = Alignment.Center) {
        Box(
            modifier = Modifier
                .size(size)
                .scale(haloScale)
                .alpha(haloAlpha)
                .background(color, CircleShape),
        )
        Box(modifier = Modifier.size(size).background(color, CircleShape))
    }
}

/** 统一的空状态提示卡片 */
@Composable
fun EmptyStateView(
    glyph: String,
    title: String,
    subtitle: String = "",
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(52.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(StatusBlueBg),
            contentAlignment = Alignment.Center,
        ) {
            Text(glyph, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = PrimaryBlue)
        }
        Spacer(Modifier.height(12.dp))
        Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = TextMain, textAlign = TextAlign.Center)
        if (subtitle.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            Text(subtitle, fontSize = 12.sp, color = TextMuted, textAlign = TextAlign.Center, lineHeight = 18.sp)
        }
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(14.dp))
            Surface(
                shape = PillShape,
                color = StatusBlueBg,
                border = BorderStroke(1.dp, StatusBlueBorder),
                modifier = Modifier.clickable { onAction() },
            ) {
                Text(
                    actionLabel,
                    fontSize = 12.5.sp,
                    color = PrimaryBlue,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                )
            }
        }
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

/** 浅/深色自适应微光骨架块 */
@Composable
fun shimmerBrush(): Brush {
    val dark = LocalDarkTheme.current
    val base = if (dark) Color(0xFF1A263D) else Color(0xFFE9EEF5)
    val highlight = if (dark) Color(0xFF263858) else Color(0xFFF6F8FC)
    val transition = rememberInfiniteTransition(label = "shimmer")
    val shift by transition.animateFloat(
        initialValue = -300f,
        targetValue = 900f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1150, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "shimmer-offset",
    )
    return Brush.linearGradient(
        colors = listOf(base, highlight, base),
        start = Offset(shift, 0f),
        end = Offset(shift + 360f, 180f),
    )
}

@Composable
fun ShimmerBlock(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(8.dp),
    brush: Brush = shimmerBrush(),
) {
    Box(modifier = modifier.clip(shape).background(brush))
}

/** 首页 / 项目会话列表加载骨架屏 */
@Composable
fun SessionListSkeleton(count: Int = 4, modifier: Modifier = Modifier) {
    val brush = shimmerBrush()
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        repeat(count) { idx ->
            Surface(
                shape = InnerCardShape,
                color = CardWhite,
                border = SoftBorder,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ShimmerBlock(Modifier.size(36.dp), RoundedCornerShape(11.dp), brush)
                    Spacer(Modifier.width(11.dp))
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        ShimmerBlock(
                            Modifier.fillMaxWidth(if (idx % 2 == 0) 0.72f else 0.56f).height(13.dp),
                            RoundedCornerShape(6.dp),
                            brush,
                        )
                        ShimmerBlock(Modifier.fillMaxWidth(0.38f).height(10.dp), RoundedCornerShape(5.dp), brush)
                    }
                    Spacer(Modifier.width(8.dp))
                    ShimmerBlock(Modifier.width(42.dp).height(22.dp), PillShape, brush)
                }
            }
        }
    }
}

/** 聊天页首次加载气泡骨架屏 */
@Composable
fun ChatLoadingSkeleton(modifier: Modifier = Modifier) {
    val brush = shimmerBrush()
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // 用户气泡占位
        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
            Surface(
                shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 18.dp, bottomEnd = 6.dp),
                color = StatusBlueBg,
                border = BorderStroke(1.dp, StatusBlueBorder),
                modifier = Modifier.fillMaxWidth(0.66f),
            ) {
                Column(modifier = Modifier.padding(13.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    ShimmerBlock(Modifier.fillMaxWidth(0.88f).height(12.dp), RoundedCornerShape(6.dp), brush)
                    ShimmerBlock(Modifier.fillMaxWidth(0.55f).height(12.dp), RoundedCornerShape(6.dp), brush)
                }
            }
        }
        // AI 卡片占位
        repeat(2) { i ->
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = CardWhite,
                border = SoftBorder,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(13.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ShimmerBlock(Modifier.size(22.dp), RoundedCornerShape(7.dp), brush)
                        Spacer(Modifier.width(8.dp))
                        ShimmerBlock(Modifier.width(58.dp).height(11.dp), RoundedCornerShape(5.dp), brush)
                    }
                    ShimmerBlock(Modifier.fillMaxWidth(0.95f).height(12.dp), RoundedCornerShape(6.dp), brush)
                    ShimmerBlock(Modifier.fillMaxWidth(if (i == 0) 0.82f else 0.7f).height(12.dp), RoundedCornerShape(6.dp), brush)
                    if (i == 0) {
                        ShimmerBlock(Modifier.fillMaxWidth().height(56.dp), RoundedCornerShape(10.dp), brush)
                    }
                }
            }
        }
    }
}

/** 用量统计卡片骨架屏 */
@Composable
fun UsageSkeletonGrid(modifier: Modifier = Modifier) {
    val brush = shimmerBrush()
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        repeat(2) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                repeat(2) {
                    Surface(
                        shape = InnerCardShape,
                        color = CardWhite,
                        border = SoftBorder,
                        modifier = Modifier.weight(1f),
                    ) {
                        Column(modifier = Modifier.padding(13.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            ShimmerBlock(Modifier.width(54.dp).height(10.dp), RoundedCornerShape(5.dp), brush)
                            ShimmerBlock(Modifier.width(82.dp).height(22.dp), RoundedCornerShape(7.dp), brush)
                            ShimmerBlock(Modifier.fillMaxWidth().height(5.dp), PillShape, brush)
                            ShimmerBlock(Modifier.fillMaxWidth(0.75f).height(10.dp), RoundedCornerShape(5.dp), brush)
                        }
                    }
                }
            }
        }
    }
}
