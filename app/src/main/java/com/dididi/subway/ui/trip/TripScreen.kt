package com.dididi.subway.ui.trip

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.dididi.subway.app
import com.dididi.subway.data.Timetable
import com.dididi.subway.domain.eta.TripEstimator
import com.dididi.subway.trip.Trip
import com.dididi.subway.trip.TripLogic
import com.dididi.subway.trip.TripPhase
import com.dididi.subway.trip.TripStarter
import com.dididi.subway.ui.common.*
import com.dididi.subway.ui.theme.D
import com.dididi.subway.ui.theme.DType
import com.dididi.subway.ui.theme.Motion
import com.dididi.subway.ui.theme.reducedMotion
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDateTime

@Composable
fun TripScreen(modifier: Modifier) {
    val ctx = LocalContext.current
    val app = ctx.app
    val trip by app.trips.trip.collectAsState()
    val tt = app.timetable(trip?.city ?: app.cityId)
    var now by remember { mutableStateOf(LocalDateTime.now()) }
    var picking by remember { mutableStateOf(false) }
    var confirmEnd by remember { mutableStateOf(false) }
    val snack = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val hf = LocalHapticFeedback.current
    LaunchedEffect(Unit) { while (true) { now = LocalDateTime.now(); delay(1000) } }

    val t = trip
    if (t == null) { EmptyTrip(modifier); return }
    val nowMin = app.clock.serviceTime(now).minutes
    val phase = TripLogic.phase(t, nowMin)
    fun toast(msg: String) = scope.launch { snack.currentSnackbarData?.dismiss(); snack.showSnackbar(msg, withDismissAction = true) }

    Box(modifier.fillMaxSize().background(D.colors.bg)) {
        LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 120.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item(key = "hero") { Hero(tt, t, phase, nowMin) }
            item(key = "notify") { com.dididi.subway.ui.common.NotifyGuideCard() }
            item(key = "hint") { PowerHint() }
            t.legs.forEachIndexed { li, leg ->
                if (li > 0) item(key = "walk$li") {
                    val walk = tt.transferWalkSeconds(leg.fromStation, t.legs[li - 1].line.id, leg.line.id) / 60
                    Row(Modifier.padding(horizontal = 18.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.AutoMirrored.Filled.DirectionsWalk, null, tint = D.colors.textSecondary, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("换乘 ${leg.line.name} · 步行约 $walk 分钟", style = DType.caption, color = D.colors.textSecondary)
                    }
                }
                item(key = "leg$li") {
                    val stops = TripEstimator.stops(leg.line, leg.forward, leg.fromStation, leg.toStation, leg.departMinutes, t.day, leg.trainCode)
                    DCard(padding = 0.dp) {
                        Row(Modifier.padding(start = 18.dp, end = 18.dp, top = 16.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            LineBadge(leg.line); Spacer(Modifier.width(8.dp))
                            Text(leg.line.direction(leg.forward)?.name ?: "", style = DType.caption, color = D.colors.textSecondary, modifier = Modifier.weight(1f))
                            Text(
                                when {
                                    leg.estimated -> "${leg.interval?.let { "${it}一班 · " } ?: ""}按官方间隔估算"
                                    leg.trainCode != null -> "${leg.trainCode} · ${formatClock(leg.departMinutes)} 发车"
                                    else -> "${formatClock(leg.departMinutes)} 发车"
                                },
                                style = DType.caption, color = D.colors.textSecondary,
                            )
                        }
                        stops.forEachIndexed { i, s ->
                            StopRow(
                                name = tt.stationById[s.stationId]?.name ?: s.stationId,
                                time = (if (leg.estimated) "约 " else "") + formatClock(s.minutes),
                                color = leg.line.composeColor(),
                                first = i == 0, last = i == stops.lastIndex,
                                passed = s.minutes <= nowMin,
                                current = phase is TripPhase.Riding && phase.legIndex == li && phase.nextStop?.stationId == s.stationId,
                                end = i == stops.lastIndex,
                                calibrated = s.stationId in t.calibrated,
                            ) {
                                hf.performHapticFeedback(HapticFeedbackType.Confirm)
                                app.trips.update { TripLogic.confirmStop(it, li, s.stationId, nowMin) }
                                toast("已按 ${tt.stationById[s.stationId]?.name} 到站校准")
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                    }
                }
            }
            item(key = "tip") {
                Text("车到站时点一下车站，可以用实际时间校准后面的预计时间", style = DType.caption, color = D.colors.textTertiary,
                    modifier = Modifier.padding(horizontal = 8.dp))
            }
        }

        // 底部操作栏
        Row(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(D.colors.bg).padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val missable = TripLogic.missableLeg(t, phase)
            fun nextTrain() {
                if (TripStarter.nextTrain(ctx)) {
                    val p = app.trips.trip.value?.let { TripLogic.phase(it, nowMin) }
                    toast((p as? TripPhase.Waiting)?.let { "改坐下一班 · ${formatClock(it.leg.departMinutes)} 发车" } ?: "已改坐下一班")
                } else toast("已经没有后续班次了")
            }
            if (phase is TripPhase.Waiting) {
                DButton("已上车", haptic = true, color = phase.leg.line.composeColor(), modifier = Modifier.weight(1f),
                    onClick = { app.trips.update { TripLogic.boardNow(it, phase.legIndex, nowMin) }; toast("开始计时，祝一路顺利") })
                DButton("下一班", kind = BtnKind.Secondary, haptic = true, onClick = { nextTrain() })
            } else if (missable != null) {
                DButton("没赶上", kind = BtnKind.Secondary, haptic = true, modifier = Modifier.weight(1f), onClick = { nextTrain() })
            }
            DButton(if (phase is TripPhase.Waiting) "改终点" else "改目的地", kind = BtnKind.Secondary,
                modifier = if (phase is TripPhase.Waiting) Modifier else Modifier.weight(1f), onClick = { picking = true })
            // 按钮多时"结束"用图标，省出宽度
            Box(Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(D.colors.chip).pressable { confirmEnd = true },
                contentAlignment = Alignment.Center) { Icon(Icons.Default.Close, "结束行程", tint = D.colors.text) }
        }
        SnackbarHost(snack, Modifier.align(Alignment.BottomCenter).padding(bottom = 76.dp))
    }

    if (picking) StationPickerDialog(tt, "去哪站", { picking = false }) { s ->
        picking = false
        if (TripStarter.changeDestination(ctx, s.id)) toast("目的地改为 ${s.name}") else toast("无法规划到 ${s.name}")
    }
    if (confirmEnd) AlertDialog(
        onDismissRequest = { confirmEnd = false },
        containerColor = D.colors.card,
        title = { Text("结束行程？", style = DType.station) },
        text = { Text("灵动岛和到站提醒会一起关闭。", style = DType.body, color = D.colors.textSecondary) },
        confirmButton = { DButton("结束行程", color = D.colors.danger, onClick = { confirmEnd = false; app.trips.set(null) }) },
        dismissButton = { DButton("继续", kind = BtnKind.Ghost, onClick = { confirmEnd = false }) },
    )
}

@Composable
private fun Hero(tt: Timetable, t: Trip, phase: TripPhase, nowMin: Double) {
    val (title, sub) = TripLogic.describe(tt, phase, t)
    val leg = when (phase) { is TripPhase.Waiting -> phase.leg; is TripPhase.Riding -> phase.leg; is TripPhase.Arrived -> t.legs.last() }
    val lc = leg.line.composeColor()
    val label = when (phase) {
        is TripPhase.Waiting -> if (phase.legIndex == 0) "等车中" else "换乘中"
        is TripPhase.Riding -> "车上"
        is TripPhase.Arrived -> "已到达"
    }
    // 进度：本阶段已过时间占比（车上 = 发车→到站；等车 = 开始等车前 10 分钟→发车）
    val start = if (phase is TripPhase.Riding) leg.departMinutes else phase.targetMinutes - 10
    val target = ((nowMin - start) / (phase.targetMinutes - start).coerceAtLeast(0.1)).toFloat().coerceIn(0f, 1f)
    val reduced = reducedMotion()
    val progress by animateFloatAsState(target, tween(if (reduced) 0 else 600, easing = Motion.EaseOut), label = "progress")

    DCard(padding = 20.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(lc)); Spacer(Modifier.width(8.dp))
            Text(label, style = DType.caption.copy(fontWeight = FontWeight.SemiBold), color = D.colors.textSecondary)
            Spacer(Modifier.weight(1f)); SleepToggle(); Spacer(Modifier.width(8.dp)); LineBadge(leg.line)
        }
        Spacer(Modifier.height(10.dp))
        if (phase is TripPhase.Arrived) Text("到了", style = DType.countdownXL, color = D.colors.text)
        else if (phase is TripPhase.Waiting && phase.leg.estimated)
            // 只有官方间隔：不倒计时，显示间隔
            Text(phase.leg.interval?.let { "${it}一班" } ?: "等车中", style = DType.countdownXL.copy(fontSize = DType.countdownXL.fontSize * 0.6f), color = D.colors.text)
        else Countdown(phase.targetMinutes - nowMin, style = DType.countdownXL, urgentColor = D.colors.danger)
        Spacer(Modifier.height(6.dp))
        Text(title, style = DType.station, color = D.colors.text)
        Text(sub, style = DType.caption, color = D.colors.textSecondary)
        if (leg.estimated && phase !is TripPhase.Arrived) Text(
            if (phase is TripPhase.Waiting) "上车后点“已上车”，按官方间隔估算到站" else "到站时间按官方间隔估算",
            style = DType.micro, color = D.colors.textTertiary,
        )
        Spacer(Modifier.height(16.dp))
        Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(D.colors.chip)) {
            Box(Modifier.fillMaxWidth(progress).fillMaxHeight().clip(RoundedCornerShape(3.dp)).background(lc))
        }
    }
}

