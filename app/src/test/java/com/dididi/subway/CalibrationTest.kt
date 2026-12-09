package com.dididi.subway

import com.dididi.subway.data.DayType
import com.dididi.subway.data.Timetable
import com.dididi.subway.domain.eta.ScheduleEngine
import com.dididi.subway.domain.eta.TripEstimator
import com.dididi.subway.domain.route.RoutePlanner
import com.dididi.subway.trip.*
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.time.LocalDate

class CalibrationTest {
    private val tt: Timetable = Json { ignoreUnknownKeys = true }.decodeFromString(File("src/main/assets/timetable_v1.json").readText())
    private val planner = RoutePlanner(tt, ScheduleEngine(tt))
    /** 上地 → 苏州街：13 号线到知春路换 10 号线。 */
    private val trip = Trip(LocalDate.now(), planner.plan("shangdi", "suzhoujie", 10 * 60.0, DayType.WEEKDAY)!!.legs)
    private val nowMs = 1_000_000_000L

    private fun stops(li: Int) = trip.legs[li].let { TripEstimator.stops(it.line, it.forward, it.fromStation, it.toStation, it.departMinutes, trip.day, it.trainCode) }
    private fun eta(li: Int, id: String) = stops(li).first { it.stationId == id }.minutes
    private fun fixAt(id: String, ageMs: Long = 0, acc: Float = 80f) =
        tt.stationById.getValue(id).let { Fix(it.lat, it.lng, acc, nowMs - ageMs) }
    private fun probe(li: Int, id: String) = Probe(li, id, eta(li, id))
    private fun next(now: Double, exclude: Set<String> = emptySet(), used: Int = 0, seq: Int = 1, sig: (String) -> StationSignal? = { null }) =
        Calibration.nextProbe(trip, now, exclude, used, sig, seq)

    private val good = StationSignal(List(5) { SignalSample(true, 60f, 4) })
    private val bad = StationSignal(List(3) { SignalSample(false, null, 0) })

    @Test fun neverProbesBoardingOrAlightingStations() {
        assertNotNull(next(0.0))
        val ends = trip.legs.flatMap { listOf(it.fromStation, it.toStation) }.toSet()
        var ex = emptySet<String>()
        repeat(10) { next(0.0, ex)?.let { assertFalse(it.stationId in ends); ex = ex + it.stationId } }
    }

    @Test fun probeWindowStartsBeforeEta() {
        val p = next(0.0)!!
        assertEquals(p.etaMinutes - 20 / 60.0, p.atMinutes, 1e-6)
    }

    @Test fun budgetLimitsProbes() {
        assertNull(next(0.0, used = Calibration.MAX_PROBES))
    }

    @Test fun passedStationsAreSkipped() {
        val p = next(0.0)!!
        val later = next(p.etaMinutes + 1.0)
        assertTrue(later == null || later.etaMinutes > p.etaMinutes)
    }

    @Test fun badStationSkippedExceptOnRetryTrips() {
        val first = next(0.0)!!
        val sig: (String) -> StationSignal? = { if (it == first.stationId) bad else null }
        assertNotEquals(first.stationId, next(0.0, sig = sig, seq = 1)?.stationId)
        assertEquals(first.stationId, next(0.0, sig = sig, seq = Calibration.BAD_RETRY_EVERY)?.stationId)
    }

    @Test fun signalScore() {
        assertNull(StationSignal(emptyList()).score)
        assertTrue(good.score!! > 0.9)
        assertTrue(bad.score!! < 0.1)
        assertTrue(bad.bad)
        assertFalse(StationSignal(listOf(SignalSample(true, 80f, 3), SignalSample(false, null, 0), SignalSample(false, null, 0))).bad)
    }

    @Test fun calibratesWhenLate() {
        val p = probe(0, "wudaokou")
        val now = p.etaMinutes + 2   // 晚点 2 分钟，人在五道口
        assertEquals("wudaokou", Calibration.check(trip, p, fixAt("wudaokou"), nowMs, now, tt))
    }

    @Test fun ignoresStaleOrInaccurateFix() {
        val p = probe(0, "wudaokou"); val now = p.etaMinutes + 2
        assertNull(Calibration.check(trip, p, fixAt("wudaokou", ageMs = 120_000), nowMs, now, tt))
        assertNull(Calibration.check(trip, p, fixAt("wudaokou", acc = 800f), nowMs, now, tt))
    }

    @Test fun ignoresTinyOrHugeDelta() {
        val p = probe(0, "wudaokou")
        assertNull(Calibration.check(trip, p, fixAt("wudaokou"), nowMs, p.etaMinutes + 0.2, tt))
        assertNull(Calibration.check(trip, p, fixAt("wudaokou"), nowMs, p.etaMinutes + 30, tt))
    }

    @Test fun ignoresFixFarFromStations() {
        val p = probe(0, "wudaokou")
        assertNull(Calibration.check(trip, p, fixAt("suzhoujie"), nowMs, p.etaMinutes + 2, tt))
    }

    @Test fun neighbourStationCanBeCalibrated() {
        val p = probe(0, "wudaokou")
        // 车早到：定位已在下一站知春路
        val st = Calibration.check(trip, p, fixAt("zhichunlu"), nowMs, eta(0, "zhichunlu") - 1.5, tt)
        assertEquals("zhichunlu", st)
    }

    @Test fun alreadyCalibratedStationNotRepeated() {
        val p = probe(0, "wudaokou")
        val t2 = trip.copy(calibrated = setOf("wudaokou"))
        assertNull(Calibration.check(t2, p, fixAt("wudaokou"), nowMs, p.etaMinutes + 2, tt))
    }

    @Test fun usableRecordsSignalQuality() {
        val p = probe(0, "wudaokou")
        assertTrue(Calibration.usable(fixAt("wudaokou"), p, trip, tt))
        assertFalse(Calibration.usable(null, p, trip, tt))
        assertFalse(Calibration.usable(fixAt("wudaokou", acc = 900f), p, trip, tt))
    }
}
