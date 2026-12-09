package com.dididi.subway.domain.eta

import com.dididi.subway.data.DayType
import com.dididi.subway.data.Direction
import com.dididi.subway.data.Headway
import com.dididi.subway.data.Line
import com.dididi.subway.data.LineMode
import com.dididi.subway.data.Timetable
import java.time.LocalDate

/** 某个方向上一班车从某站出发的时刻（运营日分钟）。 */
data class Departure(
    val line: Line, val direction: Direction, val stationId: String, val minutes: Double,
    /** true = 来自官方逐车次时刻表；false = 按首末班 + 间隔推算 */
    val official: Boolean = false,
    /** 区间车的终点站 id；null 表示开到本方向终点 */
    val shortTurnTo: String? = null,
    /** true = 按官方间隔估算的上车时刻（INTERVAL 线路首末班之间），不是具体班次。 */
    val estimated: Boolean = false,
    /** 铁路车次号与类型（TRAINS 线路）。 */
    val trainCode: String? = null,
    val trainKind: String? = null,
    /** 官方间隔原文（estimated 时），如 "平均5分"。 */
    val interval: String? = null,
)

/** INTERVAL 线路某站当前的服务状态。 */
data class IntervalInfo(
    val status: Status, val first: Int, val last: Int, val headway: Headway?,
) {
    enum class Status { BEFORE_FIRST, RUNNING, ENDED }
    /** "平均5分一班" / "4分～9分一班"；没有官方间隔时为 null。 */
    val label: String? get() = headway?.text?.let { "${it}一班" }
}

/**
 * 根据首末班车和分时段发车间隔，推算每一站的发车时刻。完全离线。
 * 发车间隔按"本站时刻"所在的时段来取，这是近似处理，误差一般不超过一个发车间隔。
 */
class ScheduleEngine(private val tt: Timetable) {

    /**
     * @param mustReach 要坐到的车站；给了就跳过到不了那里的区间车。
     */
    fun nextDepartures(
        stationId: String, line: Line, direction: Direction, now: Double, day: DayType, count: Int = 2,
        mustReach: String? = null, date: LocalDate? = null,
    ): List<Departure> {
        if (direction.terminalId == stationId) return emptyList() // 终点站不再发车
        if (line.mode == LineMode.INTERVAL) {
            // 只有首末班 + 官方间隔：首班前给首班，运营中给"现在 + 半个间隔"的估算值
            val info = intervalAt(stationId, line, direction, now, day, date) ?: return emptyList()
            return when (info.status) {
                IntervalInfo.Status.ENDED -> emptyList()
                IntervalInfo.Status.BEFORE_FIRST -> listOf(Departure(line, direction, stationId, info.first.toDouble(), official = true))
                IntervalInfo.Status.RUNNING -> listOf(Departure(line, direction, stationId,
                    (now + (info.headway?.typical ?: DEFAULT_HEADWAY) / 2).coerceAtMost(info.last.toDouble()), estimated = true,
                    interval = info.headway?.text))
            }
        }
        direction.officialDepartures(day, stationId)?.let { list ->
            // 时刻表精确到分钟：印着 15:06 的车，到 15:06:30 前都还算"这一班"
            return list.asSequence().filter { it + 0.5 > now }
                .map {
                    val train = direction.trainAt(day, stationId, it)
                    Departure(line, direction, stationId, it.toDouble(), official = true,
                        shortTurnTo = direction.shortTurnTerminal(day, stationId, it) ?: train?.let { t -> trainTerminal(line, direction, t) },
                        trainCode = train?.code, trainKind = train?.kind?.ifEmpty { null })
                }
                .filter { d -> mustReach == null || reaches(line, direction, stationId, d, mustReach, day) }
                .take(count).toList()
        }
        val (first, last) = window(stationId, line, direction, day, date) ?: return emptyList()
        if (now > last) return emptyList()
        val out = ArrayList<Departure>(count)
        var t = first.toDouble()
        val headways = direction.headways[day]
        while (t <= last + 1e-6 && out.size < count) {
            if (t >= now - 1e-6) out += Departure(line, direction, stationId, t)
            t += headwayAt(headways, t)
        }
        return out
    }

