package com.dididi.subway

import com.dididi.subway.data.DayType
import com.dididi.subway.data.Timetable
import com.dididi.subway.domain.commute.CatchAdvice
import com.dididi.subway.domain.commute.Pace
import com.dididi.subway.domain.commute.Reach
import com.dididi.subway.domain.eta.ScheduleEngine
import com.dididi.subway.domain.route.RoutePlanner
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.time.LocalDate

class CatchAdviceTest {
    private val json = Json { ignoreUnknownKeys = true }
    private val tt: Timetable = json.decodeFromString(File("src/main/assets/timetable_v1.json").readText())
    private val planner = RoutePlanner(tt, ScheduleEngine(tt))
    private val wed = LocalDate.of(2026, 12, 9)
    private val day = DayType.WEEKDAY
    private fun advise(now: Double, reach: Reach?) = CatchAdvice.advise(planner, "xierqi", "suzhoujie", now, day, wed, reach)!!

    /** 平峰时段：上一班刚开走的时刻 now，以及接下来的那班 dep。 */
    private fun gap(): Pair<Double, Double> {
        val prev = planner.plan("xierqi", "suzhoujie", 14 * 60.0, day, wed)!!.departMinutes
        val now = prev + 0.6
        val dep = planner.plan("xierqi", "suzhoujie", now, day, wed)!!.departMinutes
        assertTrue("平峰间隔应不少于 3 分钟", dep - now >= 3)
        return now to dep
    }

    @Test fun reachEstimates() {
        val inStation = Reach.fromDistance(100f)
        assertEquals(1.0, inStation.walk, 0.001); assertEquals(1.0, inStation.run, 0.001)
        val r = Reach.fromDistance(500f)                 // 650 米实际路程
        assertEquals(650 / 80.0 + 1, r.walk, 0.001)
        assertEquals(650 / 160.0 + 1, r.run, 0.001)
        // 定位可靠用距离；太远或没定位用路线步行时间；都没有为 null
        assertEquals(r, CatchAdvice.reach(500f, 8))
        assertEquals(8.0, CatchAdvice.reach(null, 8)!!.walk, 0.001)
        assertEquals(8.0, CatchAdvice.reach(3000f, 8)!!.walk, 0.001)
        assertNull(CatchAdvice.reach(3000f, 0))
        assertNull(CatchAdvice.reach(null, 0))
    }

    @Test fun paceThresholds() {
        val r = Reach.fromDistance(500f)                 // 步行约 9.1 分，跑约 5.1 分
        assertEquals(Pace.RELAXED, CatchAdvice.pace(12.0, r))
        assertEquals(Pace.BRISK, CatchAdvice.pace(10.0, r))
        assertEquals(Pace.RUN, CatchAdvice.pace(6.0, r))
    }

    @Test fun inStationTakesSoonestTrain() {
        val (now, dep) = gap()
        val a = advise(now, Reach.fromDistance(0f))
        assertEquals(dep, a.catchable.departMinutes, 0.001)
        assertNull(a.missed)
        assertEquals(Pace.RELAXED, a.pace)
        assertTrue(a.next!!.departMinutes > dep)
        // 越来越近发车，节奏随倒计时变化
        assertEquals(Pace.BRISK, a.paceAt(dep - 1.5))
    }

    @Test fun farAwayNeverSuggestsALongSprint() {
        val (now, dep) = gap()
        val reach = Reach.fromDistance(1500f)            // 步行约 25 分钟，跑约 13 分钟
        val a = advise(now, reach)
        assertEquals(dep, a.missed!!.departMinutes, 0.001)
        // 跑 13 分钟能赶上的车不建议；最多只比步行快 MAX_RUN_GAIN 分钟
        assertTrue(a.catchable.departMinutes >= now + reach.walk - CatchAdvice.MAX_RUN_GAIN - 0.5)
        assertTrue(a.next!!.departMinutes > a.catchable.departMinutes)
    }

    @Test fun shortSprintCatchesEarlierTrain() {
        val (now, dep) = gap()
        val c = dep - now
        // 步行比倒计时多 2 分钟、跑步来得及：建议跑，下一行是走过去能坐的那班
        val sprint = advise(now, Reach(walk = c + 2, run = c - 1))
        assertEquals(dep, sprint.catchable.departMinutes, 0.001)
        assertEquals(Pace.RUN, sprint.pace)
        assertTrue(sprint.nextByWalking)
        assertTrue(sprint.next!!.departMinutes > dep)
        assertNull(sprint.missed)
        // 要比步行快 4 分钟才赶得上：不建议跑，主显示走过去能坐的那班
        val tooFar = advise(now, Reach(walk = c + 4, run = c - 1))
        assertTrue(tooFar.catchable.departMinutes > dep)
        assertEquals(dep, tooFar.missed!!.departMinutes, 0.001)
        assertFalse(tooFar.nextByWalking)
    }

    @Test fun sprintSkipsTrainNeedingTooMuchSpeedButTakesTheOneAfter() {
        val (now, dep) = gap()
        val dep2 = planner.plan("xierqi", "suzhoujie", dep + 0.6, day, wed)!!.departMinutes
        // dep 要比步行快好几分钟才赶得上；dep2 只要快 2 分钟——应该建议跑着赶 dep2
        val a = advise(now, Reach(walk = dep2 - now + 2, run = dep - now - 1))
        assertEquals(dep2, a.catchable.departMinutes, 0.001)
        assertEquals(Pace.RUN, a.pace)
        assertTrue(a.nextByWalking)
        assertEquals(dep, a.missed!!.departMinutes, 0.001)
    }

    @Test fun noReachMeansNoPace() {
        val (now, dep) = gap()
        val a = advise(now, null)
        assertEquals(dep, a.catchable.departMinutes, 0.001)
        assertNull(a.pace); assertNull(a.paceAt(dep - 1)); assertNull(a.missed)
    }

    @Test fun intervalLineHasNoPace() {
        val sh: Timetable = json.decodeFromString(File("src/main/assets/timetable_shanghai.json").readText())
        val pl = RoutePlanner(sh, ScheduleEngine(sh))
        val a = CatchAdvice.advise(pl, "shanghai_south_railway_station", "peoples_square", 10 * 60.0, day, wed, Reach.fromDistance(500f))!!
        assertTrue(a.catchable.estimated)
        assertNull(a.pace); assertNull(a.next); assertNull(a.missed)
    }
}
