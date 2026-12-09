package com.dididi.subway.domain.eta

import com.dididi.subway.data.DayType
import com.dididi.subway.data.Line

data class StopEta(val stationId: String, val minutes: Double)

/** 车上推算：由上车时刻 + 站间运行时间，得到后续每站的预计到达时刻。 */
object TripEstimator {

    /**
     * day 不为空且该站有官方逐车次时刻表时，用时刻表里对应这班车的时刻（同一班车在下一站的时刻），
     * 否则用站间运行时间累加。
     */
    fun stops(
        line: Line, forward: Boolean, from: String, to: String, departMinutes: Double, day: DayType? = null,
        trainCode: String? = null,
    ): List<StopEta> {
        val path = Travel.path(line, forward, from, to) ?: return emptyList()
        val segs = Travel.segments(line, forward, from, to) ?: return emptyList()
        val dir = line.direction(forward)
        // 铁路车次：直接用这趟车自己的停站时刻，不停的站跳过
        val train = day?.let { d ->
            trainCode?.let { c -> dir?.trains?.get(d)?.firstOrNull { it.code == c } }
                ?: dir?.trainAt(d, from, Math.round(departMinutes).toInt())
        }
        if (train != null && from in train.times) {   // to 不在这趟车上时只算到它的终点
            val shift = departMinutes - train.times.getValue(from)   // "已上车"/到站确认后的整体平移
            return path.mapNotNull { s -> train.times[s]?.let { StopEta(s, it + shift) } }
        }
        var t = departMinutes
        val out = mutableListOf(StopEta(path.first(), t))
        for (k in segs.indices) {
            val est = t + segs[k] / 60.0
            val official = day?.let { dir?.officialDepartures(it, path[k + 1]) }
                ?.firstOrNull { it >= est - SNAP_WINDOW && it <= est + SNAP_WINDOW }
            t = official?.toDouble()?.coerceAtLeast(t) ?: est
            out += StopEta(path[k + 1], t)
        }
        return out
    }

    /** 推算值与官方时刻相差不超过这个分钟数时，认为是同一班车。 */
    private const val SNAP_WINDOW = 1.5

    /**
     * 用户在某站点了"到站确认"后，把后面各站的时间整体平移，以实际到站时间为准。
     */
    fun recalibrate(stops: List<StopEta>, confirmedStation: String, actualMinutes: Double): List<StopEta> {
        val idx = stops.indexOfFirst { it.stationId == confirmedStation }
        if (idx < 0) return stops
        val delta = actualMinutes - stops[idx].minutes
        return stops.mapIndexed { i, s -> if (i >= idx) s.copy(minutes = s.minutes + delta) else s }
    }
}
