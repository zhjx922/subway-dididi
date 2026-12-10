package com.dididi.subway

import com.dididi.subway.data.AppSettings
import com.dididi.subway.data.CommuteRoute
import com.dididi.subway.data.DayType
import com.dididi.subway.data.Timetable
import com.dididi.subway.domain.commute.CommuteTimes
import com.dididi.subway.domain.eta.HolidayCalendar
import com.dididi.subway.domain.eta.ScheduleEngine
import com.dididi.subway.domain.eta.ServiceClock
import com.dididi.subway.domain.route.RoutePlanner
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime

class CommuteTimesTest {
    private val tt: Timetable = Json { ignoreUnknownKeys = true }
        .decodeFromString(File("src/main/assets/timetable_v1.json").readText())
    private val planner = RoutePlanner(tt, ScheduleEngine(tt))
    private val wed = LocalDate.of(2026, 12, 9)
    private val clock = ServiceClock()

    private fun route(kind: String, walk: Int = 8) = CommuteRoute(id = 1, name = "r", fromStation = "xierqi", toStation = "suzhoujie",
        kind = kind, walkMinutes = walk)

    @Test fun leaveOptionsCatchableAfterWalking() {
        val now = 8 * 60.0
        val opts = CommuteTimes.leaveOptions(planner, "xierqi", "suzhoujie", now, 8, DayType.WEEKDAY, wed)
        assertEquals(2, opts.size)
        assertTrue(opts[0].departMinutes >= now + 8)
        assertTrue(opts[1].departMinutes > opts[0].departMinutes)
        assertEquals("suzhoujie", opts[0].legs.last().toStation)
    }

    @Test fun lastPlanIsReallyTheLast() {
        val last = CommuteTimes.lastPlan(planner, "xierqi", "suzhoujie", 19 * 60.0, DayType.WEEKDAY, wed)!!
        assertTrue(last.departMinutes > 22 * 60)
        // 再晚一点就到不了了
        assertNull(planner.plan("xierqi", "suzhoujie", last.departMinutes + 0.6, DayType.WEEKDAY, wed))
        // 换乘衔接得上
        last.legs.zipWithNext { x, y -> assertTrue(y.departMinutes >= x.arriveMinutes) }
        // 末班已过则为 null
        assertNull(CommuteTimes.lastPlan(planner, "xierqi", "suzhoujie", last.departMinutes + 1, DayType.WEEKDAY, wed))
    }

    @Test fun leaveReminderAtWindowStartOnWorkdays() {
        val s = AppSettings(amFrom = 9 * 60, amTo = 10 * 60)
        val am = route(CommuteRoute.KIND_AM)
        // 周三 8:00 → 当天 9:00
        assertEquals(wed.atTime(9, 0), CommuteTimes.nextLeaveReminder(am, s, clock, wed.atTime(8, 0)))
        // 周五 9:30 已过 → 下周一
        val fri = LocalDate.of(2026, 12, 11)
        assertEquals(LocalDate.of(2026, 12, 14).atTime(9, 0), CommuteTimes.nextLeaveReminder(am, s, clock, fri.atTime(9, 30)))
        // 调休上班的周六也提醒
        val cal = ServiceClock(HolidayCalendar(emptySet(), setOf(LocalDate.of(2026, 12, 12))))
        assertEquals(LocalDate.of(2026, 12, 12).atTime(9, 0), CommuteTimes.nextLeaveReminder(am, s, cal, fri.atTime(9, 30)))
        // 没设步行时间、常用路线：不提醒
        assertNull(CommuteTimes.nextLeaveReminder(route(CommuteRoute.KIND_AM, walk = 0), s, clock, wed.atTime(8, 0)))
        assertNull(CommuteTimes.nextLeaveReminder(route(CommuteRoute.KIND_CUSTOM), s, clock, wed.atTime(8, 0)))
    }

    @Test fun lastTrainAlertsBeforeLatestLeave() {
        val s = AppSettings()
        val pm = route(CommuteRoute.KIND_PM, walk = 8)
        val last = CommuteTimes.lastPlan(planner, "xierqi", "suzhoujie", s.pmFrom.toDouble(), DayType.WEEKDAY, wed)!!
        val leave = clock.toDateTime(wed, last.departMinutes - 8)
        val alerts = CommuteTimes.nextLastTrainAlerts(pm, s, clock, planner, wed.atTime(18, 0))
        assertEquals(listOf(30, 15), alerts.map { it.leadMinutes })
        assertEquals(leave.minusMinutes(30), alerts[0].at)
        assertEquals(leave.minusMinutes(15), alerts[1].at)
        // 30 分钟那次已过，只剩 15 分钟那次
        val mid = CommuteTimes.nextLastTrainAlerts(pm, s, clock, planner, leave.minusMinutes(20))
        assertEquals(listOf(15), mid.map { it.leadMinutes })
        // 都过了 → 下一个工作日
        val next = CommuteTimes.nextLastTrainAlerts(pm, s, clock, planner, leave.plusMinutes(1))
        assertEquals(wed.plusDays(1), next.first().at.toLocalDate())
        // 关掉开关、上班路线：不提醒
        assertTrue(CommuteTimes.nextLastTrainAlerts(pm, s.copy(lastTrainAlert = false), clock, planner, wed.atTime(18, 0)).isEmpty())
        assertTrue(CommuteTimes.nextLastTrainAlerts(route(CommuteRoute.KIND_AM), s, clock, planner, wed.atTime(18, 0)).isEmpty())
    }

    @Test fun lastTrainSkipsWeekendForWorkRoute() {
        val sat = LocalDate.of(2026, 12, 12)
        val alerts = CommuteTimes.nextLastTrainAlerts(route(CommuteRoute.KIND_PM), AppSettings(), clock, planner, sat.atTime(12, 0))
        assertEquals(LocalDate.of(2026, 12, 14), alerts.first().at.toLocalDate())
        assertTrue(alerts.first().at.isAfter(LocalDateTime.of(2026, 12, 14, 21, 0)))
    }
}
