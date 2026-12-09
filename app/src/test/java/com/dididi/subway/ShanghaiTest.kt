package com.dididi.subway

import com.dididi.subway.data.DayType
import com.dididi.subway.data.LineMode
import com.dididi.subway.data.Timetable
import com.dididi.subway.domain.eta.IntervalInfo
import com.dididi.subway.domain.eta.ScheduleEngine
import com.dididi.subway.domain.eta.TripEstimator
import com.dididi.subway.domain.route.RoutePlanner
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.time.LocalDate

class ShanghaiTest {
    private val json = Json { ignoreUnknownKeys = true }
    private val tt: Timetable = json.decodeFromString(File("src/main/assets/timetable_shanghai.json").readText())
    private val bj: Timetable = json.decodeFromString(File("src/main/assets/timetable_v1.json").readText())
    private val engine = ScheduleEngine(tt)
    private val planner = RoutePlanner(tt, engine)
    private val tue = LocalDate.of(2026, 12, 8)
    private val fri = LocalDate.of(2026, 12, 11)

    @Test fun datasetLoads() {
        assertEquals("shanghai", tt.city.id)
        assertEquals("beijing", bj.city.id)   // 旧数据没有 city 字段，默认北京
        assertEquals(LineMode.SCHEDULE, bj.lines.first().mode)
        assertEquals(listOf("jinshan", "1", "2"), tt.lines.map { it.id })
        assertEquals(LineMode.TRAINS, tt.lineById.getValue("jinshan").mode)
        assertEquals(LineMode.INTERVAL, tt.lineById.getValue("1").mode)
        for (l in tt.lines) {
            l.stationIds.forEach { assertNotNull("${l.id} $it", tt.stationById[it]) }
            assertEquals(l.id, l.stationIds.size - 1, l.segmentSeconds.size)
            assertTrue(l.id, l.segmentSeconds.all { it > 0 })
            for (d in l.directions) for (day in DayType.entries) for (s in l.stationIds) {
                if (s == d.terminalId) continue
                assertNotNull("${d.id} $s $day", engine.window(s, l, d, day))
            }
        }
        // 换乘站同一个 id
        assertTrue("shanghai_south_railway_station" in tt.lineById.getValue("1").stationIds)
        assertTrue("shanghai_south_railway_station" in tt.lineById.getValue("jinshan").stationIds)
        assertTrue("peoples_square" in tt.lineById.getValue("2").stationIds)
    }

    @Test fun jinshanweiToCenturyPark() {
        val plan = planner.plan("jinshanwei", "century_park", 7 * 60.0, DayType.WEEKDAY, tue)!!
        assertEquals(listOf("jinshan", "1", "2"), plan.legs.map { it.line.id })
        assertNotNull(plan.legs[0].trainCode)
        assertFalse(plan.legs[0].estimated)
        assertTrue(plan.legs[1].estimated && plan.legs[2].estimated)
        assertTrue(plan.arriveMinutes > plan.departMinutes)
    }

    @Test fun expressTrainsNotOfferedForSkippedStations() {
        val l = tt.lineById.getValue("jinshan"); val d = l.direction(false)!!   // 往上海南站
        val express = d.trains!!.weekday.first { "chunshen" !in it.times && "jinshanwei" in it.times }
        val dep = express.times.getValue("jinshanwei")
        val toChunshen = engine.nextDepartures("jinshanwei", l, d, dep - 0.1, DayType.WEEKDAY, 1, mustReach = "chunshen")
        assertNotEquals(dep.toDouble(), toChunshen.firstOrNull()?.minutes)
        val toSouth = engine.nextDepartures("jinshanwei", l, d, dep - 0.1, DayType.WEEKDAY, 1, mustReach = "shanghai_south_railway_station")
        assertEquals(express.code, toSouth.first().trainCode)
        // 车上推算只列这趟车停的站
        val stops = TripEstimator.stops(l, false, "jinshanwei", "shanghai_south_railway_station", dep.toDouble(), DayType.WEEKDAY, express.code)
        assertEquals(express.times.keys, stops.map { it.stationId }.toSet())
    }

    @Test fun fridayLastTrainExtended() {
        val l = tt.lineById.getValue("1"); val d = l.direction(true)!!
        val base = engine.window("xinzhuang", l, d, DayType.WEEKDAY, tue)!!.second
        val friday = engine.window("xinzhuang", l, d, DayType.WEEKDAY, fri)!!.second
        assertEquals(base + 88, friday)
        // 节前日期调整
        val nye = engine.window("xinzhuang", l, d, DayType.WEEKDAY, LocalDate.of(2026, 12, 31))!!.second
        assertEquals(base + 78, nye)
    }

    @Test fun intervalStates() {
        val l = tt.lineById.getValue("1"); val d = l.direction(true)!!
        val s = "peoples_square"
        val peak = engine.intervalAt(s, l, d, 10 * 60.0, DayType.WEEKDAY, tue)!!
        assertEquals(IntervalInfo.Status.RUNNING, peak.status)
        assertEquals("平均5分", peak.headway?.text)
        val other = engine.intervalAt(s, l, d, 20 * 60 + 30.0, DayType.WEEKDAY, tue)!!
        assertNull(other.headway?.minutes); assertNotNull(other.headway?.max)
        assertEquals(IntervalInfo.Status.BEFORE_FIRST, engine.intervalAt(s, l, d, 4 * 60.0, DayType.WEEKDAY, tue)!!.status)
        assertEquals(IntervalInfo.Status.ENDED, engine.intervalAt(s, l, d, 1440 + 100.0, DayType.WEEKDAY, tue)!!.status)
        // INTERVAL 线路运营中只给一个估算上车时刻
        val deps = engine.nextDepartures(s, l, d, 600.0, DayType.WEEKDAY, 2, date = tue)
        assertEquals(1, deps.size); assertTrue(deps[0].estimated)
        assertEquals(602.5, deps[0].minutes, 0.01)
    }

    @Test fun line2SegmentHeadway() {
        val l = tt.lineById.getValue("2"); val d = l.direction(true)!!
        // 早高峰：淞虹路～广兰路区段 平均2分30秒，两端区段 平均3分45秒
        assertEquals("平均2分30秒", engine.intervalAt("peoples_square", l, d, 8 * 60.0, DayType.WEEKDAY, tue)!!.headway?.text)
        assertEquals("平均3分45秒", engine.intervalAt("chuansha", l, d, 8 * 60.0, DayType.WEEKDAY, tue)?.headway?.text)
    }
}