/** 睡眠模式快捷开关：与设置页同一项，亮起表示到站前会持续叫醒。 */
@Composable
private fun SleepToggle() {
    val store = LocalContext.current.app.settings
    val s by store.state.collectAsState()
    val on = s.sleepMode
    Text(
        if (on) "😴 睡眠中" else "😴 睡眠",
        style = DType.micro, color = if (on) D.colors.onAccent else D.colors.textSecondary,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(if (on) D.colors.accent else D.colors.chip)
            .pressable { store.update { it.copy(sleepMode = !on) } }.padding(horizontal = 10.dp, vertical = 5.dp),
    )
}

@Composable
private fun StopRow(
    name: String, time: String, color: Color, first: Boolean, last: Boolean,
    passed: Boolean, current: Boolean, end: Boolean, calibrated: Boolean = false, onClick: () -> Unit,
) {
    val faded = if (passed) D.colors.textTertiary else D.colors.text
    Row(Modifier.fillMaxWidth().height(46.dp).pressable(onClick).padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(20.dp).fillMaxHeight(), contentAlignment = Alignment.Center) {
            Column(Modifier.fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                val lineCol = if (passed) color.copy(alpha = 0.3f) else color
                Box(Modifier.width(4.dp).weight(1f).background(if (first) Color.Transparent else lineCol))
                Box(Modifier.width(4.dp).weight(1f).background(if (last) Color.Transparent else lineCol))
            }
            val big = first || end || current
            Box(Modifier.size(if (big) 16.dp else 10.dp).clip(CircleShape).background(D.colors.card))
            Box(Modifier.size(if (big) 10.dp else 6.dp).clip(CircleShape).background(if (current) D.colors.text else if (passed) color.copy(alpha = 0.4f) else color))
        }
        Spacer(Modifier.width(14.dp))
        Text(name, style = if (end || current) DType.body.copy(fontWeight = FontWeight.Bold) else DType.body, color = faded, modifier = Modifier.weight(1f))
        if (current) { Pill("下一站"); Spacer(Modifier.width(8.dp)) }
        if (calibrated) { Pill("已校准"); Spacer(Modifier.width(8.dp)) }
        Text(time, style = DType.caption, color = if (passed) D.colors.textTertiary else D.colors.textSecondary)
    }
}

