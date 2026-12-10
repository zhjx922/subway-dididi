package com.dididi.subway.ui.common

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dididi.subway.data.Line
import com.dididi.subway.ui.theme.D
import com.dididi.subway.ui.theme.DType
import com.dididi.subway.ui.theme.Motion
import com.dididi.subway.ui.theme.onLineColor
import com.dididi.subway.ui.theme.pressScale
import com.dididi.subway.ui.theme.reducedMotion

fun Line.composeColor(): Color = Color(android.graphics.Color.parseColor(color))

/** 卡片：白底 + 半透明细描边，不用实线灰边或厚阴影。 */
@Composable
fun DCard(modifier: Modifier = Modifier, padding: Dp = 16.dp, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    Column(
        modifier.fillMaxWidth().clip(shape).background(D.colors.card).border(1.dp, D.colors.hairline, shape).padding(padding),
        content = content,
    )
}

/** 线路色块：13 号线黄底深色字，其余白字。 */
@Composable
fun LineBadge(line: Line, large: Boolean = false) {
    val bg = line.composeColor()
    Box(
        Modifier.clip(RoundedCornerShape(if (large) 10.dp else 6.dp)).background(bg)
            .defaultMinSize(minWidth = if (large) 40.dp else 26.dp)
            .padding(horizontal = if (large) 10.dp else 6.dp, vertical = if (large) 6.dp else 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(line.badge, color = onLineColor(bg), fontWeight = FontWeight.Bold, fontSize = if (large) 18.sp else 13.sp)
    }
}

/** 小标签：区间车、推算、首班等。 */
@Composable
fun Pill(text: String, fg: Color = D.colors.textSecondary, bg: Color = D.colors.chip) {
    Text(
        text, style = DType.micro, color = fg,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(bg).padding(horizontal = 8.dp, vertical = 3.dp),
    )
}

enum class BtnKind { Primary, Secondary, Ghost }

/** 按钮：按下缩到 0.97（120ms ease-out）；可选长按与触感反馈。 */
@Composable
fun DButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    kind: BtnKind = BtnKind.Primary,
    color: Color? = null,
    haptic: Boolean = false,
    onLongClick: (() -> Unit)? = null,
) {
    val src = remember { MutableInteractionSource() }
    val hf = LocalHapticFeedback.current
    val c = D.colors
    val bg = when (kind) { BtnKind.Primary -> color ?: c.accent; BtnKind.Secondary -> c.chip; BtnKind.Ghost -> Color.Transparent }
    val fg = when (kind) { BtnKind.Primary -> if (color != null) onLineColor(color) else c.onAccent; else -> c.text }
    Box(
        modifier.pressScale(src).clip(RoundedCornerShape(14.dp)).background(bg)
            .combinedClickable(
                interactionSource = src, indication = null,
                onClick = { if (haptic) hf.performHapticFeedback(HapticFeedbackType.Confirm); onClick() },
                onLongClick = onLongClick?.let { lc -> { hf.performHapticFeedback(HapticFeedbackType.LongPress); lc() } },
            )
            .padding(horizontal = 16.dp, vertical = 11.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = fg, style = DType.body.copy(fontWeight = FontWeight.SemiBold)) }
}

/** 可点击区域（卡片、列表行）的统一按压反馈。 */
@Composable
fun Modifier.pressable(onClick: () -> Unit): Modifier {
    val src = remember { MutableInteractionSource() }
    return this.pressScale(src, 0.98f).clickable(interactionSource = src, indication = null, onClick = onClick)
}

/**
 * 倒计时。数字等宽（tnum），每秒原地替换、不做任何动画：
 * 高频变化做淡入淡出会出现新旧数字叠影（真机截图已验证），按 skills 规则"高频操作不动"。
 * 1 分钟内用强调色。
 */
@Composable
fun Countdown(minutesLeft: Double, style: TextStyle = DType.countdown, urgentColor: Color = D.colors.danger, forceUrgent: Boolean = false) {
    val cd = countdownParts(minutesLeft)
    Text(cd.label, style = style, color = if (cd.urgent || forceUrgent) urgentColor else D.colors.text, maxLines = 1)
}

data class CountdownParts(val label: String, val urgent: Boolean)

fun countdownParts(minutesLeft: Double): CountdownParts {
    val totalSec = (minutesLeft * 60).toInt().coerceAtLeast(0)
    return when {
        totalSec < 30 -> CountdownParts("进站", true)
        totalSec < 60 -> CountdownParts("${totalSec}秒", true)
        totalSec < 3600 -> CountdownParts("%d:%02d".format(totalSec / 60, totalSec % 60), false)
        else -> CountdownParts("${totalSec / 3600}时${(totalSec % 3600) / 60}分", false)
    }
}

/** 依次入场：首次出现时 alpha 0 + 下移 8dp + scale 0.97 → 正常，间隔 50ms。 */
@Composable
fun Modifier.staggerIn(index: Int, key: Any = Unit): Modifier {
    val reduced = reducedMotion()
    var shown by remember(key) { mutableStateOf(reduced) }
    LaunchedEffect(key) { if (!reduced) { kotlinx.coroutines.delay((index * Motion.STAGGER).toLong()); shown = true } }
    val t by androidx.compose.animation.core.animateFloatAsState(
        if (shown) 1f else 0f, tween(Motion.ENTER, easing = Motion.EaseOut), label = "stagger",
    )
    return this.then(Modifier.graphicsLayerCompat(t))
}

private fun Modifier.graphicsLayerCompat(t: Float) = this.then(
    Modifier.graphicsLayer {
        alpha = t
        translationY = (1f - t) * 8.dp.toPx()
        val s = 0.97f + 0.03f * t; scaleX = s; scaleY = s
    }
)

/** 徽标文字：数字线路显示编号，其它显示简称（金山铁路 → 金山）。 */
val Line.badge: String get() = if (id.all { it.isDigit() } || id.length <= 3) id else name.removeSuffix("铁路").removeSuffix("线")
