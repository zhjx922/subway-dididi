package com.dididi.subway

import com.dididi.subway.data.DayType
import com.dididi.subway.data.Timetable
import com.dididi.subway.domain.eta.ScheduleEngine
import com.dididi.subway.domain.route.RoutePlanner
import com.dididi.subway.trip.Trip
import com.dididi.subway.trip.TripLogic
import com.dididi.subway.trip.TripPhase
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.time.LocalDate

/** 没挤上 / 等下一班。 */
class NextTrainTest {
    private val tt: Timetable = Json { ignoreUnknownKeys = true }
        .decodeFromString(File("src/main/assets/timetable_v1.json").readText())
    private val engine = ScheduleEngine(tt)
    private val planner = RoutePlanner(tt, engine)
    private val date = LocalDate.of(2026, 12, 9)

    /** 西二旗 → 苏州街：13 号线到知春路换 10 号线，两段。 */
    private fun trip(at: Double): Trip {
        val p = planner.plan("xierqi", "suzhoujie", at, DayType.WEEKDAY, date)!!
        assertEquals(2, p.legs.size)
        return Trip(date, p.legs)
    }

    @Test fun waitingSkipsTheTrainNotYetArrived() {
        val t = trip(8 * 60.0)
        val dep = t.legs[0].departMinutes
        val now = dep - 1
        assertEquals(0, TripLogic.missableLeg(t, TripLogic.phase(t, now)))
        val n = TripLogic.nextTrain(t, 0, now, planner, engine)!!
        assertTrue(n.legs[0].departMinutes > dep)
        assertEquals(t.legs.size, n.legs.size)
        assertEquals(t.destination, n.destination)
        // 换乘段整体顺延
        assertTrue(n.legs.last().arriveMinutes >= t.legs.last().arriveMinutes)
        n.legs.zipWithNext { x, y -> assertTrue(y.departMinutes >= x.arriveMinutes) }
        assertTrue(TripLogic.phase(n, now) is TripPhase.Waiting)
    }

    @Test fun departedButNotBoardedCanTakeNextTrain() {
        val t = trip(8 * 60.0)
        val now = t.legs[0].departMinutes + 0.5          // 车开了，没点已上车
        val phase = TripLogic.phase(t, now)
        assertTrue(phase is TripPhase.Riding)
        assertEquals(0, TripLogic.missableLeg(t, phase))
        val n = TripLogic.nextTrain(t, 0, now, planner, engine)!!
        assertTrue(n.legs[0].departMinutes > now)
        assertTrue(TripLogic.phase(n, now) is TripPhase.Waiting)
    }

    @Test fun boardedLegIsNotMissable() {
        val t0 = trip(8 * 60.0)
        val t = TripLogic.boardNow(t0, 0, t0.legs[0].departMinutes)
        val now = t.legs[0].departMinutes + 0.5
        assertNull(TripLogic.missableLeg(t, TripLogic.phase(t, now)))
    }

    @Test fun missedTransferKeepsFirstLeg() {
        val t0 = trip(8 * 60.0)
        val t = TripLogic.boardNow(t0, 0, t0.legs[0].departMinutes)
        val now = t.legs[1].departMinutes + 0.2          // 换乘那班开走了
        val phase = TripLogic.phase(t, now)
        assertEquals(1, TripLogic.missableLeg(t, phase))
        val n = TripLogic.nextTrain(t, 1, now, planner, engine)!!
        assertEquals(t.legs[0], n.legs[0])
        assertEquals(setOf(0), n.boarded)
        assertTrue(n.legs[1].departMinutes > now)
    }

    @Test fun noMoreTrainsReturnsNull() {
        val t = trip(8 * 60.0)
        assertNull(TripLogic.nextTrain(t, 0, 30 * 60.0, planner, engine))
    }

    @Test fun intervalLineShiftsByOneHeadway() {
        val sh: Timetable = Json { ignoreUnknownKeys = true }
            .decodeFromString(File("src/main/assets/timetable_shanghai.json").readText())
        val e = ScheduleEngine(sh); val pl = RoutePlanner(sh, e)
        val l1 = sh.lineById.getValue("1")
        val p = pl.plan("shanghai_south_railway_station", "peoples_square", 10 * 60.0, DayType.WEEKDAY, date)!!
        assertEquals("1", p.legs[0].line.id)
        assertTrue(p.legs[0].estimated)
        val t = Trip(date, p.legs, city = "shanghai")
        val dep = t.legs[0].departMinutes
        val h = e.intervalAt(t.legs[0].fromStation, l1, l1.direction(t.legs[0].forward)!!, dep, DayType.WEEKDAY, date)?.headway?.typical
            ?: ScheduleEngine.DEFAULT_HEADWAY
        val n = TripLogic.nextTrain(t, 0, dep - 1, pl, e)!!
        assertEquals(dep + h, n.legs[0].departMinutes, 0.01)
    }
}
