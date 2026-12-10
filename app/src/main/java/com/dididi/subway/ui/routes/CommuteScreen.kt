package com.dididi.subway.ui.routes

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dididi.subway.app
import com.dididi.subway.data.CommuteRoute
import com.dididi.subway.data.Station
import com.dididi.subway.domain.commute.CommuteTimes
import com.dididi.subway.trip.TripStarter
import com.dididi.subway.ui.common.*
import com.dididi.subway.ui.theme.D
import com.dididi.subway.ui.theme.DType
import kotlinx.coroutines.launch
import java.time.LocalDateTime

/** 当前时间是否落在路线的生效时段（星期 + 时段），用于首页置顶。 */
fun CommuteRoute.isActiveNow(now: LocalDateTime, s: com.dididi.subway.data.AppSettings, clock: com.dididi.subway.domain.eta.ServiceClock): Boolean =
    isActiveAt(now.dayOfWeek, clock.dayType(now.toLocalDate()), now.hour * 60 + now.minute, s)

@Composable
fun CommuteScreen(modifier: Modifier) {
    val ctx = LocalContext.current
    val app = ctx.app
    val city = app.settings.state.collectAsStateWithLifecycle().value.cityId
    val tt = app.timetable(city)
    val dao = app.db.commuteDao()
    val routes by remember(city) { dao.all(city) }.collectAsStateWithLifecycle(emptyList())
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    var editing by remember { mutableStateOf(false) }

    Box(modifier.fillMaxSize().background(D.colors.bg)) {
        LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 100.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item(key = "h") {
                Column(Modifier.padding(start = 4.dp, bottom = 4.dp)) {
                    Text("日常路线", style = DType.title, color = D.colors.text)
                    Text("生效时段内会置顶到「附近」，一键出发；长按桌面图标也能直接出发", style = DType.caption, color = D.colors.textSecondary)
                }
            }
            if (routes.isEmpty()) item(key = "empty") {
                DCard(padding = 24.dp) {
                    Text("还没有路线", style = DType.station, color = D.colors.text)
                    Spacer(Modifier.height(4.dp))
                    Text("添加上班、下班路线，每天出门打开就能出发。", style = DType.caption, color = D.colors.textSecondary)
                }
            }
            itemsIndexed(routes, key = { _, r -> r.id }) { i, r ->
                RouteCard(r, Modifier.staggerIn(i), onDelete = {
                    scope.launch {
                        dao.delete(r)
                        snack.currentSnackbarData?.dismiss()
                        val res = snack.showSnackbar("已删除「${r.name}」", actionLabel = "撤销", duration = SnackbarDuration.Short)
                        if (res == SnackbarResult.ActionPerformed) dao.upsert(r)
                    }
                })
            }
        }
        DButton("添加路线", haptic = true, modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp), onClick = { editing = true })
        SnackbarHost(snack, Modifier.align(Alignment.BottomCenter).padding(bottom = 76.dp))
    }
    if (editing) EditRouteSheet(onDismiss = { editing = false }) { r -> scope.launch { dao.upsert(r) }; editing = false }
}

@Composable
private fun RouteCard(r: CommuteRoute, modifier: Modifier, onDelete: () -> Unit) {
    val ctx = LocalContext.current
    val app = ctx.app
    val tt = app.timetable(r.city)
    val plan = remember(r.id, r.fromStation, r.toStation) {
        val st = app.clock.serviceTime(LocalDateTime.now())
        app.planner(r.city).plan(r.fromStation, r.toStation, st.minutes, app.clock.dayType(st.date), st.date)
    }
    val settings by app.settings.state.collectAsStateWithLifecycle()
    DCard(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(r.name, style = DType.caption.copy(fontWeight = FontWeight.SemiBold), color = D.colors.textSecondary)
            Spacer(Modifier.width(8.dp))
            val (wf, wt) = r.window(settings)
            Pill("${days(r.activeDays)} ${span(wf, wt)}")
            if (r.kind != CommuteRoute.KIND_CUSTOM) {
                var showSettings by remember { mutableStateOf(false) }
                if (showSettings) com.dididi.subway.ui.settings.SettingsSheet { showSettings = false }
                Text("改时间", style = DType.micro, color = D.colors.textTertiary,
                    modifier = Modifier.clip(RoundedCornerShape(50)).pressable { showSettings = true }.padding(horizontal = 8.dp, vertical = 4.dp))
            }
            Spacer(Modifier.weight(1f))
            IconButton(onClick = onDelete, modifier = Modifier.size(32.dp)) { Icon(Icons.Outlined.Delete, "删除", tint = D.colors.textTertiary) }
        }
        Text("${tt.stationById[r.fromStation]?.name} → ${tt.stationById[r.toStation]?.name}", style = DType.station, color = D.colors.text)
        if (r.kind != CommuteRoute.KIND_CUSTOM) ReminderRow(r, settings)
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                plan?.legs?.forEach { LineBadge(it.line) }
                Text(
                    plan?.let { "  约 ${(it.arriveMinutes - it.departMinutes).toInt()} 分钟" + (if (it.transferCount > 0) " · 换乘 ${it.transferCount} 次" else "") + (if (it.estimated) " · 含间隔估算" else "") } ?: "  当前时段无车",
                    style = DType.caption, color = D.colors.textSecondary,
                )
            }
            DButton("出发", haptic = true, onClick = {
                if (!TripStarter.startRoute(ctx, r.fromStation, r.toStation))
                    Toast.makeText(ctx, "当前时段没有可用车次", Toast.LENGTH_SHORT).show()
            })
        }
    }
}

