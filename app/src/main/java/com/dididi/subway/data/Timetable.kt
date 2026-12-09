package com.dididi.subway.data

import kotlinx.serialization.Serializable

/** 打包在 assets/timetable_vN.json 里的离线数据。时间单位：分钟（从当天 0 点算，可以超过 1440）；时长单位：秒。 */
@Serializable
data class Timetable(
    val version: Int,
    val generatedAt: String = "",
    /** 所属城市；北京的旧数据没有这个字段。 */
    val city: City = City.BEIJING,
    val notes: List<String> = emptyList(),
    val stations: List<Station>,
    val lines: List<Line>,
    val transfers: List<Transfer> = emptyList(),
) {
    @kotlinx.serialization.Transient
    val stationById: Map<String, Station> = stations.associateBy { it.id }

    @kotlinx.serialization.Transient
    val lineById: Map<String, Line> = lines.associateBy { it.id }

    fun linesAt(stationId: String): List<Line> = lines.filter { stationId in it.stationIds }

    fun transferWalkSeconds(stationId: String, from: String, to: String): Int =
        transfers.firstOrNull { it.stationId == stationId && it.fromLine == from && it.toLine == to }?.walkSeconds
            ?: DEFAULT_TRANSFER_SECONDS

    companion object { const val DEFAULT_TRANSFER_SECONDS = 180 }
}

@Serializable
data class City(val id: String, val name: String, val lat: Double, val lng: Double) {
    companion object { val BEIJING = City("beijing", "北京", 39.9042, 116.4074) }
}

/**
 * SCHEDULE：有逐班时刻或按首末班+间隔推算（北京）；
 * TRAINS：铁路逐车次，每趟车停站不同（金山铁路）；
 * INTERVAL：官方只公布首末班和发车间隔，首末班之间不推算具体班次（上海地铁）。
 */
enum class LineMode { SCHEDULE, TRAINS, INTERVAL }

@Serializable
data class Station(val id: String, val name: String, val nameEn: String = "", val lat: Double, val lng: Double)

@Serializable
data class Line(
    val id: String,
    val name: String,
    val color: String,
    val loop: Boolean = false,
    val mode: LineMode = LineMode.SCHEDULE,
    val stationIds: List<String>,
    val segmentSeconds: List<Int>,
    val directions: List<Direction>,
) {
    fun direction(forward: Boolean): Direction? = directions.firstOrNull { it.forward == forward }

    /** 沿该方向的下一站：正向按 stationIds 顺序；环线首尾相接，非环线到端点返回 null。 */
    fun nextStation(stationId: String, forward: Boolean): String? {
        val i = stationIds.indexOf(stationId).takeIf { it >= 0 } ?: return null
        val j = if (forward) i + 1 else i - 1
        return when {
            j in stationIds.indices -> stationIds[j]
            loop -> stationIds[(j + stationIds.size) % stationIds.size]
            else -> null
        }
    }
}

@Serializable
data class Direction(
    val id: String,
    val name: String,
    val forward: Boolean,
    val terminalId: String? = null,
    val headways: DayMap<List<Headway>>,
    val firstDeparture: DayMap<Map<String, Int>>,
    val lastDeparture: DayMap<Map<String, Int>>,
    /** 官方逐车次时刻表（运营日分钟，升序）。有这个字段的车站直接查表，不再推算。 */
    val departures: DayMap<Map<String, List<Int>>>? = null,
    /** 区间车：车站 -> (发车分钟 -> 实际终点站)。不在这里的车次都开到本方向终点。 */
    val shortTurn: DayMap<Map<String, Map<String, String>>>? = null,
    /** 逐车次（TRAINS 线路）：每趟车自己的停站时刻。 */
    val trains: DayMap<List<TrainRun>>? = null,
    /** 末班按日期调整（车站 -> 规则），官方 last_time_desc 原样。 */
    val lastAdjust: Map<String, LastAdjust>? = null,
) {
    /** 某站某发车时刻对应的车次。 */
    fun trainAt(day: DayType, stationId: String, minute: Int): TrainRun? =
        trains?.get(day)?.firstOrNull { it.times[stationId] == minute }

    fun officialDepartures(day: DayType, stationId: String): List<Int>? = departures?.get(day)?.get(stationId)

    /** 这班车的实际终点站；null 表示开到本方向终点（环线为跑完整圈）。 */
    fun shortTurnTerminal(day: DayType, stationId: String, minute: Int): String? =
        shortTurn?.get(day)?.get(stationId)?.get(minute.toString())
}

@Serializable
data class DayMap<T>(val weekday: T, val weekend: T, val friday: T? = null) {
    operator fun get(day: DayType): T = if (day == DayType.WEEKDAY) weekday else weekend
    /** 带日期：工作日里的周五有单独数据时优先用它。 */
    fun get(day: DayType, date: java.time.LocalDate?): T =
        if (day == DayType.WEEKDAY && friday != null && date?.dayOfWeek == java.time.DayOfWeek.FRIDAY) friday else get(day)
}

/**
 * 发车间隔。minutes 为官方"平均 N 分"；只给范围时用 min/max。
 * segment：只适用于这两站之间的区段；days：只适用于这些星期（ISO，周一=1）；text：官方原文。
 */
@Serializable
data class Headway(
    val from: Int, val to: Int, val minutes: Double? = null,
    val min: Double? = null, val max: Double? = null,
    val segment: List<String>? = null, val days: List<Int>? = null, val text: String? = null,
) {
    /** 规划用的代表值：平均值，没有就取上限（偏保守）。 */
    val typical: Double? get() = minutes ?: max
}

@Serializable
data class TrainRun(val code: String, val times: Map<String, Int>, val kind: String = "")

/** weekday：周日..周六的末班延时分钟；dateday：特定日期（MM-dd）的调整，如 "+78"。 */
@Serializable
data class LastAdjust(val weekday: List<Int> = emptyList(), val dateday: List<DateAdjust> = emptyList()) {
    fun minutes(date: java.time.LocalDate): Int {
        val md = "%02d-%02d".format(date.monthValue, date.dayOfMonth)
        dateday.firstOrNull { it.date == md }?.let { return it.adjust.trim().removePrefix("+").toIntOrNull() ?: 0 }
        return weekday.getOrNull(date.dayOfWeek.value % 7) ?: 0
    }
}

@Serializable
data class DateAdjust(val date: String, val adjust: String)

@Serializable
data class Transfer(val stationId: String, val fromLine: String, val toLine: String, val walkSeconds: Int)

enum class DayType { WEEKDAY, WEEKEND }
