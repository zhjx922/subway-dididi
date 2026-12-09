package com.dididi.subway.ui.theme

import android.provider.Settings
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext

/**
 * 动效规范（参照 emilkowalski/skills）：
 * - 进入/出现用强 ease-out，屏内移动用 ease-in-out，永不使用 ease-in
 * - UI 动画 ≤ 300ms，退出比进入快
 * - 每秒刷新的倒计时等高频变化不做位移动画
 */
object Motion {
    val EaseOut = CubicBezierEasing(0.23f, 1f, 0.32f, 1f)
    val EaseInOut = CubicBezierEasing(0.77f, 0f, 0.175f, 1f)
    val Drawer = CubicBezierEasing(0.32f, 0.72f, 0f, 1f)
    const val PRESS = 120
    const val ENTER = 220
    const val EXIT = 160
    const val SHEET = 300
    const val STAGGER = 50
}

/** 系统「动画时长缩放」为 0（关闭动画）时视为减少动态效果。 */
@Composable
fun reducedMotion(): Boolean {
    val ctx = LocalContext.current
    return remember {
        Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }
}

/** 按下时缩到 0.97，给"界面听到了"的即时反馈。与 clickable 共用同一个 interactionSource。 */
@Composable
fun Modifier.pressScale(source: MutableInteractionSource, pressed: Float = 0.97f): Modifier {
    val isPressed by source.collectIsPressedAsState()
    val reduced = reducedMotion()
    val scale by animateFloatAsState(
        targetValue = if (isPressed && !reduced) pressed else 1f,
        animationSpec = tween(Motion.PRESS, easing = Motion.EaseOut),
        label = "press",
    )
    return graphicsLayer { scaleX = scale; scaleY = scale }
}
