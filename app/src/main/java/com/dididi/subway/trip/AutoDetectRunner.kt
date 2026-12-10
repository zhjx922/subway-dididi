package com.dididi.subway.trip

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import androidx.core.content.ContextCompat
import com.dididi.subway.app
import com.dididi.subway.ui.common.Locator
import com.dididi.subway.ui.routes.isActiveNow
import kotlinx.coroutines.flow.first
import java.time.LocalDateTime

/** 一次自动识别的结果：提示文案 + 撤销所需的旧行程。 */
data class AutoDetectResult(val message: String, val previous: Trip?, val key: String)

/** 把 AutoDetect 接到真实定位、数据库与行程上。 */
object AutoDetectRunner {

    /** override：debug 用的模拟定位（当前, 前一次）。skipKeys：本次前台已撤销过的识别，不再执行。 */
    suspend fun run(ctx: Context, override: Pair<Fix, Fix?>? = null, skipKeys: Set<String> = emptySet()): AutoDetectResult? {
        val a = ctx.app
        if (!a.settings.value.autoDetect) return null
        if (override == null && ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) return null
        val now = LocalDateTime.now()
        val routes = a.db.commuteDao().all(a.cityId).first().filter { it.isActiveNow(now, a.settings.value, a.clock) }
        if (routes.isEmpty()) return null

        val (fix, prev) = override ?: run {
            val last = Locator.lastKnown(ctx)?.toFix()
            val fresh = Locator.fresh(ctx)?.toFix()
            if (fresh != null) fresh to last else (last ?: return null) to null
        }
        val st = a.clock.serviceTime(now)
        val day = a.clock.dayType(st.date)
        val trip = a.trips.trip.value
        val tt = a.timetable
        // 行程进行中时按行程所属城市判断
        if (trip != null && trip.city != a.cityId) return null
        val d = AutoDetect.detect(routes, trip, fix, prev, System.currentTimeMillis(), st.minutes, day, tt, a.planner, a.engine)
            ?: return null
        val key = when (d) { is Detection.Boarded -> "b:${d.stationId}"; is Detection.Advance -> "a:${d.legIndex}" }
        if (key in skipKeys) return null
        fun n(id: String) = tt.stationById[id]?.name ?: id
        return when (d) {
            is Detection.Boarded -> {
                if (!TripStarter.startOnTrain(ctx, d.stationId, d.route.toStation, d.departMinutes)) return null
                AutoDetectResult("已识别：在 ${tt.lineById[d.lineId]?.name ?: d.lineId} 车上（${n(d.stationId)}）", trip, key)
            }
            is Detection.Advance -> {
                a.trips.set(TripLogic.boardNow(trip!!, d.legIndex, st.minutes))
                AutoDetectResult("已识别：车已开出 ${n(d.stationId)}，已切换为车上", trip, key)
            }
        }
    }

    private fun Location.toFix() = Fix(latitude, longitude, if (hasAccuracy()) accuracy else 999f, time, if (hasSpeed()) speed else null)
}
