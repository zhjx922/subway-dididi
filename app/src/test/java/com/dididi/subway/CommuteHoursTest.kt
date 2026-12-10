package com.dididi.subway

import com.dididi.subway.data.AppSettings
import com.dididi.subway.data.CommuteRoute
import com.dididi.subway.data.DayType.WEEKDAY
import com.dididi.subway.data.DayType.WEEKEND
import com.dididi.subway.domain.eta.HolidayCalendar
import com.dididi.subway.ui.routes.isActiveNow
import org.junit.Assert.*
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime

class CommuteHoursTest {
    private fun route(kind: String) = CommuteRoute(name = "r", fromStation = "a", toStation = "b", kind = kind,
        activeFrom = 420, activeTo = 600)

    @Test fun workRoutesFollowSettings() {
        val s = AppSettings(pmFrom = 960, pmTo = 1260)
        val pm = route(CommuteRoute.KIND_PM)
        assertTrue(pm.isActiveAt(DayOfWeek.TUESDAY, WEEKDAY, 16 * 60 + 30, s))
        assertFalse(pm.isActiveAt(DayOfWeek.TUESDAY, WEEKDAY, 16 * 60 + 30, AppSettings()))
        assertFalse(pm.isActiveAt(DayOfWeek.SUNDAY, WEEKEND, 17 * 60, s))
        val am = route(CommuteRoute.KIND_AM)
        assertTrue(am.isActiveAt(DayOfWeek.MONDAY, WEEKDAY, 8 * 60 + 30, AppSettings(amFrom = 510, amTo = 540)))
        assertFalse(am.isActiveAt(DayOfWeek.MONDAY, WEEKDAY, 7 * 60 + 30, AppSettings(amFrom = 510, amTo = 540)))
    }

    @Test fun customRouteIgnoresSettings() {
        val c = route(CommuteRoute.KIND_CUSTOM)
        assertTrue(c.isActiveAt(DayOfWeek.MONDAY, WEEKDAY, 8 * 60, AppSettings(amFrom = 0, amTo = 10)))
        assertEquals(420 to 600, c.window(AppSettings(amFrom = 0, amTo = 10)))
    }

    @Test fun workRoutesFollowHolidayCalendar() {
        val am = route(CommuteRoute.KIND_AM)
        val s = AppSettings()
        // 法定假日的周一：上班路线不生效；调休上班的周六：生效
        assertFalse(am.isActiveAt(DayOfWeek.MONDAY, WEEKEND, 8 * 60, s))
        assertTrue(am.isActiveAt(DayOfWeek.SATURDAY, WEEKDAY, 8 * 60, s))
        // 预设"工作日"的自定义路线同样按日历
        val weekdays = route(CommuteRoute.KIND_CUSTOM).copy(activeDays = CommuteRoute.WEEKDAYS)
        assertTrue(weekdays.isActiveAt(DayOfWeek.SATURDAY, WEEKDAY, 8 * 60, s))
        assertFalse(weekdays.isActiveAt(DayOfWeek.MONDAY, WEEKEND, 8 * 60, s))
        // "周末"路线：法定假日的周一也算
        val weekend = route(CommuteRoute.KIND_CUSTOM).copy(activeDays = CommuteRoute.WEEKENDS)
        assertTrue(weekend.isActiveAt(DayOfWeek.MONDAY, WEEKEND, 8 * 60, s))
        assertFalse(weekend.isActiveAt(DayOfWeek.SATURDAY, WEEKDAY, 8 * 60, s))
    }

    @Test fun pickedWeekdaysIgnoreHolidayCalendar() {
        val mwf = route(CommuteRoute.KIND_CUSTOM).copy(activeDays = 0b0010101)   // 一三五
        val s = AppSettings()
        assertTrue(mwf.isActiveAt(DayOfWeek.MONDAY, WEEKEND, 8 * 60, s))
        assertFalse(mwf.isActiveAt(DayOfWeek.SATURDAY, WEEKDAY, 8 * 60, s))
    }

    @Test fun isActiveNowUsesCalendarDate() {
        val off = LocalDate.of(2026, 10, 5)    // 周一，示例假日
        val work = LocalDate.of(2026, 10, 10)  // 周六，示例调休
        val clock = com.dididi.subway.domain.eta.ServiceClock(HolidayCalendar(setOf(off), setOf(work)))
        val am = route(CommuteRoute.KIND_AM)
        assertFalse(am.isActiveNow(off.atTime(8, 30), AppSettings(), clock))
        assertTrue(am.isActiveNow(work.atTime(8, 30), AppSettings(), clock))
        assertTrue(am.isActiveNow(LocalDateTime.of(2026, 10, 12, 8, 30), AppSettings(), clock))
    }
}
