package com.dididi.subway

import android.app.Application
import com.dididi.subway.data.AppDatabase
import com.dididi.subway.data.TimetableRepository
import com.dididi.subway.domain.eta.ScheduleEngine
import com.dididi.subway.domain.eta.ServiceClock
import com.dididi.subway.domain.route.RoutePlanner
import com.dididi.subway.trip.TripStore
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** 手动依赖注入：项目体量不大，不引入 Hilt。 */
class App : Application() {
    /** 进程级协程：跟随路线/设置变化重排出门、末班车提醒和桌面快捷方式。 */
    private val appScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        appScope.launch {
            // 只关心会影响提醒和快捷方式的设置
            val keys = settings.state.map { listOf(it.amFrom, it.amTo, it.pmFrom, it.pmTo, it.lastTrainAlert, it.cityId) }.distinctUntilChanged()
            combine(db.commuteDao().everything(), keys) { routes, _ -> routes }.collectLatest { routes ->
                runCatching { com.dididi.subway.trip.CommuteAlarms.refresh(this@App, routes, settings.value) }
                    .onFailure { android.util.Log.w("CommuteAlarms", "refresh", it) }
            }
        }
        appScope.launch { trips.trip.filterNotNull().collect { com.dididi.subway.trip.CommuteAlarms.recordTrip(this@App, it) } }
    }

    val repo by lazy { TimetableRepository(this) }
    /** 当前城市 id。 */
    val cityId get() = settings.value.cityId
    val timetable get() = repo.timetable(cityId)
    fun timetable(cityId: String) = repo.timetable(cityId)
    val clock by lazy { ServiceClock(repo.holidays()) }
    val engine get() = ScheduleEngine(timetable)
    val planner get() = RoutePlanner(timetable, engine)
    fun engine(cityId: String) = ScheduleEngine(timetable(cityId))
    fun planner(cityId: String) = RoutePlanner(timetable(cityId), engine(cityId))

    /**
     * 定位到 (lat,lng)：离它最近的车站在某城市 60 km 内且不是当前城市时，切换过去，返回旧城市 id。
     */
    fun autoSwitchCity(lat: Double, lng: Double): String? {
        if (!settings.value.cityAuto || manualCityThisSession) return null
        val best = repo.cities().map { c ->
            c.id to repo.timetable(c.id).stations.minOf { com.dididi.subway.ui.common.Locator.distanceMeters(lat, lng, it) }
        }.minByOrNull { it.second } ?: return null
        if (best.second > AUTO_SWITCH_METERS || best.first == cityId) return null
        val old = cityId
        settings.update { it.copy(cityId = best.first) }
        return old
    }

    /** debug：附近页用的模拟定位。 */
    val debugLocation = kotlinx.coroutines.flow.MutableStateFlow<Pair<Double, Double>?>(null)

    /** 本次进程内手动选过城市（或点了"改回"）就不再自动切换。 */
    @Volatile var manualCityThisSession = false

    fun switchCity(id: String) { manualCityThisSession = true; settings.update { it.copy(cityId = id) } }

    companion object { const val AUTO_SWITCH_METERS = 60_000f }
    val db by lazy { AppDatabase.create(this) }
    val trips by lazy { TripStore() }
    val signals by lazy { com.dididi.subway.data.SignalStore(this) }
    val settings by lazy { com.dididi.subway.data.SettingsStore(this) }
}

val android.content.Context.app get() = applicationContext as App
