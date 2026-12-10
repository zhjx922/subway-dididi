package com.dididi.subway.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 声音提醒形式。 */
enum class SoundStyle(val label: String) { BEEP("滴滴滴"), VOICE("语音播报"), BEEP_AND_VOICE("滴滴滴+语音") }

/** 到站提醒的通知形式：AUTO 锁屏推送、亮屏横幅；PUSH 始终发普通消息通知。 */
enum class AlertStyle(val label: String) { AUTO("横幅提醒"), PUSH("普通通知") }

/** 全局设置，SharedPreferences 存储。 */
data class AppSettings(
    val arriveLeadSec: Int = 60,
    val boardLeadSec: Int = 60,
    val lockScreenPush: Boolean = true,
    val islandFlash: Boolean = true,
    /** 灵动岛 / Live Updates；关闭后行程通知降级为普通常驻通知。 */
    val island: Boolean = true,
    val alertStyle: AlertStyle = AlertStyle.AUTO,
    /** 乘车时在站点附近定位，自动修正到站时间。 */
    val autoCalibrate: Boolean = true,
    /** 实验：打开 App 时自动识别已上车（仅日常路线）。 */
    val autoDetect: Boolean = true,
    /** 声音提醒：总开关、形式、仅连接耳机时生效。 */
    val soundAlert: Boolean = false,
    val soundStyle: SoundStyle = SoundStyle.BEEP_AND_VOICE,
    val soundHeadsetOnly: Boolean = true,
    /** 睡眠模式：到站前持续响铃+强振动直到点"我醒了"；没戴耳机会外放。 */
    val sleepMode: Boolean = false,
    /** 当前城市；cityAuto = 定位到别的城市时自动切换。 */
    val cityId: String = "beijing",
    val cityAuto: Boolean = true,
    /** 上班 / 下班时段（当天分钟），"上班""下班"类型的日常路线跟随它。 */
    val amFrom: Int = 420, val amTo: Int = 600,
    val pmFrom: Int = 1020, val pmTo: Int = 1260,
    /** 「下班」路线末班车出发前 30、15 分钟提醒。 */
    val lastTrainAlert: Boolean = true,
) {
    companion object { val LEAD_OPTIONS = listOf(30, 60, 120, 180) }
}

class SettingsStore(context: Context) {
    private val sp = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(load())
    val state: StateFlow<AppSettings> = _state.asStateFlow()
    val value get() = _state.value

    private fun load() = AppSettings(
        arriveLeadSec = sp.getInt("arriveLeadSec", 60),
        boardLeadSec = sp.getInt("boardLeadSec", 60),
        lockScreenPush = sp.getBoolean("lockScreenPush", true),
        islandFlash = sp.getBoolean("islandFlash", true),
        island = sp.getBoolean("island", true),
        alertStyle = runCatching { AlertStyle.valueOf(sp.getString("alertStyle", null)!!) }.getOrDefault(AlertStyle.AUTO),
        autoCalibrate = sp.getBoolean("autoCalibrate", true),
        autoDetect = sp.getBoolean("autoDetect", true),
        soundAlert = sp.getBoolean("soundAlert", false),
        soundStyle = runCatching { SoundStyle.valueOf(sp.getString("soundStyle", null)!!) }.getOrDefault(SoundStyle.BEEP_AND_VOICE),
        soundHeadsetOnly = sp.getBoolean("soundHeadsetOnly", true),
        sleepMode = sp.getBoolean("sleepMode", false),
        cityId = sp.getString("cityId", "beijing")!!,
        cityAuto = sp.getBoolean("cityAuto", true),
        amFrom = sp.getInt("amFrom", 420), amTo = sp.getInt("amTo", 600),
        pmFrom = sp.getInt("pmFrom", 1020), pmTo = sp.getInt("pmTo", 1260),
        lastTrainAlert = sp.getBoolean("lastTrainAlert", true),
    )

    fun update(f: (AppSettings) -> AppSettings) {
        val s = f(_state.value)
        sp.edit().putInt("arriveLeadSec", s.arriveLeadSec).putInt("boardLeadSec", s.boardLeadSec)
            .putBoolean("lockScreenPush", s.lockScreenPush).putBoolean("islandFlash", s.islandFlash)
            .putBoolean("island", s.island).putString("alertStyle", s.alertStyle.name).putBoolean("autoCalibrate", s.autoCalibrate)
            .putBoolean("autoDetect", s.autoDetect)
            .putBoolean("soundAlert", s.soundAlert).putString("soundStyle", s.soundStyle.name)
            .putBoolean("soundHeadsetOnly", s.soundHeadsetOnly).putBoolean("sleepMode", s.sleepMode)
            .putString("cityId", s.cityId).putBoolean("cityAuto", s.cityAuto)
            .putInt("amFrom", s.amFrom).putInt("amTo", s.amTo).putInt("pmFrom", s.pmFrom).putInt("pmTo", s.pmTo)
            .putBoolean("lastTrainAlert", s.lastTrainAlert).apply()
        _state.value = s
    }
}

/** 30 秒 / 1 分钟 / 2 分钟 */
fun leadLabel(sec: Int): String = if (sec < 60) "${sec} 秒" else "${sec / 60} 分钟"
