package com.dididi.subway.trip

import android.content.Context
import com.dididi.subway.app
import com.dididi.subway.data.Line
import com.dididi.subway.domain.eta.TripEstimator
import com.dididi.subway.domain.eta.Travel
import com.dididi.subway.domain.route.Leg
import java.time.LocalDateTime

/** 开始/改写行程的统一入口。 */
object TripStarter {

    /** 首页卡片：在 station 等 line 的某方向。没有目的地时先坐到该方向终点，之后可在行程页设置目的地。 */
    fun waitAt(ctx: Context, line: Line, forward: Boolean, station: String, boarded: Boolean = false): Boolean {
        val a = ctx.app
        val st = a.clock.serviceTime(LocalDateTime.now())
        val dir = line.direction(forward) ?: return false
        // 下一班如果是区间车，就坐到它的实际终点；之后可在行程页改目的地
        val next = a.engine.nextDepartures(station, line, dir, st.minutes, a.clock.dayType(st.date), 1, date = st.date).firstOrNull()
        val to = next?.shortTurnTo ?: defaultTerminal(line, forward, station) ?: return false
        return start(ctx, listOf(Leg(line, forward, station, to)), boarded)
    }

    /** walkMinutes：还要走多久才到起点站，从那之后的车开始找。 */
    fun start(ctx: Context, legs: List<Leg>, boardedNow: Boolean = false, walkMinutes: Int = 0): Boolean {
        val a = ctx.app
        val st = a.clock.serviceTime(LocalDateTime.now())
        val plan = a.planner.schedule(legs, st.minutes + walkMinutes, a.clock.dayType(st.date), st.date) ?: return false
        var trip = Trip(st.date, plan.legs, day = a.clock.dayType(st.date), city = a.cityId)
        if (boardedNow) trip = TripLogic.boardNow(trip, 0, st.minutes)
        a.trips.set(trip)
        TripService.start(ctx)
        return true
    }

    /** 已在 atMinutes 从 from 开出的那班车上：按该车次规划并标记为已上车（不改发车时间）。 */
    fun startOnTrain(ctx: Context, from: String, to: String, atMinutes: Double): Boolean {
        val a = ctx.app
        val st = a.clock.serviceTime(LocalDateTime.now())
        val day = a.clock.dayType(st.date)
        val plan = a.planner.plan(from, to, atMinutes - 0.6, day, st.date) ?: return false
        a.trips.set(Trip(st.date, plan.legs, boarded = setOf(0), day = day, city = a.cityId))
        TripService.start(ctx)
        return true
    }

    /** 按已推算好的方案开始（置顶卡片上显示的那班），不再从现在重新找车。 */
    fun startPlanned(ctx: Context, plan: com.dididi.subway.domain.route.RoutePlan, city: String): Boolean {
        val a = ctx.app
        val st = a.clock.serviceTime(LocalDateTime.now())
        a.trips.set(Trip(st.date, plan.legs, day = a.clock.dayType(st.date), city = city))
        TripService.start(ctx)
        return true
    }

    /** 从起点规划到终点并开始。 */
    fun startRoute(ctx: Context, from: String, to: String, boardedNow: Boolean = false, walkMinutes: Int = 0): Boolean {
        val a = ctx.app
        val st = a.clock.serviceTime(LocalDateTime.now())
        val plan = a.planner.plan(from, to, st.minutes + walkMinutes, a.clock.dayType(st.date), st.date) ?: return false
        return start(ctx, plan.legs.map { it.copy() }, boardedNow, walkMinutes)
    }

    /** 没挤上 / 等下一班：当前段及之后改坐下一班车。没有可改的段或已无后续班次时返回 false。 */
    fun nextTrain(ctx: Context): Boolean {
        val a = ctx.app
        val trip = a.trips.trip.value ?: return false
        val now = a.clock.serviceTime(LocalDateTime.now()).minutes
        val idx = TripLogic.missableLeg(trip, TripLogic.phase(trip, now)) ?: return false
        val next = TripLogic.nextTrain(trip, idx, now, a.planner(trip.city), a.engine(trip.city)) ?: return false
        a.trips.set(next)
        return true
    }

    /**
     * 行程中改目的地。
     * 等车时：从当前上车站重新规划。
     * 已在车上：必须先沿当前线路方向坐下去，再在沿途某站下车（直达或换乘），取最早到达的方案。
     */
    fun changeDestination(ctx: Context, to: String): Boolean {
        val a = ctx.app
        val trip = a.trips.trip.value ?: return false
        val st = a.clock.serviceTime(LocalDateTime.now())
        val day = a.clock.dayType(trip.date)
        val planner = a.planner(trip.city)
        val phase = TripLogic.phase(trip, st.minutes)
        val idx = when (phase) { is TripPhase.Waiting -> phase.legIndex; is TripPhase.Riding -> phase.legIndex; else -> return false }
        val cur = trip.legs[idx]
        val onBoard = phase is TripPhase.Riding

        val newLegs: List<Leg> = if (!onBoard) {
            planner.plan(cur.fromStation, to, st.minutes, day, trip.date)?.legs ?: return false
        } else {
            val path = Travel.path(cur.line, cur.forward, cur.fromStation,
                defaultTerminal(cur.line, cur.forward, cur.fromStation) ?: return false) ?: return false
            val stops = TripEstimator.stops(cur.line, cur.forward, cur.fromStation, path.last(), cur.departMinutes, day, cur.trainCode)
            var best: Pair<Double, List<Leg>>? = null
            for (s in stops.drop(1)) {
                if (s.minutes < st.minutes) continue          // 已经过了的站不能下车
                val ride = cur.copy(toStation = s.stationId, arriveMinutes = s.minutes)
                val cand = if (s.stationId == to) listOf(ride) else {
                    if (a.timetable(trip.city).linesAt(s.stationId).size < 2) continue   // 只在换乘站下车
                    val rest = planner.plan(s.stationId, to, s.minutes, day, trip.date) ?: continue
                    if (rest.legs.first().line.id == cur.line.id) continue
                    listOf(ride) + rest.legs
                }
                val arrive = cand.last().arriveMinutes
                if (best == null || arrive < best.first) best = arrive to cand
            }
            best?.second ?: return false
        }
        val t = trip.copy(legs = trip.legs.take(idx) + newLegs, boarded = trip.boarded.filter { it <= idx }.toSet())
        a.trips.set(t)
        return true
    }

    fun defaultTerminal(line: Line, forward: Boolean, station: String): String? {
        val ids = line.stationIds
        val i = ids.indexOf(station).takeIf { it >= 0 } ?: return null
        return if (line.loop) ids[if (forward) (i - 1 + ids.size) % ids.size else (i + 1) % ids.size]
        else if (forward) ids.last().takeIf { it != station } else ids.first().takeIf { it != station }
    }
}
