package com.dididi.subway

import com.dididi.subway.data.DayType
import com.dididi.subway.data.Timetable
import com.dididi.subway.domain.eta.ScheduleEngine
import com.dididi.subway.domain.eta.ServiceClock
import com.dididi.subway.domain.eta.Travel
import com.dididi.subway.domain.route.RoutePlanner
import com.dididi.subway.trip.Trip
import com.dididi.subway.trip.TripLogic
import com.dididi.subway.trip.TripPhase
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime

class EngineTest {
    private val tt: Timetable = Json { ignoreUnknownKeys = true }
        .decodeFromString(File("src/main/assets/timetable_v1.json").readText())
    private val engine = ScheduleEngine(tt)
    private val planner = RoutePlanner(tt, engine)

    @Test fun datasetIsConsistent() {
        for (l in tt.lines) {
            l.stationIds.forEach { assertNotNull("${l.id} $it", tt.stationById[it]) }
            assertEquals(l.id, if (l.loop) l.stationIds.size else l.stationIds.size - 1, l.segmentSeconds.size)
        }
    }

    @Test fun beforeFirstTrainReturnsFirst() {
        val l = tt.lineById.getValue("13"); val d = l.directions.first()
        val s = l.stationIds[3]
        val (first, _) = engine.window(s, l, d, DayType.WEEKDAY)!!
        val deps = engine.nextDepartures(s, l, d, 200.0, DayType.WEEKDAY, 2)
        assertEquals(first.toDouble(), deps.first().minutes, 0.01)
        assertTrue(deps[1].minutes > deps[0].minutes)
    }

    @Test fun afterLastTrainEmpty() {
        val l = tt.lineById.getValue("16"); val d = l.directions.first()
        assertTrue(engine.nextDepartures(l.stationIds[2], l, d, 1500.0, DayType.WEEKDAY).isEmpty())
    }

    @Test fun lateNightBelongsToPreviousServiceDay() {
        val st = ServiceClock().serviceTime(LocalDateTime.of(2026, 12, 7, 0, 30))
        assertEquals(LocalDate.of(2026, 12, 6), st.date)
        assertEquals(1470.0, st.minutes, 0.01)
    }

    @Test fun loopWrapsAround() {
        val l = tt.lineById.getValue("10")
        val a = l.stationIds.last(); val b = l.stationIds.first()
        assertEquals(listOf(a, b), Travel.path(l, true, a, b))
        assertEquals(listOf(b, a), Travel.path(l, false, b, a))
    }

    @Test fun xierqiToSuzhoujieTransfers() {
        val p = planner.plan("xierqi", "suzhoujie", 8 * 60.0, DayType.WEEKDAY)!!
        assertTrue(p.legs.size >= 2)
        assertEquals("xierqi", p.legs.first().fromStation)
        assertEquals("suzhoujie", p.legs.last().toStation)
        p.legs.zipWithNext { x, y -> assertTrue(y.departMinutes >= x.arriveMinutes) }
    }

    @Test fun tripPhasesAndBoarding() {
        val p = planner.plan("xierqi", "zhichunlu", 8 * 60.0, DayType.WEEKDAY)!!
        var trip = Trip(LocalDate.now(), planner.schedule(p.legs, 8 * 60.0 - 0.05, DayType.WEEKDAY)!!.legs)
        assertTrue(TripLogic.phase(trip, 8 * 60.0 - 0.1) is TripPhase.Waiting)
        trip = TripLogic.boardNow(trip, 0, 8 * 60.0)
        assertTrue(TripLogic.phase(trip, 8 * 60.0 + 0.5) is TripPhase.Riding)
        assertTrue(TripLogic.phase(trip, 24 * 60.0) is TripPhase.Arrived)
    }

    @Test fun officialListUsedVerbatim() {
        val l = tt.lineById.getValue("16")
        for (d in l.directions) for (day in DayType.values()) {
            val (sid, list) = d.departures!![day].entries.first()
            val deps = engine.nextDepartures(sid, l, d, list[3] - 0.6, day, 2)
            assertEquals(list[3].toDouble(), deps[0].minutes, 0.001)
            assertTrue(deps[0].official)
        }
    }

    @Test fun tripEtasSnapToOfficialTrain() {
        val l = tt.lineById.getValue("18"); val d = l.direction(true)!!
        val from = l.stationIds[0]; val to = l.stationIds.last()
        val dep = d.departures!!.weekday.getValue(from)[20].toDouble()
        val stops = com.dididi.subway.domain.eta.TripEstimator.stops(l, true, from, to, dep, DayType.WEEKDAY)
        for (s in stops.drop(1)) {
            val list = d.departures!!.weekday[s.stationId] ?: continue
            assertTrue("${s.stationId} ${s.minutes}", list.any { it.toDouble() == s.minutes })
        }
    }

    @Test fun shortTurnShownAndSkippedWhenItCannotReach() {
        val l = tt.lineById.getValue("13"); val d = l.direction(true)!!
        // 上地 往东直门 工作日 23:04 是开到霍营的区间车（官方时刻表画圈）
        val any = engine.nextDepartures("shangdi", l, d, 23 * 60 + 3.9, DayType.WEEKDAY, 1).first()
        assertEquals(23 * 60 + 4.0, any.minutes, 0.001)
        assertEquals("huoying", any.shortTurnTo)
        // 去回龙观可以坐区间车；去望京西不行
        assertEquals(23 * 60 + 4.0, engine.nextDepartures("shangdi", l, d, 23 * 60 + 3.9, DayType.WEEKDAY, 1, mustReach = "huilongguan").first().minutes, 0.001)
        val far = engine.nextDepartures("shangdi", l, d, 23 * 60 + 3.9, DayType.WEEKDAY, 1, mustReach = "wangjingxi")
        assertTrue(far.isEmpty() || far.first().shortTurnTo == null)
    }

    @Test fun nextStationAlongDirection() {
        val l13 = tt.lineById.getValue("13")
        assertEquals("qinghezhan", l13.nextStation("shangdi", true))
        assertEquals("wudaokou", l13.nextStation("shangdi", false))
        assertNull(l13.nextStation("dongzhimen", true))
        assertNull(l13.nextStation("xizhimen", false))
        val l10 = tt.lineById.getValue("10")
        assertEquals("xiju", l10.nextStation("niwa", true))
        assertEquals("niwa", l10.nextStation("xiju", false))
    }
}