/** 上班/下班路线：出门提醒（点击设置步行时间）；下班路线另显示今晚末班。 */
@Composable
private fun ReminderRow(r: CommuteRoute, s: com.dididi.subway.data.AppSettings) {
    val app = LocalContext.current.app
    val scope = rememberCoroutineScope()
    var picking by remember { mutableStateOf(false) }
    val st = app.clock.serviceTime(LocalDateTime.now())
    val last = if (r.kind == CommuteRoute.KIND_PM && s.lastTrainAlert) remember(r.id, r.fromStation, r.toStation, st.date, st.minutes.toInt() / 10) {
        CommuteTimes.lastPlan(app.planner(r.city), r.fromStation, r.toStation, st.minutes, app.clock.dayType(st.date), st.date)
    } else null
    val leaveText = if (r.walkMinutes > 0) "出门提醒 · 步行 ${r.walkMinutes} 分钟" else "设置出门提醒"
    val lastText = last?.let { p ->
        " · 末班 ${formatClock(p.departMinutes)}" + (if (r.walkMinutes > 0) "，最晚 ${formatClock(p.departMinutes - r.walkMinutes)} 出门" else "")
    } ?: ""
    Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(leaveText, style = DType.micro, color = if (r.walkMinutes > 0) D.colors.textSecondary else D.colors.textTertiary,
            modifier = Modifier.clip(RoundedCornerShape(50)).pressable { picking = true }.padding(vertical = 4.dp))
        if (lastText.isNotEmpty()) Text(lastText, style = DType.micro, color = D.colors.textSecondary)
    }
    if (picking) {
        val from = app.timetable(r.city).stationById[r.fromStation]?.name ?: ""
        AlertDialog(
            onDismissRequest = { picking = false }, containerColor = D.colors.card,
            title = { Text("出门提醒", style = DType.station) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("每个生效日 ${formatClock(r.window(s).first.toDouble())} 提醒你几点出门刚好赶上车。选从出发地走到${from}要多久：",
                        style = DType.body, color = D.colors.textSecondary)
                    WalkChips(r.walkMinutes) { v -> picking = false; scope.launch { app.db.commuteDao().upsert(r.copy(walkMinutes = v)) } }
                }
            },
            confirmButton = { DButton("关闭", kind = BtnKind.Ghost, onClick = { picking = false }) },
        )
    }
}

private val WALK_OPTIONS = listOf(0, 3, 5, 8, 10, 15, 20, 30)

/** 步行时间选择：0 = 不提醒。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WalkChips(value: Int, onPick: (Int) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        WALK_OPTIONS.forEach { v ->
            val sel = v == value
            Text(if (v == 0) "不提醒" else "$v 分钟", style = DType.caption.copy(fontWeight = FontWeight.SemiBold),
                color = if (sel) D.colors.onAccent else D.colors.text,
                modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(if (sel) D.colors.accent else D.colors.chip)
                    .pressable { onPick(v) }.padding(horizontal = 12.dp, vertical = 8.dp))
        }
    }
}

private fun days(mask: Int) = when (mask) {
    0b0011111 -> "工作日"
    0b1100000 -> "周末"
    0b1111111 -> "每天"
    else -> (0..6).filter { mask and (1 shl it) != 0 }.joinToString("") { "一二三四五六日"[it].toString() }.let { "周$it" }
}

private fun span(f: Int, t: Int) = "${formatClock(f.toDouble())}–${formatClock(t.toDouble())}"

/** 预设：名称、类型。上班/下班的时段来自设置。 */
private val PRESETS = listOf("上班" to CommuteRoute.KIND_AM, "下班" to CommuteRoute.KIND_PM, "常用" to CommuteRoute.KIND_CUSTOM)

