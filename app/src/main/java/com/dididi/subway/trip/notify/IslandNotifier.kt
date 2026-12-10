package com.dididi.subway.trip.notify

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.graphics.Color
import android.os.Build
import android.provider.Settings
import com.dididi.subway.R
import org.json.JSONObject

/** 灵动岛/常驻通知需要展示的内容。 */
data class IslandContent(
    val title: String,          // 例：在 知春路 下车换乘 10号线
    val text: String,           // 例：下一站 五道口 · 还有 3 站
    val shortText: String,      // 岛上的极简文字，例：13号线
    val targetEpochMs: Long,    // 倒计时目标
    val startEpochMs: Long,     // 本阶段开始，用于进度
    val lineColor: Int,
    val progress: Int,          // 0..100（Android 16 以下的普通进度条）
    /** 整个行程的分段进度条：每段乘车一个分段（长度=秒数，线路色）；换乘站和终点放节点。 */
    val segments: List<Pair<Int, Int>> = emptyList(),
    val points: List<Int> = emptyList(),
    val journeyProgress: Int = 0,
    /** 提醒时刻的"亮"帧：岛图标显示为线路色实心圆。 */
    val alertIcon: Boolean = false,
    /** false：不请求灵动岛 / Live Updates，降级为普通常驻通知。 */
    val island: Boolean = true,
    /** 通知上的操作按钮（文字, 点击意图），最多 3 个；锁屏下不用解锁也能点。 */
    val actions: List<Pair<String, PendingIntent>> = emptyList(),
)

/**
 * 同一条通知同时带上三套信息，系统按自己的能力取用：
 *  1. 小米超级岛 / 焦点通知：extras["miui.focus.param"]（HyperOS）
 *  2. Android 16 Live Updates：ProgressStyle + 请求提升为常驻（Promoted Ongoing）
 *  3. 兜底：倒计时 Chronometer 的普通常驻通知
 */
class IslandNotifier(private val context: Context) {

    private val nm = context.getSystemService(NotificationManager::class.java)

    init {
        nm.createNotificationChannel(NotificationChannel(CH_TRIP, "行程倒计时", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "地铁滴滴滴：灵动岛与常驻通知里的倒计时"
            setSound(null, null); enableVibration(false); setShowBadge(false)
        })
        nm.createNotificationChannel(NotificationChannel(CH_ALERT, "到站提醒", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "地铁滴滴滴：进站、到站、换乘前的提醒"
            enableVibration(true); vibrationPattern = longArrayOf(0, 400, 200, 400, 200, 600)
        })
        nm.createNotificationChannel(NotificationChannel(CH_WAKE, "睡眠模式叫醒", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "地铁滴滴滴：睡眠模式下到站前持续响铃，直到点「我醒了」"
            setSound(null, null); enableVibration(false)   // 声音与振动由 WakeAlarm 负责
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        })
        nm.createNotificationChannel(NotificationChannel(CH_PUSH, "锁屏到站推送", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "地铁滴滴滴：锁屏时推送的到站消息，可同步到手表"
            enableVibration(true); vibrationPattern = longArrayOf(0, 300, 150, 300, 150, 300)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        })
        nm.createNotificationChannel(NotificationChannel(CH_COMMUTE, "出门与末班车提醒", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "地铁滴滴滴：日常路线几点出门能赶上车、下班路线末班车提醒"
            enableVibration(true); vibrationPattern = longArrayOf(0, 300, 150, 300)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        })
        // 「普通通知」形式：默认重要性，有声音振动、锁屏可见、手表可同步，但不弹横幅
        nm.createNotificationChannel(NotificationChannel(CH_MSG, "到站消息（不弹横幅）", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "地铁滴滴滴：提醒形式选「普通通知」时使用"
            enableVibration(true); vibrationPattern = longArrayOf(0, 300, 150, 300, 150, 300)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        })
    }

