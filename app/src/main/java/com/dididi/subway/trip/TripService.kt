package com.dididi.subway.trip

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.dididi.subway.MainActivity
import com.dididi.subway.app
import com.dididi.subway.trip.notify.IslandContent
import com.dididi.subway.trip.notify.IslandNotifier
import com.dididi.subway.trip.notify.IslandText
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import com.dididi.subway.data.AppSettings
import com.dididi.subway.data.leadLabel
import kotlinx.coroutines.launch
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * 行程前台服务：每 15 秒刷新一次常驻通知（倒计时由系统 Chronometer 自己走，不需要高频刷新），
 * 阶段变化时立刻刷新，并用 AlarmManager 定好到站提醒，防止进程被杀后漏提醒。
 */
class TripService : LifecycleService() {

    private lateinit var notifier: IslandNotifier
    private var ticker: Job? = null

    override fun onCreate() {
        super.onCreate()
        notifier = IslandNotifier(this)
        lifecycleScope.launch {
            combine(app.trips.trip, app.settings.state) { t, st -> t to st }.collectLatest { (trip, settings) ->
                if (trip == null) { cancelAlarms(); stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); return@collectLatest }
                scheduleAlarms(trip, settings)
                var frame = 0
                while (true) {
                    val now = app.clock.serviceTime(LocalDateTime.now()).minutes
                    val phase = TripLogic.phase(trip, now)
                    val alert = IslandText.alertWindow(phase, now, settings.arriveLeadSec, settings.boardLeadSec)
                    // 提醒时刻：每秒刷新，图标"亮亮亮暗"闪烁模拟滴·滴·滴；关闭闪烁或系统减少动态效果时常亮
                    val steady = !settings.islandFlash || reducedMotion()
                    val done = render(trip, alertIcon = alert && (steady || frame % 4 != 3))
                    if (done && !alert) { delay(60_000); app.trips.set(null); return@collectLatest }
                    frame++
                    val left = phase.targetMinutes - now
                    delay(if (alert) 1_000 else if (left < 2) 5_000 else 15_000)
                }
            }
        }
    }

    private fun reducedMotion() =
        android.provider.Settings.Global.getFloat(contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.action == ACTION_STOP) app.trips.set(null)
        return START_NOT_STICKY
    }

    /** 返回 true 表示行程已结束。 */
    private fun render(trip: Trip, alertIcon: Boolean): Boolean {
        val tt = app.timetable(trip.city)
        val now = app.clock.serviceTime(LocalDateTime.now()).minutes
        val phase = TripLogic.phase(trip, now)
        val (title, text0) = TripLogic.describe(tt, phase, trip)
        val text = if (phase is TripPhase.Arrived) text0 else "$text0 · 预计 ${clock(trip.legs.last().arriveMinutes)} 到达"
        val journey = Journey.of(trip)
        val leg = when (phase) {
            is TripPhase.Waiting -> phase.leg
            is TripPhase.Riding -> phase.leg
            is TripPhase.Arrived -> trip.legs.last()
        }
        val start = when (phase) { is TripPhase.Riding -> leg.departMinutes; else -> trip.legs.first().departMinutes - 10 }
        val total = (phase.targetMinutes - start).coerceAtLeast(0.1)
        val progress = (((now - start) / total) * 100).toInt().coerceIn(0, 100)
        val content = IslandContent(
            title = title, text = text,
            shortText = IslandText.short(phase, trip, now),
            targetEpochMs = epoch(trip, phase.targetMinutes),
            startEpochMs = epoch(trip, start),
            lineColor = IslandNotifier.parseColor(leg.line.color),
            progress = progress,
            segments = journey.segments,
            points = journey.points,
            journeyProgress = journey.progressAt(now),
            alertIcon = alertIcon,
        )
        val n = notifier.build(content, openApp(this))
        if (Build.VERSION.SDK_INT >= 34) startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(NOTIF_ID, n)
        return phase is TripPhase.Arrived
    }

    private fun clock(min: Double): String { val m = min.toInt() % 1440; return "%d:%02d".format(m / 60, m % 60) }

    /** 整个行程的进度条：从第一段发车到最后到站，按秒计；每段乘车（含之前的换乘等待）一个分段。 */
    private class Journey(val start: Double, val segments: List<Pair<Int, Int>>, val points: List<Int>) {
        fun progressAt(now: Double) = ((now - start) * 60).toInt().coerceIn(0, segments.sumOf { it.first })
        companion object {
            fun of(trip: Trip): Journey {
                val start = trip.legs.first().departMinutes
                var cursor = start
                val segs = trip.legs.map { leg ->
                    val len = ((leg.arriveMinutes - cursor) * 60).toInt().coerceAtLeast(1)
                    cursor = leg.arriveMinutes
                    len to IslandNotifier.parseColor(leg.line.color)
                }
                val points = segs.runningFold(0) { acc, s -> acc + s.first }.drop(1)
                return Journey(start, segs, points)
            }
        }
    }

    private fun epoch(trip: Trip, minutes: Double): Long =
        app.clock.toDateTime(trip.date, minutes).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    /** 每段乘车：到站前 N 秒提醒（换乘站提示换乘）；等车：进站前 N 秒提醒。N 来自设置。 */
    private fun scheduleAlarms(trip: Trip, settings: AppSettings) {
        cancelAlarms()
        val am = getSystemService(AlarmManager::class.java)
        val tt = app.timetable(trip.city)
        val eta = "预计 ${clock(trip.legs.last().arriveMinutes)} 到达"
        trip.legs.forEachIndexed { i, leg ->
            val last = i == trip.legs.lastIndex
            val station = tt.stationById[leg.toStation]?.name ?: leg.toStation
            val color = IslandNotifier.parseColor(leg.line.color)
            val title = if (last) "快到 $station 了 · 准备下车" else "快到 $station 了 · 下车换乘 ${trip.legs[i + 1].line.name}"
            val arriveAt = epoch(trip, leg.arriveMinutes) - settings.arriveLeadSec * 1000L
            val departAt = epoch(trip, leg.departMinutes) - settings.boardLeadSec * 1000L
            val speech = IslandText.speech(station, if (last) null else trip.legs[i + 1].line.name)
            schedule(am, i * 2, arriveAt, title, "约 ${leadLabel(settings.arriveLeadSec)}后到站 · $eta", color, speech, wake = settings.sleepMode)
            // 按官方间隔估算的上车时刻不是真实班次，不做进站提醒
            if (i !in trip.boarded && !leg.estimated) {
                val from = tt.stationById[leg.fromStation]?.name ?: leg.fromStation
                schedule(am, i * 2 + 1, departAt, "${leg.line.name} 即将进站 · $from", "约 ${leadLabel(settings.boardLeadSec)}后到达 · $eta", color,
                    IslandText.speech(from, boardingLine = leg.line.name))
            }
        }
    }

    private fun schedule(am: AlarmManager, code: Int, atMs: Long, title: String, text: String, color: Int, speech: String, wake: Boolean = false) {
        if (atMs <= System.currentTimeMillis()) return
        val pi = alarmIntent(this, code, title, text, color, speech, wake)
        if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, pi)
        else am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, pi)
    }

    private fun cancelAlarms() {
        val am = getSystemService(AlarmManager::class.java)
        for (code in 0 until 20) am.cancel(alarmIntent(this, code, "", "", 0, ""))
    }

    companion object {
        const val NOTIF_ID = 1001
        const val ACTION_STOP = "com.dididi.subway.STOP_TRIP"

        /** 仅 debug：delayMs 后按真实闹钟路径触发一次到站提醒（wake=true 为睡眠模式叫醒）。 */
        fun debugAlert(ctx: Context, delayMs: Long, wake: Boolean = false) {
            val pi = alarmIntent(ctx, 19, "快到 知春路 了 · 下车换乘 10号线", "约 1 分钟后到站 · 预计 18:20 到达", 0xFFF9E700.toInt(),
                IslandText.speech("知春路", "10号线"), wake)
            ctx.getSystemService(AlarmManager::class.java).setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + delayMs, pi)
        }

        fun start(ctx: Context) = ctx.startForegroundService(Intent(ctx, TripService::class.java))

        fun openApp(ctx: Context): PendingIntent = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        private fun alarmIntent(ctx: Context, code: Int, title: String, text: String, color: Int, speech: String, wake: Boolean = false): PendingIntent =
            PendingIntent.getBroadcast(
                ctx, code,
                Intent(ctx, AlertReceiver::class.java).putExtra("code", code).putExtra("title", title)
                    .putExtra("text", text).putExtra("color", color).putExtra("speech", speech).putExtra("wake", wake),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
    }
}

