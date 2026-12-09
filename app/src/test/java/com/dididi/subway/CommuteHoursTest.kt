package com.dididi.subway

import com.dididi.subway.data.AppSettings
import com.dididi.subway.data.CommuteRoute
import org.junit.Assert.*
import org.junit.Test
import java.time.DayOfWeek

class CommuteHoursTest {
    private fun route(kind: String) = CommuteRoute(name = "r", fromStation = "a", toStation = "b", kind = kind,
        activeFrom = 420, activeTo = 600)

    @Test fun workRoutesFollowSettings() {
        val s = AppSettings(pmFrom = 960, pmTo = 1260)
        val pm = route(CommuteRoute.KIND_PM)
        assertTrue(pm.isActiveAt(DayOfWeek.TUESDAY, 16 * 60 + 30, s))
        assertFalse(pm.isActiveAt(DayOfWeek.TUESDAY, 16 * 60 + 30, AppSettings()))
        assertFalse(pm.isActiveAt(DayOfWeek.SUNDAY, 17 * 60, s))   // 星期仍按路线
        val am = route(CommuteRoute.KIND_AM)
        assertTrue(am.isActiveAt(DayOfWeek.MONDAY, 8 * 60 + 30, AppSettings(amFrom = 510, amTo = 540)))
        assertFalse(am.isActiveAt(DayOfWeek.MONDAY, 7 * 60 + 30, AppSettings(amFrom = 510, amTo = 540)))
    }

    @Test fun customRouteIgnoresSettings() {
        val c = route(CommuteRoute.KIND_CUSTOM)
        assertTrue(c.isActiveAt(DayOfWeek.MONDAY, 8 * 60, AppSettings(amFrom = 0, amTo = 10)))
        assertEquals(420 to 600, c.window(AppSettings(amFrom = 0, amTo = 10)))
    }
}
