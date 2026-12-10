package com.dididi.subway.trip

import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.dididi.subway.MainActivity
import com.dididi.subway.R
import com.dididi.subway.app
import com.dididi.subway.data.AppSettings
import com.dididi.subway.data.CommuteRoute
import com.dididi.subway.domain.commute.CommuteTimes
import com.dididi.subway.domain.route.RoutePlan
import com.dididi.subway.trip.notify.IslandNotifier
import com.dididi.subway.ui.common.formatClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * 日常路线的后台能力：出门提醒、末班车提醒（AlarmManager），以及长按桌面图标的路线快捷方式。
 * 路线或相关设置变化、开机、每次提醒触发后都调用 [refresh] 重排。
 */
object CommuteAlarms {
    const val ACTION_START_ROUTE = "com.dididi.subway.START_ROUTE"
    const val EXTRA_ROUTE_ID = "routeId"
    private const val TAG = "CommuteAlarms"
    private const val TYPE_LEAVE = "leave"
    private const val TYPE_LAST = "last"
    private const val PREFS = "commute_alarms"
    private val lock = Mutex()

    /** 按路线和设置重排所有提醒，并更新桌面快捷方式。 */
    suspend fun refresh(ctx: Context, routes: List<CommuteRoute>, s: AppSettings) = lock.withLock {
        val a = ctx.app
        val am = ctx.getSystemService(AlarmManager::class.java)
        val sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        sp.getStringSet("codes", emptySet())!!.forEach { am.cancel(alarmIntent(ctx, it.toInt(), 0, "", 0)) }
        val now = LocalDateTime.now()
        val codes = mutableSetOf<String>()
        for (r in routes) {
            runCatching {
                CommuteTimes.nextLeaveReminder(r, s, a.clock, now)?.let { at ->
                    val code = code(r, 0); schedule(ctx, am, code, at, r.id, TYPE_LEAVE, 0); codes += "$code"
                }
                CommuteTimes.nextLastTrainAlerts(r, s, a.clock, a.planner(r.city), now).forEachIndexed { i, al ->
                    val code = code(r, 1 + i); schedule(ctx, am, code, al.at, r.id, TYPE_LAST, al.leadMinutes); codes += "$code"
                }
            }.onFailure { Log.w(TAG, "route ${r.id}", it) }
        }
        sp.edit().putStringSet("codes", codes).apply()
        updateShortcuts(ctx, routes, s.cityId)
    }

