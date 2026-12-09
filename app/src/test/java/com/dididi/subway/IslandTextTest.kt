package com.dididi.subway

import com.dididi.subway.data.DayType
import com.dididi.subway.data.Timetable
import com.dididi.subway.domain.eta.ScheduleEngine
import com.dididi.subway.domain.route.RoutePlanner
import com.dididi.subway.trip.Trip
import com.dididi.subway.trip.TripLogic
import com.dididi.subway.trip.notify.IslandText
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.time.LocalDate

class IslandTextTest {
    private val tt: Timetable = Json { ignoreUnknownKeys = true }.decodeFromString(File("src/main/assets/timetable_v1.json").readText())
    private val planner = RoutePlanner(tt, ScheduleEngine(tt))

    /** 上地 → 苏州街：13 号线 2 站到知春路，换乘 10 号线。 */
    private val trip = Trip(LocalDate.now(), planner.plan("shangdi", "suzhoujie", 10 * 60.0, DayType.WEEKDAY)!!.legs)
    private val l0 = trip.legs[0]
    private val l1 = trip.legs[1]
    private fun text(now: Double) = IslandText.short(TripLogic.phase(trip, now), trip, now)

    @Test fun waitingMoreThanAMinute() = assertEquals("3分 进站", text(l0.departMinutes - 2.5))
    @Test fun waitingLastMinuteShowsSeconds() = assertEquals("40秒 进站", text(l0.departMinutes - 40 / 60.0))
    @Test fun ridingSeveralStops() {
        // 刚发车：还有 2 站（五道口、知春路）
        val now = l0.departMinutes + 0.1
        val left = kotlin.math.ceil(l0.arriveMinutes - now).toInt()
        assertEquals("${left}分·2站", text(now))
    }
    @Test fun ridingLastStopSaysGetOff() = assertEquals("45秒 下车", text(l0.arriveMinutes - 0.75))
    @Test fun transferWaiting() {
        val now = l0.arriveMinutes + 0.5
        val left = kotlin.math.ceil(l1.departMinutes - now).toInt().coerceAtLeast(1)
        assertEquals("换10号线 ${left}分", text(now))
    }
    @Test fun arrived() = assertEquals("已到达", text(trip.legs.last().arriveMinutes + 1))

    private fun alert(now: Double, lead: Int = 60) = IslandText.alertWindow(TripLogic.phase(trip, now), now, lead, lead)
    @Test fun alertWindowArriving() {
        assertEquals(false, alert(l0.arriveMinutes - 61 / 60.0))
        assertEquals(true, alert(l0.arriveMinutes - 59 / 60.0))
        assertEquals(true, alert(l0.arriveMinutes - 100 / 60.0, lead = 120))
    }
    @Test fun alertWindowBoarding() {
        assertEquals(false, alert(l0.departMinutes - 61 / 60.0))
        assertEquals(true, alert(l0.departMinutes - 30 / 60.0))
    }
    @Test fun alertWindowAfterArrival() {
        val end = trip.legs.last().arriveMinutes
        assertEquals(true, alert(end + 5 / 60.0))
        assertEquals(false, alert(end + 15 / 60.0))
    }

    @Test fun speechTexts() {
        assertEquals("快到 苏州街 了，请准备下车", IslandText.speech("苏州街"))
        assertEquals("快到 知春路 了，请准备下车，换乘 10 号线", IslandText.speech("知春路", "10号线"))
        assertEquals("13 号线 即将进站，请准备上车", IslandText.speech("上地", boardingLine = "13号线"))
    }

    @Test fun wakeVolumeRamps() {
        val v = com.dididi.subway.trip.notify.WakeAlarm::volumeAt
        assertEquals(0.3f, v(0), 0.001f)
        assertEquals(0.4f, v(3000), 0.001f)
        assertEquals(0.4f, v(5999), 0.001f)
        assertEquals(1.0f, v(21_000), 0.001f)
        assertEquals(1.0f, v(59_000), 0.001f)
    }
}