    /** 该站全部方向的下一班，供首页卡片使用。 */
    fun boardAt(stationId: String, now: Double, day: DayType, count: Int = 2): List<List<Departure>> =
        tt.linesAt(stationId).flatMap { line ->
            line.directions.map { d -> nextDepartures(stationId, line, d, now, day, count) }
        }

    /** 铁路车次的终点（不是本方向终点时才返回，例如只到莘庄的车）。 */
    private fun trainTerminal(line: Line, d: Direction, t: com.dididi.subway.data.TrainRun): String? {
        val end = t.times.maxByOrNull { it.value }?.key ?: return null
        return end.takeIf { it != d.terminalId && it in line.stationIds }
    }

    /** 这班车从 from 出发能否坐到 target：区间车看终点，铁路车次看是否停靠。 */
    private fun reaches(line: Line, d: Direction, from: String, dep: Departure, target: String, day: DayType): Boolean {
        if (line.mode == LineMode.TRAINS) {
            val train = d.trainAt(day, from, dep.minutes.toInt()) ?: return false
            return (train.times[target] ?: return false) > dep.minutes
        }
        val shortTurnTo = dep.shortTurnTo ?: return true
        val path = Travel.path(line, d.forward, from, shortTurnTo) ?: return false
        return target in path
    }

    /** 本站首末班；缺失时用终点站首末班 + 运行时间推算。 */
    fun window(stationId: String, line: Line, direction: Direction, day: DayType, date: LocalDate? = null): Pair<Int, Int>? {
        val adj = date?.let { direction.lastAdjust?.get(stationId)?.minutes(it) } ?: 0
        val f = direction.firstDeparture[day][stationId]
        val l = direction.lastDeparture[day][stationId]
        if (f != null && l != null) return f to l + adj
        val origin = originOf(line, direction) ?: return null
        val of = direction.firstDeparture[day][origin] ?: return null
        val ol = direction.lastDeparture[day][origin] ?: return null
        val offset = (Travel.seconds(line, direction.forward, origin, stationId) ?: return null) / 60
        return (f ?: (of + offset)) to (l ?: (ol + offset))
    }

    /**
     * INTERVAL 线路：当前官方间隔、首末班（末班已按周五/周六/节前延时调整）、运营状态。
     */
    fun intervalAt(stationId: String, line: Line, direction: Direction, now: Double, day: DayType, date: LocalDate?): IntervalInfo? {
        val (first, last) = window(stationId, line, direction, day, date) ?: return null
        val status = when {
            now < first - 0.5 -> IntervalInfo.Status.BEFORE_FIRST
            now > last + 0.5 -> IntervalInfo.Status.ENDED
            else -> IntervalInfo.Status.RUNNING
        }
        return IntervalInfo(status, first, last, headwayFor(line, direction, stationId, now, day, date))
    }

    private fun originOf(line: Line, d: Direction): String? =
        if (line.loop) d.firstDeparture.weekday.minByOrNull { it.value }?.key
        else if (d.forward) line.stationIds.first() else line.stationIds.last()

    companion object {
        const val DEFAULT_HEADWAY = 6.0
        fun headwayAt(list: List<com.dididi.subway.data.Headway>, t: Double): Double {
            val m = list.firstOrNull { t >= it.from && t < it.to }
                ?: list.firstOrNull { t + 1440 >= it.from && t + 1440 < it.to }
                ?: list.firstOrNull { t - 1440 >= it.from && t - 1440 < it.to }
            return (m?.typical ?: DEFAULT_HEADWAY).coerceAtLeast(1.0)
        }

        /** 按时段、星期、区段挑出官方间隔。 */
        fun headwayFor(line: Line, d: Direction, stationId: String, t: Double, day: DayType, date: LocalDate?): Headway? {
            val dow = date?.dayOfWeek?.value
            val idx = line.stationIds.indexOf(stationId)
            fun ok(h: Headway): Boolean {
                if (h.days != null && (dow == null || dow !in h.days)) return false
                val seg = h.segment ?: return true
                val a = line.stationIds.indexOf(seg[0]); val b = line.stationIds.indexOf(seg[1])
                return idx in minOf(a, b)..maxOf(a, b)
            }
            val list = d.headways.get(day, date).filter(::ok)
            return list.firstOrNull { t >= it.from && t < it.to }
                ?: list.firstOrNull { t + 1440 >= it.from && t + 1440 < it.to }
        }
    }
}
