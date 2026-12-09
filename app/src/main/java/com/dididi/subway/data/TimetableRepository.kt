package com.dididi.subway.data

import android.content.Context
import com.dididi.subway.domain.eta.HolidayCalendar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate

/**
 * 时刻表优先读 filesDir 里在线更新下载的版本，其次读 assets 里打包的版本。
 * 在线更新只是可选的校准手段：失败时静默忽略，不影响离线使用。
 */
class TimetableRepository(private val context: Context) {

    private val json = Json { ignoreUnknownKeys = true }
    private val cached = java.util.concurrent.ConcurrentHashMap<String, Timetable>()

    /** 某个城市的时刻表；未知城市回落到北京。 */
    fun timetable(cityId: String = BEIJING): Timetable {
        val id = if (cityId in ASSETS) cityId else BEIJING
        return cached[id] ?: synchronized(this) { cached.getOrPut(id) { load(id) } }
    }

    /** 全部城市（读各城市数据里的 city 字段）。 */
    fun cities(): List<com.dididi.subway.data.City> = ASSETS.keys.map { timetable(it).city }

    private fun load(cityId: String): Timetable {
        val bundled = context.assets.open(ASSETS.getValue(cityId)).bufferedReader().use { json.decodeFromString<Timetable>(it.readText()) }
        val downloaded = File(context.filesDir, downloaded(cityId)).takeIf { it.exists() }?.let {
            runCatching { json.decodeFromString<Timetable>(it.readText()) }.getOrNull()
        }
        return if (downloaded != null && downloaded.version > bundled.version) downloaded else bundled
    }

    fun holidays(): HolidayCalendar = runCatching {
        val h = context.assets.open("holidays.json").bufferedReader().use { json.decodeFromString<Holidays>(it.readText()) }
        HolidayCalendar(h.offDays.map(LocalDate::parse).toSet(), h.workDays.map(LocalDate::parse).toSet())
    }.getOrDefault(HolidayCalendar.EMPTY)

    /** 有网时检查更新（目前只有北京有更新通道）；返回是否更新成功。 */
    suspend fun checkForUpdate(): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val manifest = fetch("$UPDATE_BASE/manifest.json").let { json.decodeFromString<Manifest>(it) }
            if (manifest.version <= timetable(BEIJING).version) return@runCatching false
            val body = fetch("$UPDATE_BASE/${manifest.file}")
            val tt = json.decodeFromString<Timetable>(body)   // 先校验格式再落盘
            require(tt.version == manifest.version && tt.lines.isNotEmpty())
            File(context.filesDir, downloaded(BEIJING)).writeText(body)
            cached[BEIJING] = tt
            true
        }.getOrDefault(false)
    }

    private fun fetch(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 5000; c.readTimeout = 10000
        return c.inputStream.bufferedReader().use { it.readText() }.also { c.disconnect() }
    }

    @Serializable private data class Manifest(val version: Int, val file: String)
    @Serializable private data class Holidays(val offDays: List<String> = emptyList(), val workDays: List<String> = emptyList())

    companion object {
        const val BEIJING = "beijing"
        const val SHANGHAI = "shanghai"
        val ASSETS = linkedMapOf(BEIJING to "timetable_v1.json", SHANGHAI to "timetable_shanghai.json")
        fun downloaded(cityId: String) = if (cityId == BEIJING) "timetable_latest.json" else "timetable_${cityId}_latest.json"
        /** 更新数据包地址。还没有部署，暂时留空；部署后改成真实地址即可。 */
        const val UPDATE_BASE = "https://example.invalid/subway-dididi"
    }
}