    fun build(c: IslandContent, contentIntent: PendingIntent): Notification {
        val b = Notification.Builder(context, CH_TRIP)
            .setSmallIcon(R.drawable.ic_stat_dididi)
            .setContentTitle(c.title)
            .setContentText(c.text)
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_NAVIGATION)
            .setColor(c.lineColor)
            .setColorized(false)
            .setShowWhen(true)
            .setWhen(c.targetEpochMs)
            .setUsesChronometer(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
        if (Build.VERSION.SDK_INT >= 24) b.setChronometerCountDown(true)
        c.actions.take(3).forEach { (label, pi) -> b.addAction(Notification.Action.Builder(null, label, pi).build()) }

        // 提醒时刻：岛上的图标换成线路色实心圆（真机验证：HyperOS 岛会保留位图颜色；setColorized 会让岛消失，不能用）
        if (c.island && c.alertIcon) b.setSmallIcon(android.graphics.drawable.Icon.createWithBitmap(alertBitmap(c.lineColor)))
        if (c.island && Build.VERSION.SDK_INT >= 36) {
            b.setShortCriticalText(c.shortText)
            val style = Notification.ProgressStyle()
                .setStyledByProgress(true)
                .setProgressTrackerIcon(android.graphics.drawable.Icon.createWithResource(context, R.drawable.ic_stat_dididi))
            if (c.segments.isNotEmpty()) {
                style.setProgressSegments(c.segments.map { (len, color) -> Notification.ProgressStyle.Segment(len.coerceAtLeast(1)).setColor(color) })
                style.setProgressPoints(c.points.map { Notification.ProgressStyle.Point(it).setColor(android.graphics.Color.WHITE) })
                style.setProgress(c.journeyProgress)
            } else {
                style.setProgressSegments(listOf(Notification.ProgressStyle.Segment(100).setColor(c.lineColor))).setProgress(c.progress)
            }
            b.setStyle(style)
        } else {
            b.setProgress(100, c.progress, false)
        }

        val n = b.build()
        if (!c.island) return n
        // 未经小米授权的应用发焦点参数会 onAuthFailed，所以走 Android 原生 Live Updates：
        // HyperOS 4 会自动把提升为常驻的通知转成超级岛，岛右侧显示 shortCriticalText。
        n.extras.putBoolean(EXTRA_REQUEST_PROMOTED, true)
        if (MI_FOCUS_AUTHORIZED && focusProtocol() > 0) n.extras.putString("miui.focus.param", focusParam(c))
        return n
    }

    fun alert(id: Int, title: String, text: String, contentIntent: PendingIntent) {
        val n = Notification.Builder(context, CH_ALERT)
            .setSmallIcon(R.drawable.ic_stat_dididi)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(contentIntent)
            .setAutoCancel(true)
            .setCategory(Notification.CATEGORY_ALARM)
            .build()
        nm.notify(id, n)
    }

    /** 叫醒通知：全屏意图点亮屏幕，带"我醒了"按钮。 */
    fun wake(title: String, text: String, contentIntent: PendingIntent, stopIntent: PendingIntent) {
        val n = Notification.Builder(context, CH_WAKE)
            .setSmallIcon(R.drawable.ic_stat_dididi)
            .setContentTitle(title)
            .setContentText(text)
            .setCategory(Notification.CATEGORY_ALARM)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setContentIntent(contentIntent)
            .setFullScreenIntent(contentIntent, true)
            .addAction(Notification.Action.Builder(null, "我醒了", stopIntent).build())
            .setDeleteIntent(stopIntent)
            .build()
        nm.notify(WAKE_ID, n)
    }

    fun cancelWake() = nm.cancel(WAKE_ID)

    /** 出门 / 末班车提醒：可清除；contentIntent 一般就是开始这条路线，另带一个「出发」按钮。 */
    fun commute(id: Int, title: String, text: String, contentIntent: PendingIntent, start: PendingIntent?) {
        val b = Notification.Builder(context, CH_COMMUTE)
            .setSmallIcon(R.drawable.ic_stat_dididi)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(contentIntent)
            .setAutoCancel(true)
            .setCategory(Notification.CATEGORY_REMINDER)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
        start?.let { b.addAction(Notification.Action.Builder(null, "出发", it).build()) }
        nm.notify(id, b.build())
    }

