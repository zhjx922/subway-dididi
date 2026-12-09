package com.dididi.subway.ui.theme

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

/** 字体层级。数字一律等宽（tnum），倒计时跳动不抖。 */
object DType {
    private const val TNUM = "tnum"
    val countdownXL = TextStyle(fontSize = 64.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.03).em, fontFeatureSettings = TNUM, lineHeight = 64.sp)
    val countdown = TextStyle(fontSize = 30.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.02).em, fontFeatureSettings = TNUM, lineHeight = 32.sp)
    val title = TextStyle(fontSize = 26.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.02).em)
    val station = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.01).em)
    val body = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Medium)
    val caption = TextStyle(fontSize = 13.sp, fontFeatureSettings = TNUM)
    val micro = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = TNUM)
}
