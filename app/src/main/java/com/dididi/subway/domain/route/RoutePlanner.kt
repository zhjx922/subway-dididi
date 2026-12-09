package com.dididi.subway.domain.route

import com.dididi.subway.data.DayType
import com.dididi.subway.data.Line
import com.dididi.subway.data.Timetable
import com.dididi.subway.domain.eta.ScheduleEngine
import com.dididi.subway.domain.eta.Travel
import java.util.PriorityQueue

/** 一段乘车。 */
data class Leg(
    val line: Line,
    val forward: Boolean,
    val fromStation: String,
    val toStation: String,
    val departMinutes: Double = 0.0,
    val arriveMinutes: Double = 0.0,
    /** 铁路车次号（TRAINS 线路）。 */
    val trainCode: String? = null,
    /** 发车/到达是按官方间隔估算的（INTERVAL 线路）。 */
    val estimated: Boolean = false,
    /** 官方间隔原文，如 "平均5分"。 */
    val interval: String? = null,
)

data class RoutePlan(val legs: List<Leg>, val departMinutes: Double, val arriveMinutes: Double) {
    val transferCount get() = (legs.size - 1).coerceAtLeast(0)
    val estimated get() = legs.any { it.estimated }
}

/**
 * 在 (车站, 线路, 方向) 构成的图上跑 Dijkstra，找出路径；再按时刻表推算每段的发车和到达时间。
 * 换乘的代价 = 步行时间 + 半个发车间隔 + 换乘惩罚（用户通常不愿意多换一次乘）。
 */
class RoutePlanner(private val tt: Timetable, private val engine: ScheduleEngine) {

    private data class Node(val station: String, val line: String, val forward: Boolean)

    fun plan(from: String, to: String, now: Double, day: DayType, date: java.time.LocalDate? = null): RoutePlan? {
        if (from == to) return null
        val legs = shortestLegs(from, to, now, day) ?: return null
        return schedule(legs, now, day, date)
    }

    /** 给定乘车段（例如日常路线保存的），按当前时刻推算各段时间。 */
    fun schedule(legs: List<Leg>, now: Double, day: DayType, date: java.time.LocalDate? = null): RoutePlan? {
        var t = now
        val out = mutableListOf<Leg>()
        for ((i, leg) in legs.withIndex()) {
            if (i > 0) {
                val prev = legs[i - 1]
                t += tt.transferWalkSeconds(leg.fromStation, prev.line.id, leg.line.id) / 60.0
            }
            val dir = leg.line.direction(leg.forward) ?: return null
            val dep = engine.nextDepartures(leg.fromStation, leg.line, dir, t, day, 1, mustReach = leg.toStation, date = date).firstOrNull() ?: return null
            // 到达时间：有官方逐车次时刻表就按同一班车查表，没有才按站间运行时间推算
            val arrive = com.dididi.subway.domain.eta.TripEstimator
                .stops(leg.line, leg.forward, leg.fromStation, leg.toStation, dep.minutes, day, dep.trainCode).lastOrNull()?.minutes ?: return null
            out += leg.copy(departMinutes = dep.minutes, arriveMinutes = arrive, trainCode = dep.trainCode, estimated = dep.estimated, interval = dep.interval)
            t = arrive
        }
        return RoutePlan(out, out.first().departMinutes, out.last().arriveMinutes)
    }

    private fun shortestLegs(from: String, to: String, now: Double, day: DayType): List<Leg>? {
        val dist = HashMap<Node, Double>()
        val prev = HashMap<Node, Node>()
        val pq = PriorityQueue<Pair<Node, Double>>(compareBy { it.second })

        for (line in tt.linesAt(from)) for (d in line.directions) {
            val n = Node(from, line.id, d.forward)
            dist[n] = halfHeadway(line, d.forward, now, day)
            pq += n to dist[n]!!
        }
        var target: Node? = null
        while (pq.isNotEmpty()) {
            val (u, du) = pq.poll()
            if (du > (dist[u] ?: Double.MAX_VALUE)) continue
            if (u.station == to) { target = u; break }
            for ((v, w) in edges(u, now, day)) {
                val nd = du + w
                if (nd < (dist[v] ?: Double.MAX_VALUE)) { dist[v] = nd; prev[v] = u; pq += v to nd }
            }
        }
        var cur = target ?: return null
        val nodes = mutableListOf(cur)
        while (prev[cur] != null) { cur = prev[cur]!!; nodes += cur }
        nodes.reverse()

        // 把连续同线同方向的节点合并成一段
        val legs = mutableListOf<Leg>()
        var start = nodes.first()
        for (k in 1 until nodes.size) {
            val a = nodes[k - 1]; val b = nodes[k]
            if (b.line != a.line || b.forward != a.forward) {
                if (a.station != start.station) legs += Leg(tt.lineById.getValue(a.line), a.forward, start.station, a.station)
                start = b
            }
        }
        val last = nodes.last()
        if (last.station != start.station) legs += Leg(tt.lineById.getValue(last.line), last.forward, start.station, last.station)
        return legs.ifEmpty { null }
    }

    private fun edges(u: Node, now: Double, day: DayType): List<Pair<Node, Double>> {
        val out = mutableListOf<Pair<Node, Double>>()
        val line = tt.lineById.getValue(u.line)
        val ids = line.stationIds
        val i = ids.indexOf(u.station)
        val j = if (u.forward) i + 1 else i - 1
        val next = when {
            j in ids.indices -> ids[j]
            line.loop -> ids[(j + ids.size) % ids.size]
            else -> null
        }
        if (next != null) {
            val s = Travel.seconds(line, u.forward, u.station, next) ?: 120
            out += Node(next, u.line, u.forward) to s / 60.0
        }
        // 换乘（包括同站换另一条线或另一方向）
        for (other in tt.linesAt(u.station)) if (other.id != u.line) for (d in other.directions) {
            val walk = tt.transferWalkSeconds(u.station, u.line, other.id) / 60.0
            out += Node(u.station, other.id, d.forward) to walk + halfHeadway(other, d.forward, now, day) + TRANSFER_PENALTY
        }
        return out
    }

    private fun halfHeadway(line: Line, forward: Boolean, now: Double, day: DayType): Double {
        val d = line.direction(forward) ?: return 3.0
        return ScheduleEngine.headwayAt(d.headways[day], now) / 2
    }

    companion object { const val TRANSFER_PENALTY = 3.0 }
}