    /** 锁屏时的普通推送：可清除、非常驻，手表/手环的通知转发能识别。 */
    fun push(id: Int, title: String, text: String, color: Int, contentIntent: PendingIntent, quiet: Boolean = false) {
        val n = Notification.Builder(context, if (quiet) CH_MSG else CH_PUSH)
            .setSmallIcon(R.drawable.ic_stat_dididi)
            .setContentTitle(title)
            .setContentText(text)
            .setColor(color)
            .setContentIntent(contentIntent)
            .setAutoCancel(true)
            .setCategory(Notification.CATEGORY_REMINDER)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .build()
        nm.notify(id, n)
    }

    /** 提醒用的彩色图标：线路色实心圆 + 白色列车声波。 */
    fun alertBitmap(color: Int, px: Int = 96): android.graphics.Bitmap {
        val bmp = android.graphics.Bitmap.createBitmap(px, px, android.graphics.Bitmap.Config.ARGB_8888)
        val cv = android.graphics.Canvas(bmp)
        cv.drawCircle(px / 2f, px / 2f, px / 2f, android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { this.color = color })
        val d = context.getDrawable(R.drawable.ic_stat_dididi)!!.mutate()
        d.setTint(if (luminance(color) > 0.6) Color.BLACK else Color.WHITE)
        val inset = px / 5; d.setBounds(inset, inset, px - inset, px - inset); d.draw(cv)
        return bmp
    }

    private fun luminance(c: Int) = (0.299 * Color.red(c) + 0.587 * Color.green(c) + 0.114 * Color.blue(c)) / 255

    /** HyperOS 系统设置里的焦点通知协议版本：0 不支持，2 焦点通知，3 及以上支持超级岛。 */
    fun focusProtocol(): Int =
        runCatching { Settings.System.getInt(context.contentResolver, "notification_focus_protocol", 0) }.getOrDefault(0)

    /**
     * 焦点通知 / 超级岛参数。字段参照小米焦点通知 param_v2 与超级岛 param_island 结构，
     * 需要在 HyperOS 4 真机上核对官方文档（dev.mi.com）后再微调。
     */
    private fun focusParam(c: IslandContent): String {
        val timer = JSONObject()
            .put("timerType", -1)                // 倒计时
            .put("timerWhen", c.targetEpochMs)
            .put("timerSystemCurrent", System.currentTimeMillis())
        val v2 = JSONObject()
            .put("protocol", 1)
            .put("business", "subway_trip")
            .put("updatable", true)
            .put("enableFloat", false)
            .put("ticker", c.title)
            .put("aodTitle", c.shortText)
            .put("baseInfo", JSONObject().put("type", 2).put("title", c.title).put("content", c.text))
            .put("chronometerInfo", timer)
            .put("progressInfo", JSONObject().put("progress", c.progress).put("colorProgress", hex(c.lineColor)))
        if (focusProtocol() >= 3) {
            val pic = JSONObject().put("type", 1).put("pic", PIC)
            v2.put("param_island", JSONObject()
                .put("islandProperty", 1)
                .put("bigIslandArea", JSONObject()
                    .put("imageTextInfoLeft", JSONObject().put("type", 1).put("picInfo", pic)
                        .put("textInfo", JSONObject().put("title", c.shortText)))
                    .put("sameWidthDigitInfo", JSONObject().put("timerInfo", timer)))
                .put("smallIslandArea", JSONObject().put("picInfo", pic)))
            v2.put("picInfo", pic)
        }
        return JSONObject().put("param_v2", v2).toString()
    }

    private fun hex(color: Int) = String.format("#%06X", 0xFFFFFF and color)

    companion object {
        /** 在小米开放平台拿到焦点通知授权后改为 true，启用自定义超级岛（带系统级秒级倒计时）。 */
        const val MI_FOCUS_AUTHORIZED = false
        const val PIC = "miui.focus.pic_subway"
        const val CH_TRIP = "trip"
        const val CH_ALERT = "alert"
        const val CH_PUSH = "alert_push"
        const val CH_MSG = "alert_msg"
        const val CH_WAKE = "wake"
        const val CH_COMMUTE = "commute"
        const val WAKE_ID = 1002
        const val EXTRA_REQUEST_PROMOTED = "android.requestPromotedOngoing"
        fun parseColor(s: String) = runCatching { Color.parseColor(s) }.getOrDefault(Color.DKGRAY)
    }
}