@Composable
private fun EmptyTrip(modifier: Modifier) {
    Column(modifier.fillMaxSize().background(D.colors.bg).padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Text("还没有进行中的行程", style = DType.station, color = D.colors.text)
        Spacer(Modifier.height(6.dp))
        Text("在「附近」点等车，或从「日常路线」一键出发", style = DType.caption, color = D.colors.textSecondary)
    }
}

/** 小米会限制后台：可关闭的引导卡，只在需要时出现。 */
@Composable
private fun PowerHint() {
    val ctx = LocalContext.current
    var dismissed by remember { mutableStateOf(false) }
    val pm = ctx.getSystemService(android.os.PowerManager::class.java)
    val am = ctx.getSystemService(android.app.AlarmManager::class.java)
    val needBattery = !pm.isIgnoringBatteryOptimizations(ctx.packageName)
    val needAlarm = Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()
    if (dismissed || (!needBattery && !needAlarm)) return
    DCard {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Text("让提醒更准时", style = DType.body.copy(fontWeight = FontWeight.SemiBold), color = D.colors.text)
                Text("锁屏后系统可能延迟提醒。建议关闭省电限制，并在小米设置里允许自启动。", style = DType.caption, color = D.colors.textSecondary)
            }
            IconButton(onClick = { dismissed = true }, modifier = Modifier.size(32.dp)) { Icon(Icons.Default.Close, "关闭", tint = D.colors.textTertiary) }
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (needBattery) DButton("关闭省电限制", kind = BtnKind.Secondary, onClick = {
                ctx.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}")))
            })
            if (needAlarm) DButton("允许精确闹钟", kind = BtnKind.Secondary, onClick = {
                ctx.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${ctx.packageName}")))
            })
        }
    }
}