/** 提醒闹钟：锁屏时发普通推送（手表可同步），亮屏时发高优先级提醒。 */
class AlertReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val title = intent.getStringExtra("title") ?: return
        val text = intent.getStringExtra("text") ?: ""
        val code = intent.getIntExtra("code", 0)
        val notifier = IslandNotifier(context)
        val locked = context.getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked
        if (locked && context.app.settings.value.lockScreenPush)
            notifier.push(PUSH_ID_BASE + code, title, text, intent.getIntExtra("color", 0), TripService.openApp(context))
        else notifier.alert(ALERT_ID_BASE + code, title, text, TripService.openApp(context))
        // 睡眠模式：持续叫醒，替代普通声音提醒
        val speech = intent.getStringExtra("speech")
        val settings = context.app.settings.value
        if (intent.getBooleanExtra("wake", false)) {
            Wake.start(context, title, speech ?: title)
            return
        }
        // 声音提醒：TTS 需要几秒，用 goAsync 撑住接收器
        if (speech != null && settings.soundAlert) {
            val pending = goAsync()
            com.dididi.subway.trip.notify.SoundAlerter.play(context, speech, settings) { pending.finish() }
        }
    }

    companion object {
        const val ALERT_ID_BASE = 2000
        const val PUSH_ID_BASE = 3000
    }
}

/** 睡眠模式叫醒的启动/停止：响铃 + 全屏通知，两者一起收。 */
object Wake {
    fun start(ctx: Context, title: String, speech: String, maxMs: Long = com.dididi.subway.trip.notify.WakeAlarm.MAX_MS) {
        val n = IslandNotifier(ctx)
        n.wake("醒醒！$title", "点「我醒了」停止响铃", TripService.openApp(ctx), stopIntent(ctx))
        com.dididi.subway.trip.notify.WakeAlarm.start(ctx, "醒醒，$speech", maxMs) { n.cancelWake() }
    }

    fun stop() = com.dididi.subway.trip.notify.WakeAlarm.stop()

    fun stopIntent(ctx: Context): PendingIntent = PendingIntent.getBroadcast(
        ctx, 99, Intent(ctx, WakeStopReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}

class WakeStopReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Wake.stop(); IslandNotifier(context).cancelWake()
    }
}