private fun presetDesc(kind: String, s: com.dididi.subway.data.AppSettings) = when (kind) {
    CommuteRoute.KIND_AM -> "工作日 ${span(s.amFrom, s.amTo)}"
    CommuteRoute.KIND_PM -> "工作日 ${span(s.pmFrom, s.pmTo)}"
    else -> "每天全天"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EditRouteSheet(onDismiss: () -> Unit, onSave: (CommuteRoute) -> Unit) {
    val ctx = LocalContext.current
    val tt = ctx.app.timetable
    val settings by ctx.app.settings.state.collectAsStateWithLifecycle()
    var preset by remember { mutableIntStateOf(0) }
    var name by remember { mutableStateOf(PRESETS[0].first) }
    var from by remember { mutableStateOf<Station?>(null) }
    var to by remember { mutableStateOf<Station?>(null) }
    var picking by remember { mutableStateOf<String?>(null) }
    var walk by remember { mutableIntStateOf(0) }

    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = D.colors.card, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("添加日常路线", style = DType.title, color = D.colors.text)
            StationField("起点", from) { picking = "from" }
            StationField("终点", to) { picking = "to" }
            Text("什么时候用", style = DType.caption, color = D.colors.textSecondary)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PRESETS.forEachIndexed { i, (n, kind) ->
                    val desc = presetDesc(kind, settings)
                    val sel = preset == i
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
                            .background(if (sel) D.colors.accent else D.colors.chip)
                            .pressable { preset = i; if (name in PRESETS.map { it.first }) name = n }
                            .padding(12.dp),
                    ) {
                        Text(n, style = DType.body.copy(fontWeight = FontWeight.SemiBold), color = if (sel) D.colors.onAccent else D.colors.text)
                        Text(desc, style = DType.micro, color = if (sel) D.colors.onAccent.copy(alpha = 0.75f) else D.colors.textSecondary)
                    }
                }
            }
            if (PRESETS[preset].second != CommuteRoute.KIND_CUSTOM) {
                Text("出门提醒：走到起点站要多久（时段开始时提醒几点出门）", style = DType.caption, color = D.colors.textSecondary)
                WalkChips(walk) { walk = it }
            }
            OutlinedTextField(name, { name = it }, label = { Text("名称") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp))
            val ok = from != null && to != null && from != to
            DButton("保存", haptic = true, modifier = Modifier.fillMaxWidth().then(if (ok) Modifier else Modifier.padding(0.dp)),
                color = if (ok) null else D.colors.textTertiary,
                onClick = {
                    if (!ok) return@DButton
                    val kind = PRESETS[preset].second
                    val (f, t) = if (kind == CommuteRoute.KIND_CUSTOM) 0 to 1440 else CommuteRoute(name = "", fromStation = "", toStation = "", kind = kind).window(settings)
                    onSave(CommuteRoute(name = name.ifBlank { "路线" }, fromStation = from!!.id, toStation = to!!.id,
                        activeDays = if (kind == CommuteRoute.KIND_CUSTOM) 0b1111111 else 0b0011111,
                        activeFrom = f, activeTo = t, city = ctx.app.cityId, kind = kind,
                        walkMinutes = if (kind == CommuteRoute.KIND_CUSTOM) 0 else walk))
                })
        }
    }
    picking?.let { which ->
        StationPickerDialog(tt, if (which == "from") "起点" else "终点", { picking = null }) { s ->
            if (which == "from") from = s else to = s
            picking = null
        }
    }
}

@Composable
private fun StationField(label: String, value: Station?, onClick: () -> Unit) {
    val tt = LocalContext.current.app.timetable
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).border(1.dp, D.colors.hairline, RoundedCornerShape(14.dp))
            .pressable(onClick).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = DType.caption, color = D.colors.textSecondary, modifier = Modifier.width(44.dp))
        Text(value?.name ?: "选择车站", style = DType.body, color = if (value == null) D.colors.textTertiary else D.colors.text, modifier = Modifier.weight(1f))
        value?.let { v -> tt.linesAt(v.id).forEach { Spacer(Modifier.width(4.dp)); LineBadge(it) } }
    }
}
