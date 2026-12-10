package com.dididi.subway.domain.commute

import com.dididi.subway.data.DayType
import com.dididi.subway.domain.route.RoutePlan
import com.dididi.subway.domain.route.RoutePlanner
import java.time.LocalDate

/** 赶车节奏：走过去富余充足 / 要快走 / 要跑。 */
enum class Pace { RELAXED, BRISK, RUN }

/**
 * 到起点站要多久（分钟）。walk 正常步行，run 小跑；distanceM 是定位到车站的直线距离（没有定位时为 null）。
 */
data class Reach(val walk: Double, val run: Double, val distanceM: Float? = null) {
    companion object {
        /** 按直线距离估算：绕路系数 1.3，步行 80 米/分、跑 160 米/分，另加 1 分钟进站。 */
        fun fromDistance(m: Float): Reach {
            if (m <= CatchAdvice.IN_STATION_M) return Reach(CatchAdvice.ENTRY_MIN, CatchAdvice.ENTRY_MIN, m)
            val path = m * CatchAdvice.DETOUR
            return Reach(path / CatchAdvice.WALK_M_PER_MIN + CatchAdvice.ENTRY_MIN, path / CatchAdvice.RUN_M_PER_MIN + CatchAdvice.ENTRY_MIN, m)
        }

        /** 路线设置的步行时间（出门提醒）；跑步按 0.55 倍。 */
        fun fromWalkMinutes(w: Int): Reach = Reach(w.toDouble(), w * 0.55)
    }
}

/**
 * catchable：卡片主显示、点出发就坐的那班——一般是走过去能赶上的第一班；
 *   如果再早一班跑一跑就能赶上（只需比步行快不到 [CatchAdvice.MAX_RUN_GAIN] 分钟），就是那班。
 * missed：比 catchable 更早、已经赶不上的那班；next：catchable 之后的一班，
 *   nextByWalking = true 表示 catchable 要跑、next 是走过去能坐上的那班。
 * pace：赶 catchable 要什么节奏（不知道到站耗时、或按间隔估算的线路为 null）。
 */
data class Advice(
    val catchable: RoutePlan, val pace: Pace?, val missed: RoutePlan?, val next: RoutePlan?,
    val reach: Reach? = null, val nextByWalking: Boolean = false,
) {
    /** 节奏随倒计时实时变化：界面每秒用它重算。 */
    fun paceAt(now: Double): Pace? = if (catchable.legs.first().estimated) null else reach?.let { CatchAdvice.pace(catchable.departMinutes - now, it) }
}

/** 置顶日常路线的赶车建议。纯函数，不依赖 Android。 */
object CatchAdvice {
    const val WALK_M_PER_MIN = 80.0
    const val RUN_M_PER_MIN = 160.0
    const val DETOUR = 1.3
    const val ENTRY_MIN = 1.0
    const val IN_STATION_M = 150f
    /** 超过这个距离多半不在起点附近，按距离估算不可靠。 */
    const val MAX_RELIABLE_M = 2000f
    /** 步行到站后至少富余这么多分钟才算从容。 */
    const val RELAXED_SLACK = 2.0
    /** 跑步最多比步行快这么多分钟才建议跑（再多就是长距离奔跑，不现实）。 */
    const val MAX_RUN_GAIN = 3.0

    /** 到站耗时：定位可靠就按距离，否则用路线的步行时间；都没有返回 null。 */
    fun reach(distanceM: Float?, walkMinutes: Int): Reach? = when {
        distanceM != null && distanceM <= MAX_RELIABLE_M -> Reach.fromDistance(distanceM)
        walkMinutes > 0 -> Reach.fromWalkMinutes(walkMinutes).copy(distanceM = distanceM)
        else -> null
    }

    fun advise(planner: RoutePlanner, from: String, to: String, now: Double, day: DayType, date: LocalDate, reach: Reach?): Advice? {
        val soonest = planner.plan(from, to, now, day, date) ?: return null
        val byWalk = if (reach == null) soonest else planner.plan(from, to, now + reach.walk, day, date) ?: return null
        val estimated = byWalk.legs.first().estimated
        // 再早一班：跑着能赶上（倒计时 ≥ run）、且只需比步行快一点（倒计时 ≥ walk − MAX_RUN_GAIN）
        val byRun = if (reach == null || estimated) null
            else planner.plan(from, to, now + maxOf(reach.run, reach.walk - MAX_RUN_GAIN), day, date)
                ?.takeIf { it.departMinutes < byWalk.departMinutes }
        val catchable = byRun ?: byWalk
        val missed = soonest.takeIf { it.departMinutes < catchable.departMinutes && !estimated }
        // 时刻表按分钟，同一班车到发车后半分钟内仍算这一班，+0.6 才是下一班
        val next = when {
            estimated -> null
            byRun != null -> byWalk
            else -> planner.plan(from, to, catchable.departMinutes + 0.6, day, date)
        }
        val pace = if (estimated) null else reach?.let { pace(catchable.departMinutes - now, it) }
        return Advice(catchable, pace, missed, next, reach, nextByWalking = byRun != null)
    }

    fun pace(countdown: Double, reach: Reach): Pace = when {
        countdown - reach.walk >= RELAXED_SLACK -> Pace.RELAXED
        countdown >= reach.walk -> Pace.BRISK
        else -> Pace.RUN
    }
}
