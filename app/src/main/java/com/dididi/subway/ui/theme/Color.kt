package com.dididi.subway.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/** 固定品牌色：中性底色 + 线路色做强调，不跟系统壁纸取色。 */
@Immutable
data class DididiColors(
    val bg: Color,
    val card: Color,
    val text: Color,
    val textSecondary: Color,
    val textTertiary: Color,
    val hairline: Color,      // 半透明描边，代替灰色分割线
    val accent: Color,        // 品牌主色（非线路场景的主按钮）
    val onAccent: Color,
    val danger: Color,
    val dangerSoft: Color,
    val warn: Color,          // 提醒但不紧急（如「要快走」）
    val warnSoft: Color,
    val chip: Color,
)

val LightColors = DididiColors(
    bg = Color(0xFFF6F7F9),
    card = Color.White,
    text = Color(0xFF14161A),
    textSecondary = Color(0xFF6B7280),
    textTertiary = Color(0xFF9CA3AF),
    hairline = Color(0x14000000),
    accent = Color(0xFF14161A),
    onAccent = Color.White,
    danger = Color(0xFFDC2626),
    dangerSoft = Color(0x1ADC2626),
    warn = Color(0xFFB45309),
    warnSoft = Color(0x26F59E0B),
    chip = Color(0xFFF0F1F4),
)

val DarkColors = DididiColors(
    bg = Color(0xFF0E0F12),
    card = Color(0xFF1A1C20),
    text = Color(0xFFF3F4F6),
    textSecondary = Color(0xFF9CA3AF),
    textTertiary = Color(0xFF6B7280),
    hairline = Color(0x1AFFFFFF),
    accent = Color(0xFFF3F4F6),
    onAccent = Color(0xFF14161A),
    danger = Color(0xFFF87171),
    dangerSoft = Color(0x26F87171),
    warn = Color(0xFFFBBF24),
    warnSoft = Color(0x26FBBF24),
    chip = Color(0xFF26282D),
)

val LocalDididiColors = staticCompositionLocalOf { LightColors }

internal fun materialScheme(c: DididiColors, dark: Boolean) =
    (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = c.accent, onPrimary = c.onAccent,
        background = c.bg, onBackground = c.text,
        surface = c.card, onSurface = c.text,
        surfaceContainer = c.card, surfaceContainerLow = c.card, surfaceContainerHigh = c.card,
        surfaceContainerHighest = c.chip, surfaceVariant = c.chip,
        onSurfaceVariant = c.textSecondary, outline = c.textTertiary, outlineVariant = c.hairline,
        error = c.danger, secondaryContainer = c.chip, onSecondaryContainer = c.text,
    )

/** 线路色上的文字颜色：13 号线黄底用深色字，与官方标识一致。 */
fun onLineColor(lineColor: Color): Color =
    if (lineColor.red * 0.299f + lineColor.green * 0.587f + lineColor.blue * 0.114f > 0.7f) Color(0xFF14161A) else Color.White