    /** 记下最近一次行程，当天已坐过这条下班路线就不再提醒末班车。 */
    fun recordTrip(ctx: Context, t: Trip) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("lastTrip", "${t.date}|${t.city}|${t.destination}").apply()
    }

    private fun tookRouteToday(ctx: Context, r: CommuteRoute, serviceDate: LocalDate): Boolean =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("lastTrip", null) == "$serviceDate|${r.city}|${r.toStation}"

    /** 提醒触发：按此刻重新推算后发通知。已在行程中则不打扰。 */
    fun fire(ctx: Context, r: CommuteRoute, type: String?) {
        val a = ctx.app
        if (a.trips.trip.value != null) return
        val st = a.clock.serviceTime(LocalDateTime.now())
        val day = a.clock.dayType(st.date)
        val tt = a.timetable(r.city)
        val planner = a.planner(r.city)
        fun n(id: String) = tt.stationById[id]?.name ?: id
        fun lines(p: RoutePlan) = p.legs.joinToString("→") { it.line.name }
        val walk = r.walkMinutes
        val (title, text) = when (type) {
            TYPE_LEAVE -> {
                val opts = CommuteTimes.leaveOptions(planner, r.fromStation, r.toStation, st.minutes, walk, day, st.date)
                val p = opts.firstOrNull() ?: return
                "${r.name} · ${formatClock(p.departMinutes - walk)} 出门" to buildString {
                    append("走 $walk 分钟到${n(r.fromStation)}，赶 ${formatClock(p.departMinutes)} 的${lines(p)}")
                    if (p.estimated) append("（按发车间隔估算）")
                    append("，约 ${formatClock(p.arriveMinutes)} 到${n(r.toStation)}")
                    opts.getOrNull(1)?.let { append("。晚一班：${formatClock(it.departMinutes - walk)} 出门") }
                }
            }
            TYPE_LAST -> {
                if (tookRouteToday(ctx, r, st.date)) return
                val last = CommuteTimes.lastPlan(planner, r.fromStation, r.toStation, st.minutes, day, st.date) ?: return
                val leave = last.departMinutes - walk
                val left = (leave - st.minutes).toInt()
                if (left < 0) return
                val head = if (walk > 0) "${formatClock(leave)} 前出门" else "${formatClock(last.departMinutes)} 前到${n(r.fromStation)}"
                "${r.name}末班车：$head" to
                    "${n(r.fromStation)} ${formatClock(last.departMinutes)} 发车（${lines(last)}），还剩 $left 分钟" +
                    (if (walk > 0) "，已算上步行 $walk 分钟" else "")
            }
            else -> return
        }
        // 点通知本身就开始这条路线（HyperOS 会收起这类通知的按钮，单靠「出发」按钮点不到）
        val start = startRouteIntent(ctx, r.id)
        IslandNotifier(ctx).commute(notifId(r, type), title, text, start, start)
    }

    /** 开始这条路线后，收起它的出门/末班车通知。 */
    fun cancelNotifications(ctx: Context, r: CommuteRoute) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.cancel(notifId(r, TYPE_LEAVE)); nm.cancel(notifId(r, TYPE_LAST))
    }

    fun startRouteIntent(ctx: Context, routeId: Long): PendingIntent = PendingIntent.getActivity(
        ctx, 6000 + (routeId % 5000).toInt(), routeIntent(ctx, routeId).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun routeIntent(ctx: Context, routeId: Long) =
        Intent(ctx, MainActivity::class.java).setAction(ACTION_START_ROUTE).putExtra(EXTRA_ROUTE_ID, routeId)

    private fun notifId(r: CommuteRoute, type: String?) = 4000 + (r.id % 5000).toInt() * 2 + if (type == TYPE_LEAVE) 0 else 1

    private fun code(r: CommuteRoute, k: Int) = 5000 + (r.id % 5000).toInt() * 4 + k

    private fun schedule(ctx: Context, am: AlarmManager, code: Int, at: LocalDateTime, routeId: Long, type: String, lead: Int) {
        val ms = at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val pi = alarmIntent(ctx, code, routeId, type, lead)
        if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ms, pi)
        else am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ms, pi)
        Log.d(TAG, "route $routeId $type-$lead at $at")
    }

    private fun alarmIntent(ctx: Context, code: Int, routeId: Long, type: String, lead: Int): PendingIntent = PendingIntent.getBroadcast(
        ctx, code,
        Intent(ctx, CommuteAlarmReceiver::class.java).putExtra(EXTRA_ROUTE_ID, routeId).putExtra("type", type).putExtra("lead", lead),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** 长按桌面图标：当前城市的路线优先，上班、下班、常用依次排。内容没变时不重设（后台调用有频率限制）。 */
    private fun updateShortcuts(ctx: Context, routes: List<CommuteRoute>, cityId: String) {
        val max = ShortcutManagerCompat.getMaxShortcutCountPerActivity(ctx).coerceIn(1, 4)
        val order = listOf(CommuteRoute.KIND_AM, CommuteRoute.KIND_PM, CommuteRoute.KIND_CUSTOM)
        val picked = routes.sortedWith(compareBy({ it.city != cityId }, { order.indexOf(it.kind) }, { it.activeFrom })).take(max)
        val items = picked.map { r ->
            val tt = ctx.app.timetable(r.city)
            Triple(r, r.name.ifBlank { "路线" }, "${r.name}：${tt.stationById[r.fromStation]?.name} → ${tt.stationById[r.toStation]?.name}")
        }
        val signature = items.joinToString(";") { (r, s, l) -> "${r.id}|$s|$l" }
        val sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (sp.getString("shortcuts", null) == signature) return
        runCatching {
            ShortcutManagerCompat.setDynamicShortcuts(ctx, items.mapIndexed { i, (r, short, long) ->
                ShortcutInfoCompat.Builder(ctx, "route_${r.id}")
                    .setShortLabel(short).setLongLabel(long)
                    .setIcon(IconCompat.createWithResource(ctx, R.drawable.ic_subway_color))
                    .setIntent(routeIntent(ctx, r.id))
                    .setRank(i)
                    .build()
            })
            sp.edit().putString("shortcuts", signature).apply()
        }.onFailure { Log.w(TAG, "shortcuts", it) }
    }
}

/** 出门 / 末班车提醒的闹钟。 */
class CommuteAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        val a = context.app
        CoroutineScope(Dispatchers.Default).launch {
            try {
                a.db.commuteDao().byId(intent.getLongExtra(CommuteAlarms.EXTRA_ROUTE_ID, -1))
                    ?.let { CommuteAlarms.fire(context, it, intent.getStringExtra("type")) }
                CommuteAlarms.refresh(context, a.db.commuteDao().list(), a.settings.value)
            } finally { pending.finish() }
        }
    }
}

/** 开机或 App 更新后闹钟会丢，重排一次。 */
class CommuteBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val pending = goAsync()
        val a = context.app
        CoroutineScope(Dispatchers.Default).launch {
            try { CommuteAlarms.refresh(context, a.db.commuteDao().list(), a.settings.value) } finally { pending.finish() }
        }
    }
}
