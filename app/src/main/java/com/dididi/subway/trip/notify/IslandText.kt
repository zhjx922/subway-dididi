package com.dididi.subway.trip.notify

import com.dididi.subway.trip.Trip
import com.dididi.subway.trip.TripPhase
import kotlin.math.ceil

/**
 * 灵动岛右侧的极简文案（shortCriticalText）。纯函数，便于单测。
 *
 * | 阶段                 | 文案            |
 * | 等车 > 1 分钟         | 2分 进站        |
 * | 等车 ≤ 1 分钟         | 40秒 进站       |
 * | 车上，还有多站        | 3分·2站         |
 * | 车上，下一站下车      | 2分 下车 / 45秒 下车 |
 * | 换乘（等下一段车）    | 换10号线 4分     |
 * | 到达                 | 已到达          |
 */
object IslandText {

    fun short(phase: TripPhase, trip: Trip, now: Double): String = when (phase) {
        is TripPhase.Arrived -> "已到达"
        is TripPhase.Waiting -> when {
            phase.leg.estimated -> interval(phase.leg.interval) ?: "等车中"
            phase.legIndex > 0 -> "换${phase.leg.line.name} ${minutes(phase.targetMinutes - now)}"
            else -> "${countdown(phase.targetMinutes - now)} 进站"
        }
        is TripPhase.Riding ->
            if (phase.stopsLeft <= 1) "${countdown(phase.targetMinutes - now)} 下车"
            else "${minutes(phase.targetMinutes - now)}·${phase.stopsLeft}站"
    }

    /** 官方间隔压成岛上短文案："平均5分" → "5分一班"，"4分～9分" → "4~9分一班"。 */
    fun interval(text: String?): String? {
        text ?: return null
        val t = text.removePrefix("平均")
        val range = Regex("^(\\d+)分～(\\d+)分$").find(t)
        return if (range != null) "${range.groupValues[1]}~${range.groupValues[2]}分一班" else "${t}一班"
    }

    /** 1 分钟内显示秒，否则向上取整显示分钟。 */
    fun countdown(min: Double): String =
        if (min < 1) "${kotlin.math.round(min * 60).toInt().coerceAtLeast(0)}秒" else minutes(min)

    private fun minutes(min: Double): String = "${ceil(min).toInt().coerceAtLeast(1)}分"

    /** 是否处于"提醒窗口"：到站前 arriveLeadSec 秒、进站前 boardLeadSec 秒、到达后 10 秒内。 */
    fun alertWindow(phase: TripPhase, now: Double, arriveLeadSec: Int, boardLeadSec: Int): Boolean {
        val leftSec = (phase.targetMinutes - now) * 60
        return when (phase) {
            is TripPhase.Waiting -> leftSec <= boardLeadSec
            is TripPhase.Riding -> leftSec <= arriveLeadSec
            is TripPhase.Arrived -> -leftSec <= 10
        }
    }

    /** 声音播报文案。transferLine 为换乘线路名（如 "10号线"），boarding 表示进站提醒。 */
    fun speech(station: String, transferLine: String? = null, boardingLine: String? = null): String = when {
        boardingLine != null -> "${boardingLine.spaced()} 即将进站，请准备上车"
        transferLine != null -> "快到 $station 了，请准备下车，换乘 ${transferLine.spaced()}"
        else -> "快到 $station 了，请准备下车"
    }

    /** "10号线" → "10 号线"，播报更自然。 */
    private fun String.spaced() = replace(Regex("(\\d+)号线"), "$1 号线")
}
