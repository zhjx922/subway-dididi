package com.dididi.subway.domain.eta

import com.dididi.subway.data.DayType
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * 运营日：凌晨 3 点前算作前一天的运营日，分钟数加上 1440。
 * 时刻表里的时间都是"运营日分钟"，末班车可能 > 1440。
 */
data class ServiceTime(val date: LocalDate, val minutes: Double)

class ServiceClock(private val holidays: HolidayCalendar = HolidayCalendar.EMPTY) {

    fun serviceTime(now: LocalDateTime): ServiceTime {
        val m = now.hour * 60 + now.minute + now.second / 60.0
        return if (now.hour < SERVICE_DAY_START_HOUR) ServiceTime(now.toLocalDate().minusDays(1), m + 1440)
        else ServiceTime(now.toLocalDate(), m)
    }

    fun dayType(date: LocalDate): DayType = holidays.dayType(date)

    fun toDateTime(date: LocalDate, minutes: Double): LocalDateTime =
        date.atStartOfDay().plusSeconds((minutes * 60).toLong())

    companion object { const val SERVICE_DAY_START_HOUR = 3 }
}

/** 法定节假日按周末时刻表；调休上班日按工作日时刻表。数据来自 assets/holidays.json。 */
class HolidayCalendar(private val offDays: Set<LocalDate>, private val workDays: Set<LocalDate>) {
    fun dayType(date: LocalDate): DayType = when {
        date in workDays -> DayType.WEEKDAY
        date in offDays -> DayType.WEEKEND
        date.dayOfWeek == DayOfWeek.SATURDAY || date.dayOfWeek == DayOfWeek.SUNDAY -> DayType.WEEKEND
        else -> DayType.WEEKDAY
    }

    companion object { val EMPTY = HolidayCalendar(emptySet(), emptySet()) }
}
