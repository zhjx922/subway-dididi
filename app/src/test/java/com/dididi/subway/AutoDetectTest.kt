package com.dididi.subway

import com.dididi.subway.data.CommuteRoute
import com.dididi.subway.data.DayType
import com.dididi.subway.data.Timetable
import com.dididi.subway.domain.eta.ScheduleEngine
import com.dididi.subway.domain.route.RoutePlanner
import com.dididi.subway.trip.*
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.time.LocalDate

class AutoDetectTest {
    private val tt: Timetable = Json { ignoreUnknownKeys = true }.decodeFromString(File("src/main/assets/timetable_v1.json").readText())
    private val engine = ScheduleEngine(tt)
    private val planner = RoutePlanner(tt, engine)
    private val route = CommuteRoute(id = 1, name = "上班", fromStation = "shangdi", toStation = "suzhoujie")
    private val day = DayType.WEEKDAY
    private val nowMs = 1_000_000_000L

    private fun fixAt(id: String, ageMs: Long = 0, acc: Float = 80f) =
        tt.stationById.getValue(id).let { Fix(it.lat, it.lng, acc, nowMs - ageMs) }

    /** 13 号线往西直门方向，某班车从 station 开出的时刻（10 点后第一班）。 */
    private fun departureAt(station: String): Double {
        val l = tt.lineById.getValue("13"); val d = l.direction(false)!!
        return engine.nextDepartures(station, l, d, 600.0, day, 1).first().minutes
    }

    private fun detect(fix: Fix, now: Double, prev: Fix? = null, trip: Trip? = null) =
        AutoDetect.detect(listOf(route), trip, fix, prev, nowMs, now, day, tt, planner, engine)

    @Test fun boardedAtIntermediateStation() {
        val t = departureAt("wudaokou") + 1   // 车开出五道口 1 分钟
        val d = detect(fixAt("wudaokou"), t) as Detection.Boarded
        assertEquals("wudaokou", d.stationId)
        assertEquals(t - 1, d.departMinutes, 0.01)   // 匹配到刚开出的那班车
    }

    @Test fun boardedAtTransferStation() {
        val t = departureAt("zhichunlu") + 0.5
        assertEquals("zhichunlu", (detect(fixAt("zhichunlu"), t) as Detection.Boarded).stationId)
    }

    @Test fun originAndDestinationNeverTrigger() {
        assertNull(detect(fixAt("shangdi"), departureAt("shangdi") + 0.5))
        assertNull(detect(fixAt("suzhoujie"), 600.0))
    }

    @Test fun noTrainPassingMeansNoDetection() {
        // 五道口刚开出一班后 3.5 分钟以上、下一班 1 分钟以外：找一个这样的时刻
        val l = tt.lineById.getValue("13"); val d = l.direction(false)!!
        val deps = engine.nextDepartures("wudaokou", l, d, 600.0, day, 10).map { it.minutes }
        val gap = deps.zipWithNext().firstOrNull { (a, b) -> b - a > 4.6 }
        if (gap != null) assertNull(detect(fixAt("wudaokou"), gap.first + 3.5))
        // 深夜停运
        assertNull(detect(fixAt("wudaokou"), 2 * 60.0 + 1440))
    }

    @Test fun staleOrInaccurateOrFarFixIgnored() {
        val t = departureAt("wudaokou") + 1
        assertNull(detect(fixAt("wudaokou", ageMs = 4 * 60_000), t))
        assertNull(detect(fixAt("wudaokou", acc = 800f), t))
        val s = tt.stationById.getValue("wudaokou")
        assertNull(detect(Fix(s.lat + 0.01, s.lng, 80f, nowMs), t))   // 约 1.1 公里外
    }

    @Test fun stationaryTwoFixesNotMoving() {
        val t = departureAt("wudaokou") + 1
        val prev = fixAt("wudaokou").copy(timeMs = nowMs - 60_000)
        assertNull(detect(fixAt("wudaokou"), t, prev))
        val moved = fixAt("shangdi").copy(timeMs = nowMs - 60_000)
        assertNotNull(detect(fixAt("wudaokou"), t, moved))
    }

    @Test fun waitingTripAdvancesWhenAtLaterStation() {
        val plan = planner.plan("shangdi", "suzhoujie", 600.0, day)!!
        val trip = Trip(LocalDate.now(), plan.legs)
        val now = plan.legs[0].departMinutes - 1   // 行程以为还在等车
        val d = detect(fixAt("wudaokou"), now, trip = trip)
        assertEquals(0, (d as Detection.Advance).legIndex)
        assertNull(detect(fixAt("shangdi"), now, trip = trip))
    }

    @Test fun pathStationsOnLoop() {
        val l10 = tt.lineById.getValue("10")
        assertEquals(listOf("niwa", "xiju", "liuliqiao"), AutoDetect.pathStations(l10, true, "niwa", "liuliqiao"))
    }
}
