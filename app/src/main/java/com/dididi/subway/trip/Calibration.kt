package com.dididi.subway.trip

import com.dididi.subway.data.Timetable
import com.dididi.subway.domain.eta.TripEstimator
import kotlin.math.abs
import kotlin.math.max

/** 某站的一次定位结果。level = 蜂窝信号等级 0..4，取不到为 null。 */
data class SignalSample(val ok: Boolean, val accuracy: Float?, val level: Int?)

/** 一个车站的历史信号汇总。 */
data class StationSignal(val samples: List<SignalSample>) {
    /** 0..1，越高越值得在这站定位。没有记录时为 null。 */
    val score: Double? get() {
        if (samples.isEmpty()) return null
        val ok = samples.filter { it.ok }
        val rate = ok.size.toDouble() / samples.size
        val acc = ok.mapNotNull { it.accuracy }.average().takeIf { !it.isNaN() } ?: 300.0
        val accFactor = (1 - (acc - 100) / 300).coerceIn(0.3, 1.0)
        val levels = samples.mapNotNull { it.level }
        val levelBonus = if (levels.isEmpty()) 0.0 else levels.average() / 4 * 0.1
        return (rate * accFactor + levelBonus).coerceIn(0.0, 1.0)
    }

    /** 最近连续 3 次都没定位成功。 */
    val bad: Boolean get() = samples.size >= BAD_STREAK && samples.takeLast(BAD_STREAK).none { it.ok }

    companion object {
        const val KEEP = 20
        const val BAD_STREAK = 3
    }
}

/** 计划中的一次定位：在 legIndex 段的 stationId，于 atMinutes 发起。 */
data class Probe(val legIndex: Int, val stationId: String, val etaMinutes: Double) {
    val atMinutes get() = etaMinutes - Calibration.WINDOW_BEFORE_MIN
}

/**
 * 自动校准位置。纯函数，宁可不校准也不误判：
 *  - 只在列车预计停靠某站的短窗口里定位，平时不定位；
 *  - 按历史信号挑站，整趟行程最多定位 [MAX_PROBES] 次；
 *  - 定位落在某站附近、且与推算时间的偏差合理时，才按该站到站时间校准。
 */
object Calibration {
    const val MAX_PROBES = 4
    const val WINDOW_BEFORE_MIN = 20 / 60.0
    const val WINDOW_AFTER_MIN = 40 / 60.0
    const val UNKNOWN_SCORE = 0.5
    /** 下车/换乘站前 1–3 站：校准对到站提醒最有用。 */
    const val NEAR_EXIT_BONUS = 0.3
    /** 差站每隔多少次行程重试一次。 */
    const val BAD_RETRY_EVERY = 5

    const val MAX_AGE_MS = 60_000L
    const val MAX_ACCURACY = 300f
    const val MIN_RADIUS = 200f
    const val MIN_DELTA_MIN = 0.5
    const val MAX_DELTA_MIN = 15.0

    /**
     * 下一次定位。exclude = 本次行程已处理过（定位过或错过）的车站；used = 已实际定位的次数；
     * tripSeq 用于差站的定期重试。
     * 返回 null 表示这趟行程不再定位。
     */
    fun nextProbe(trip: Trip, now: Double, exclude: Set<String>, used: Int, signal: (String) -> StationSignal?, tripSeq: Int): Probe? {
        val budget = MAX_PROBES - used
        if (budget <= 0) return null
        val retryBad = tripSeq % BAD_RETRY_EVERY == 0
        data class Cand(val probe: Probe, val score: Double)
        val cands = trip.legs.flatMapIndexed { li, leg ->
            val stops = TripEstimator.stops(leg.line, leg.forward, leg.fromStation, leg.toStation, leg.departMinutes, trip.day, leg.trainCode)
            // 上车站已由"已上车"确定，下车站到站时提醒已经响过，都不定位
            val inner = stops.drop(1).dropLast(1)
            inner.mapIndexedNotNull { k, s ->
                if (s.stationId in exclude || s.stationId in trip.calibrated) return@mapIndexedNotNull null
                if (s.minutes + WINDOW_AFTER_MIN <= now) return@mapIndexedNotNull null
                val sig = signal(s.stationId)
                if (sig?.bad == true && !retryBad) return@mapIndexedNotNull null
                val stopsToExit = inner.size - k
                val bonus = if (stopsToExit in 1..3) NEAR_EXIT_BONUS else 0.0
                Cand(Probe(li, s.stationId, s.minutes), (sig?.score ?: UNKNOWN_SCORE) + bonus)
            }
        }
        // 挑分最高的 budget 个站，其中最早的那个就是下一次定位
        return cands.sortedByDescending { it.score }.take(budget).minByOrNull { it.probe.etaMinutes }?.probe
    }

    /**
     * 定位结果是否足以校准。返回要按其到站时间校准的车站（目标站或前后相邻一站），否则 null。
     */
    fun check(trip: Trip, probe: Probe, fix: Fix, nowMs: Long, now: Double, tt: Timetable): String? {
        if (nowMs - fix.timeMs > MAX_AGE_MS || fix.accuracy > MAX_ACCURACY) return null
        val leg = trip.legs.getOrNull(probe.legIndex) ?: return null
        val stops = TripEstimator.stops(leg.line, leg.forward, leg.fromStation, leg.toStation, leg.departMinutes, trip.day, leg.trainCode)
        val idx = stops.indexOfFirst { it.stationId == probe.stationId }
        if (idx < 0) return null
        val radius = max(MIN_RADIUS, fix.accuracy)
        val near = (idx - 1..idx + 1).mapNotNull { stops.getOrNull(it) }
            .map { it to dist(fix, tt, it.stationId) }
            .minByOrNull { it.second } ?: return null
        if (near.second > radius) return null
        val (stop, _) = near
        if (stop.stationId in trip.calibrated) return null
        val delta = abs(now - stop.minutes)
        if (delta < MIN_DELTA_MIN || delta > MAX_DELTA_MIN) return null
        return stop.stationId
    }

    /** 这次定位是否"可用"（拿到了、够准、落在目标站附近一站内），用于记录信号好坏。 */
    fun usable(fix: Fix?, probe: Probe, trip: Trip, tt: Timetable): Boolean {
        if (fix == null || fix.accuracy > MAX_ACCURACY) return false
        val leg = trip.legs.getOrNull(probe.legIndex) ?: return false
        val path = AutoDetect.pathStations(leg.line, leg.forward, leg.fromStation, leg.toStation)
        val idx = path.indexOf(probe.stationId).takeIf { it >= 0 } ?: return false
        val radius = max(MIN_RADIUS, fix.accuracy) * 1.5f
        return (idx - 1..idx + 1).mapNotNull { path.getOrNull(it) }.any { dist(fix, tt, it) <= radius }
    }

    private fun dist(f: Fix, tt: Timetable, id: String): Float =
        tt.stationById[id]?.let { AutoDetect.haversine(f.lat, f.lng, it.lat, it.lng) } ?: Float.MAX_VALUE
}
