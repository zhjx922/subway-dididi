package com.dididi.subway.domain.commute

import com.dididi.subway.data.AppSettings
import com.dididi.subway.data.CommuteRoute
import com.dididi.subway.data.DayType
import com.dididi.subway.domain.eta.ServiceClock
import com.dididi.subway.domain.route.RoutePlan
import com.dididi.subway.domain.route.RoutePlanner
import java.time.LocalDate
import java.time.LocalDateTime

/** 出门提醒、末班车提醒的时刻推算。纯函数，不依赖 Android。 */
object CommuteTimes {
    /** 末班车提醒：最晚出门时刻前多少分钟。 */
    val LAST_TRAIN_LEADS = listOf(30, 15)

    /** 运营日结束（凌晨 3 点）。 */
    private const val SERVICE_END = (24 + ServiceClock.SERVICE_DAY_START_HOUR) * 60.0

    /**
     * 出门提醒：现在出门、走 walk 分钟到站，能赶上的前 count 班（每班一个方案）。
     * 按官方间隔估算的线路没有具体班次，只给一班。
     */
    fun leaveOptions(
        planner: RoutePlanner, from: String, to: String, now: Double, walk: Int, day: DayType, date: LocalDate, count: Int = 2,
    ): List<RoutePlan> {
        val out = mutableListOf<RoutePlan>()
        var t = now + walk
        while (out.size < count) {
            val p = planner.plan(from, to, t, day, date) ?: break
            out += p
            if (p.legs.first().estimated) break
            t = p.departMinutes + 0.6   // 时刻表按分钟，同一班车到发车后半分钟内仍算这一班
        }
        return out
    }

    /** 当天（运营日）从 start 起，最后一趟还能到终点的方案；start 时已经没车则返回 null。 */
    fun lastPlan(planner: RoutePlanner, from: String, to: String, start: Double, day: DayType, date: LocalDate): RoutePlan? {
        if (planner.plan(from, to, start, day, date) == null) return null
        if (planner.plan(from, to, SERVICE_END, day, date) != null) return null   // 通宵运营，没有末班
        var lo = start
        var hi = SERVICE_END
        while (hi - lo > 0.25) {
            val mid = (lo + hi) / 2
            if (planner.plan(from, to, mid, day, date) != null) lo = mid else hi = mid
        }
        return planner.plan(from, to, lo, day, date)
    }

    /** 下一次出门提醒的时刻：路线下一个生效日的时段开始。只有上班/下班路线且设了步行时间才提醒。 */
    fun nextLeaveReminder(r: CommuteRoute, s: AppSettings, clock: ServiceClock, now: LocalDateTime): LocalDateTime? {
        if (r.walkMinutes <= 0 || r.kind == CommuteRoute.KIND_CUSTOM) return null
        val start = r.window(s).first
        for (d in 0L..14L) {
            val date = now.toLocalDate().plusDays(d)
            if (!r.activeOn(date.dayOfWeek, clock.dayType(date))) continue
            val at = date.atStartOfDay().plusMinutes(start.toLong())
            if (at.isAfter(now)) return at
        }
        return null
    }

    data class LastTrainAlert(val at: LocalDateTime, val leadMinutes: Int)

    /**
     * 末班车提醒：「下班」路线在最晚出门时刻（末班发车 - 步行时间）前 30、15 分钟。
     * 取最近一个还有提醒没到的生效日。
     */
    fun nextLastTrainAlerts(
        r: CommuteRoute, s: AppSettings, clock: ServiceClock, planner: RoutePlanner, now: LocalDateTime,
    ): List<LastTrainAlert> {
        if (r.kind != CommuteRoute.KIND_PM || !s.lastTrainAlert) return emptyList()
        for (d in 0L..7L) {
            val date = now.toLocalDate().plusDays(d)
            val day = clock.dayType(date)
            if (!r.activeOn(date.dayOfWeek, day)) continue
            val last = lastPlan(planner, r.fromStation, r.toStation, r.window(s).first.toDouble(), day, date) ?: continue
            val leave = last.departMinutes - r.walkMinutes
            val alerts = LAST_TRAIN_LEADS.map { LastTrainAlert(clock.toDateTime(date, leave - it), it) }.filter { it.at.isAfter(now) }
            if (alerts.isNotEmpty()) return alerts
        }
        return emptyList()
    }
}
