package com.dididi.subway.data

import android.content.Context
import com.dididi.subway.trip.SignalSample
import com.dididi.subway.trip.StationSignal
import org.json.JSONArray
import org.json.JSONObject

/** 各车站历史定位信号，用于自动校准时挑信号好的站。每站只保留最近 [StationSignal.KEEP] 次。 */
class SignalStore(context: Context) {
    private val sp = context.getSharedPreferences("station_signal", Context.MODE_PRIVATE)

    fun get(city: String, stationId: String): StationSignal? {
        val raw = sp.getString(key(city, stationId), null) ?: return null
        return runCatching {
            val arr = JSONArray(raw)
            StationSignal((0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                SignalSample(
                    ok = o.getBoolean("ok"),
                    accuracy = if (o.has("acc")) o.getDouble("acc").toFloat() else null,
                    level = if (o.has("lv")) o.getInt("lv") else null,
                )
            })
        }.getOrNull()
    }

    fun record(city: String, stationId: String, s: SignalSample) {
        val list = (get(city, stationId)?.samples.orEmpty() + s).takeLast(StationSignal.KEEP)
        val arr = JSONArray()
        list.forEach { x ->
            arr.put(JSONObject().put("ok", x.ok).apply {
                x.accuracy?.let { put("acc", it.toDouble()) }
                x.level?.let { put("lv", it) }
            })
        }
        sp.edit().putString(key(city, stationId), arr.toString()).apply()
    }

    /** 每次行程开始调用一次，返回本次行程序号。 */
    fun nextTripSeq(): Int {
        val n = sp.getInt("tripSeq", 0) + 1
        sp.edit().putInt("tripSeq", n).apply()
        return n
    }

    private fun key(city: String, stationId: String) = "$city:$stationId"
}
