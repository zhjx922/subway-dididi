package com.dididi.subway.trip

import com.dididi.subway.data.CommuteRoute
import com.dididi.subway.data.DayType
import com.dididi.subway.data.Line
import com.dididi.subway.data.Timetable
import com.dididi.subway.domain.eta.ScheduleEngine
import com.dididi.subway.domain.route.RoutePlanner
import kotlin.math.*

/** 一次定位。speed 单位 m/s，没有则为 null。 */
data class Fix(val lat: Double, val lng: Double, val accuracy: Float, val timeMs: Long, val speed: Float? = null)

sealed interface Detection {
    /** 已在日常路线的车上，车已开出 stationId（或正经过）。 */
    data class Boarded(val route: CommuteRoute, val stationId: String, val lineId: String, val departMinutes: Double) : Detection
    /** 行程还在等车，但人已经到了后面的站：这一段改为已上车。 */
    data class Advance(val legIndex: Int, val stationId: String) : Detection
}

/**
 * 实验功能：打开 App 时识别"已经开车"。纯函数，宁可不识别也不误判：
 * 定位新且准 + 在生效路线的沿途站（不含起终点）+ 时刻表上此刻正有车经过 + （有两次定位时）确实在移动。
 */
object AutoDetect {
    const val MAX_AGE_MS = 3 * 60_000L
    const val MAX_ACCURACY = 500f
    const val MIN_RADIUS = 300f
    const val MOVE_METERS = 200f
    const val MOVE_SPEED = 5f
    const val MIN_GAP_MS = 20_000L

    fun detect(
        routes: List<CommuteRoute>, trip: Trip?, fix: Fix, prev: Fix?, nowMs: Long, nowMin: Double, day: DayType,
        tt: Timetable, planner: RoutePlanner, engine: ScheduleEngine,
    ): Detection? {
        if (nowMs - fix.timeMs > MAX_AGE_MS || fix.accuracy > MAX_ACCURACY) return null
        val radius = max(MIN_RADIUS, fix.accuracy)

        if (trip != null) {
            // 只处理日常路线发起的行程，且只在等车阶段
            if (routes.none { it.toStation == trip.destination }) return null
            val phase = TripLogic.phase(trip, nowMin) as? TripPhase.Waiting ?: return null
            val leg = phase.leg
            val path = pathStations(leg.line, leg.forward, leg.fromStation, leg.toStation).drop(1)
            val hit = path.map { it to dist(fix, tt, it) }.filter { it.second <= radius }.minByOrNull { it.second } ?: return null
            if (dist(fix, tt, leg.fromStation) <= radius) return null
            return Detection.Advance(phase.legIndex, hit.first)
        }

        if (!moving(fix, prev)) return null
        data class Cand(val route: CommuteRoute, val station: String, val line: Line, val forward: Boolean, val d: Float)
        val cands = routes.flatMap { r ->
            val plan = planner.plan(r.fromStation, r.toStation, nowMin, day) ?: return@flatMap emptyList()
            plan.legs.flatMap { leg ->
                pathStations(leg.line, leg.forward, leg.fromStation, leg.toStation)
                    .filter { it != r.fromStation && it != r.toStation }
                    .map { Cand(r, it, leg.line, leg.forward, dist(fix, tt, it)) }
            }
        }.filter { it.d <= radius }
        // 换乘站同时属于前后两段：任一段时刻表吻合即可
        val ok = cands.mapNotNull { c -> trainPassing(engine, c.line, c.forward, c.station, nowMin, day)?.let { c to it } }
        val (best, dep) = ok.minByOrNull { it.first.d } ?: return null
        return Detection.Boarded(best.route, best.station, best.line.id, dep)
    }

    /** 时刻表吻合：过去 3 分钟内有车从该站开出，或 1 分钟内到站。返回最可能坐上的那班车的发车时刻。 */
    fun trainPassing(engine: ScheduleEngine, line: Line, forward: Boolean, station: String, now: Double, day: DayType): Double? {
        // 只有官方间隔的线路没有具体班次，无法做时刻表吻合
        if (line.mode == com.dididi.subway.data.LineMode.INTERVAL) return null
        val dir = line.direction(forward) ?: return null
        val m = engine.nextDepartures(station, line, dir, now - 3, day, 4).map { it.minutes }.filter { it in (now - 3)..(now + 1) }
        return m.lastOrNull { it <= now } ?: m.firstOrNull()
    }

    /** 只有一次定位时不判断移动；有两次且间隔足够时，要求位移或速度达标。 */
    fun moving(fix: Fix, prev: Fix?): Boolean {
        if (fix.speed != null && fix.speed > MOVE_SPEED) return true
        if (prev == null || fix.timeMs - prev.timeMs < MIN_GAP_MS) return true
        return haversine(fix.lat, fix.lng, prev.lat, prev.lng) > MOVE_METERS
    }

    /** 线路上 from → to（含两端）的车站，环线按方向绕行。 */
    fun pathStations(line: Line, forward: Boolean, from: String, to: String): List<String> {
        val ids = line.stationIds
        var i = ids.indexOf(from).takeIf { it >= 0 } ?: return emptyList()
        val out = mutableListOf(from)
        repeat(ids.size) {
            i = if (forward) i + 1 else i - 1
            if (line.loop) i = (i + ids.size) % ids.size else if (i !in ids.indices) return out
            out += ids[i]
            if (ids[i] == to) return out
        }
        return out
    }

    private fun dist(f: Fix, tt: Timetable, id: String): Float =
        tt.stationById[id]?.let { haversine(f.lat, f.lng, it.lat, it.lng) } ?: Float.MAX_VALUE

    fun haversine(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Float {
        val r = 6371000.0
        val dLat = Math.toRadians(lat2 - lat1); val dLng = Math.toRadians(lng2 - lng1)
        val a = sin(dLat / 2).pow(2) + cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLng / 2).pow(2)
        return (2 * r * asin(sqrt(a))).toFloat()
    }
}
