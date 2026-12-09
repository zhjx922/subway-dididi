package com.dididi.subway.trip

import com.dididi.subway.data.Timetable
import com.dididi.subway.domain.eta.StopEta
import com.dididi.subway.domain.eta.TripEstimator
import com.dididi.subway.domain.route.Leg
import java.time.LocalDate

/** 行程：一组已按时刻表推算好的乘车段，时间都用运营日分钟表示。 */
data class Trip(
    val date: LocalDate, val legs: List<Leg>, val boarded: Set<Int> = emptySet(),
    val day: com.dididi.subway.data.DayType = com.dididi.subway.data.DayType.WEEKDAY,
    /** 行程所属城市；切换城市不影响进行中的行程。 */
    val city: String = "beijing",
    /** 已经按定位自动校准过的车站，同一站不再重复校准。 */
    val calibrated: Set<String> = emptySet(),
) {
    val destination get() = legs.last().toStation
}

/** 行程当前所处的阶段，完全根据当前时刻推导出来。 */
sealed interface TripPhase {
    val targetMinutes: Double
    data class Waiting(val legIndex: Int, val leg: Leg, override val targetMinutes: Double) : TripPhase
    data class Riding(
        val legIndex: Int, val leg: Leg, val stops: List<StopEta>, val nextStop: StopEta?, val stopsLeft: Int,
        override val targetMinutes: Double,
    ) : TripPhase
    data class Arrived(override val targetMinutes: Double) : TripPhase
}

object TripLogic {

    fun phase(trip: Trip, now: Double): TripPhase {
        var lastArrive = trip.legs.last().arriveMinutes
        for ((i, leg) in trip.legs.withIndex()) {
            if (now < leg.departMinutes && i !in trip.boarded) return TripPhase.Waiting(i, leg, leg.departMinutes)
            val stops = TripEstimator.stops(leg.line, leg.forward, leg.fromStation, leg.toStation, leg.departMinutes, trip.day, leg.trainCode)
            val arrive = stops.lastOrNull()?.minutes ?: leg.arriveMinutes
            lastArrive = arrive
            if (now < arrive) {
                val next = stops.firstOrNull { it.minutes > now }
                val left = stops.count { it.minutes > now }
                return TripPhase.Riding(i, leg, stops, next, left, arrive)
            }
        }
        return TripPhase.Arrived(lastArrive)
    }

    /** "已上车"：把这一段的发车时间改成现在，后续各段整体顺延。 */
    fun boardNow(trip: Trip, legIndex: Int, now: Double): Trip {
        val leg = trip.legs[legIndex]
        val delta = now - leg.departMinutes
        val legs = trip.legs.mapIndexed { i, l ->
            if (i == legIndex) l.copy(departMinutes = now, arriveMinutes = l.arriveMinutes + delta)
            else if (i > legIndex && delta > 0) l.copy(departMinutes = l.departMinutes + delta, arriveMinutes = l.arriveMinutes + delta)
            else l
        }
        return trip.copy(legs = legs, boarded = trip.boarded + legIndex)
    }

    /** "到站确认"：用户确认车已到 stationId，按实际时间修正这一段及之后。 */
    fun confirmStop(trip: Trip, legIndex: Int, stationId: String, now: Double): Trip {
        val leg = trip.legs[legIndex]
        val stops = TripEstimator.stops(leg.line, leg.forward, leg.fromStation, leg.toStation, leg.departMinutes, trip.day, leg.trainCode)
        val eta = stops.firstOrNull { it.stationId == stationId }?.minutes ?: return trip
        val delta = now - eta
        val legs = trip.legs.mapIndexed { i, l ->
            when {
                i == legIndex -> l.copy(arriveMinutes = l.arriveMinutes + delta, departMinutes = l.departMinutes + delta)
                i > legIndex && delta > 0 -> l.copy(departMinutes = l.departMinutes + delta, arriveMinutes = l.arriveMinutes + delta)
                else -> l
            }
        }
        return trip.copy(legs = legs)
    }

    fun describe(tt: Timetable, p: TripPhase, trip: Trip): Pair<String, String> {
        fun n(id: String) = tt.stationById[id]?.name ?: id
        return when (p) {
            is TripPhase.Waiting -> {
                val title = if (p.legIndex == 0) "${p.leg.line.name} 即将进站" else "换乘 ${p.leg.line.name}"
                title to "${n(p.leg.fromStation)} · ${p.leg.line.direction(p.leg.forward)?.name ?: ""}"
            }
            is TripPhase.Riding -> {
                val last = p.legIndex == trip.legs.lastIndex
                val action = if (last) "到达 ${n(p.leg.toStation)}" else "在 ${n(p.leg.toStation)} 下车换乘 ${trip.legs[p.legIndex + 1].line.name}"
                action to "下一站 ${p.nextStop?.let { n(it.stationId) } ?: "-"} · 还有 ${p.stopsLeft} 站"
            }
            is TripPhase.Arrived -> "已到达 ${n(trip.destination)}" to "行程结束"
        }
    }
}
