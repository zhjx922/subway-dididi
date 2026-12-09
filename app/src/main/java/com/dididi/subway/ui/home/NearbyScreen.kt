package com.dididi.subway.ui.home

import android.Manifest
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.background
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Settings
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import com.dididi.subway.domain.eta.IntervalInfo
import com.dididi.subway.data.DayType
import com.dididi.subway.data.Direction
import com.dididi.subway.data.Line
import com.dididi.subway.ui.common.*
import com.dididi.subway.ui.theme.D
import com.dididi.subway.ui.theme.DType
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dididi.subway.app
import com.dididi.subway.data.CommuteRoute
import com.dididi.subway.data.Station
import com.dididi.subway.domain.eta.Departure
import com.dididi.subway.trip.TripStarter
import com.dididi.subway.ui.common.Locator
import com.dididi.subway.ui.common.formatClock
import com.dididi.subway.ui.common.formatCountdown
import com.dididi.subway.ui.routes.isActiveNow
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDateTime

@Composable
fun NearbyScreen(modifier: Modifier, onCitySwitched: (from: String) -> Unit = {}) {
    val ctx = LocalContext.current
    val app = ctx.app
    val city = app.settings.state.collectAsStateWithLifecycle().value.cityId
    val tt = remember(city) { app.timetable(city) }
    var pickCity by remember { mutableStateOf(false) }
    val debugLoc by app.debugLocation.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var nearby by remember { mutableStateOf<List<Pair<Station, Float>>>(emptyList()) }
    var status by remember { mutableStateOf("正在定位…") }
    var now by remember { mutableStateOf(LocalDateTime.now()) }
    var showSettings by remember { mutableStateOf(false) }
    if (showSettings) com.dididi.subway.ui.settings.SettingsSheet { showSettings = false }
    val routes by remember(city) { app.db.commuteDao().all(city) }.collectAsStateWithLifecycle(emptyList())

    fun locate() = scope.launch {
        status = "正在定位…"
        val (lat, lng) = debugLoc ?: Locator.current(ctx)?.let { it.latitude to it.longitude }
            ?: run { status = "定位失败，请检查定位开关"; return@launch }
        // 定位到了别的城市：自动切换（可在提示里改回）
        app.autoSwitchCity(lat, lng)?.let(onCitySwitched)
        val cur = app.timetable
        nearby = cur.stations.map { it to Locator.distanceMeters(lat, lng, it) }.sortedBy { it.second }.take(3)
        status = if (nearby.firstOrNull()?.second?.let { it > 30_000 } == true) "附近 30 公里内没有${cur.city.name}的车站" else ""
    }

    val perm = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        if (Manifest.permission.ACCESS_COARSE_LOCATION in r) {
            val loc = r[Manifest.permission.ACCESS_FINE_LOCATION] == true || r[Manifest.permission.ACCESS_COARSE_LOCATION] == true
            if (loc) locate() else status = "需要定位权限才能找到附近车站"
        }
    }
    LaunchedEffect(Unit) {
        val granted = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val wanted = buildList {
            if (!granted) { add(Manifest.permission.ACCESS_FINE_LOCATION); add(Manifest.permission.ACCESS_COARSE_LOCATION) }
            if (android.os.Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (granted) locate()
        if (wanted.isNotEmpty()) perm.launch(wanted.toTypedArray())
    }
    LaunchedEffect(Unit) { while (true) { now = LocalDateTime.now(); delay(1000) } }
    // 手动切城市或模拟定位后重新找附近车站
    LaunchedEffect(city, debugLoc) { if (debugLoc != null || nearby.isNotEmpty()) locate() }
    if (pickCity) CityPicker(city, onDismiss = { pickCity = false }) { id ->
        pickCity = false; app.switchCity(id)
    }

    val st = app.clock.serviceTime(now)
    val day = app.clock.dayType(st.date)
    val engine = remember(city) { app.engine(city) }
    val pinned = routes.filter { it.isActiveNow(now, app.settings.value) }
    // 生效中的日常路线：统一规划一次，置顶卡片和方向高亮共用
    val plans = remember(pinned.map { it.id }, st.minutes.toInt()) {
        pinned.associateWith { app.planner(it.city).plan(it.fromStation, it.toStation, st.minutes, day, st.date) }
    }
    val hints = remember(plans) { routeHints(plans) }
    val tomorrowDay = app.clock.dayType(st.date.plusDays(1))

    LazyColumn(
        modifier.fillMaxSize().background(D.colors.bg),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "header") {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 4.dp, bottom = 4.dp)) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        AppLogo(30.dp)
                        Spacer(Modifier.width(10.dp))
                        Text("附近车站", style = DType.title, color = D.colors.text)
                        Spacer(Modifier.width(10.dp))
                        Text("${tt.city.name} ▾", style = DType.caption.copy(fontWeight = FontWeight.SemiBold), color = D.colors.text,
                            modifier = Modifier.clip(RoundedCornerShape(50)).background(D.colors.chip)
                                .pressable { pickCity = true }.padding(horizontal = 10.dp, vertical = 4.dp))
                    }
                    Text(
                        (if (day == DayType.WEEKDAY) "工作日时刻表" else "双休日时刻表") + " · 离线",
                        style = DType.caption, color = D.colors.textSecondary,
                    )
                }
                IconButton(onClick = { locate() }) { Icon(Icons.Default.MyLocation, "重新定位", tint = D.colors.text) }
                IconButton(onClick = { showSettings = true }) { Icon(Icons.Default.Settings, "设置", tint = D.colors.text) }
            }
            if (status.isNotEmpty()) Text(status, style = DType.body, color = D.colors.textSecondary, modifier = Modifier.padding(start = 4.dp, top = 8.dp))
        }
        item(key = "notify") { NotifyGuideCard() }
        itemsIndexed(pinned, key = { _, r -> "r${r.id}" }) { i, r -> PinnedRoute(r, plans[r], Modifier.staggerIn(i)) }
        itemsIndexed(nearby, key = { _, p -> p.first.id }) { i, (s, dist) ->
            StationCard(
                s, dist,
                tt.linesAt(s.id).flatMap { line -> line.directions.map { d -> Board(line, d, engine.nextDepartures(s.id, line, d, st.minutes, day, 2, date = st.date),
                    if (line.mode == com.dididi.subway.data.LineMode.INTERVAL) engine.intervalAt(s.id, line, d, st.minutes, day, st.date) else null) } }
                    .filter { it.direction.terminalId != s.id },
                st.minutes,
                hints = hints[s.id].orEmpty(),
                tomorrowFirst = { line, d -> d.officialDepartures(tomorrowDay, s.id)?.firstOrNull() ?: engine.window(s.id, line, d, tomorrowDay, st.date.plusDays(1))?.first },
                modifier = Modifier.staggerIn(i + pinned.size),
            )
        }
    }
}

/** 站点 → (线路, 方向) → 路线名：日常路线每段在哪站、坐哪条线哪个方向。起点和换乘站都算。 */
private fun routeHints(plans: Map<CommuteRoute, com.dididi.subway.domain.route.RoutePlan?>): Map<String, Map<Pair<String, Boolean>, String>> {
    val out = mutableMapOf<String, MutableMap<Pair<String, Boolean>, String>>()
    plans.forEach { (r, plan) ->
        plan?.legs?.forEach { leg ->
            val m = out.getOrPut(leg.fromStation) { mutableMapOf() }
            val key = leg.line.id to leg.forward
            m[key] = m[key]?.let { if (r.name in it.split("/")) it else "$it/${r.name}" } ?: r.name
        }
    }
    return out
}

private data class Board(val line: Line, val direction: Direction, val deps: List<Departure>, val interval: com.dididi.subway.domain.eta.IntervalInfo? = null)

@Composable
private fun PinnedRoute(r: CommuteRoute, plan: com.dididi.subway.domain.route.RoutePlan?, modifier: Modifier) {
    val ctx = LocalContext.current
    val app = ctx.app
    val tt = app.timetable(r.city)
    DCard(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(r.name, style = DType.caption, color = D.colors.textSecondary)
                Text("${tt.stationById[r.fromStation]?.name} → ${tt.stationById[r.toStation]?.name}", style = DType.station, color = D.colors.text)
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    plan?.legs?.forEach { LineBadge(it.line) }
                    plan?.let { Text("  ${formatClock(it.departMinutes)} 发车 · 约 ${(it.arriveMinutes - it.departMinutes).toInt()} 分钟" + (if (it.estimated) " · 含估算" else ""), style = DType.caption, color = D.colors.textSecondary) }
                }
            }
            DButton("出发", haptic = true, onClick = {
                if (!TripStarter.startRoute(ctx, r.fromStation, r.toStation))
                    Toast.makeText(ctx, "当前时段没有可用车次", Toast.LENGTH_SHORT).show()
            })
        }
    }
}

@Composable
private fun StationCard(
    s: Station, dist: Float, boards: List<Board>, now: Double,
    hints: Map<Pair<String, Boolean>, String>,
    tomorrowFirst: (Line, Direction) -> Int?, modifier: Modifier,
) {
    val ctx = LocalContext.current
    val tt = ctx.app.timetable
    DCard(modifier, padding = 0.dp) {
        Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.padding(start = 18.dp, end = 18.dp, top = 16.dp, bottom = 6.dp)) {
            Text(s.name, style = DType.station, color = D.colors.text)
            Spacer(Modifier.width(8.dp))
            Text(if (dist < 1000) "${dist.toInt()} 米" else "%.1f 公里".format(dist / 1000), style = DType.caption, color = D.colors.textTertiary)
        }
        boards.forEachIndexed { i, b ->
            if (i > 0) HorizontalDivider(Modifier.padding(start = 18.dp), thickness = 1.dp, color = D.colors.hairline)
            DirectionRow(b, s, now, tt, tomorrowFirst(b.line, b.direction), hints[b.line.id to b.direction.forward])
        }
        Spacer(Modifier.height(6.dp))
    }
}

@Composable
private fun DirectionRow(b: Board, s: Station, now: Double, tt: com.dididi.subway.data.Timetable, tomorrowFirst: Int?, hint: String? = null) {
    val ctx = LocalContext.current
    val (line, dir, deps) = b
    val info = b.interval
    val isInterval = line.mode == com.dididi.subway.data.LineMode.INTERVAL
    val ended = if (isInterval) info == null || info.status == IntervalInfo.Status.ENDED else deps.isEmpty()
    val terminal = dir.name.removePrefix("往").removeSuffix("方向")
    val next = line.nextStation(s.id, dir.forward)?.let { tt.stationById[it]?.name }
    fun name(id: String) = tt.stationById[id]?.name ?: id
    // 日常路线要坐的方向：线路色淡底 + 左侧细竖条，克制地提示
    val highlight = hint != null && !ended
    val tint = line.composeColor()
    val tintAlpha = if (androidx.compose.foundation.isSystemInDarkTheme()) 0.12f else 0.08f
    Row(
        Modifier.fillMaxWidth().alpha(if (ended) 0.45f else 1f)
            .then(if (highlight) Modifier.background(tint.copy(alpha = tintAlpha)).drawBehind {
                drawRect(tint.copy(alpha = 0.6f), size = androidx.compose.ui.geometry.Size(3.dp.toPx(), size.height))
            } else Modifier)
            .padding(horizontal = 18.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                LineBadge(line); Spacer(Modifier.width(8.dp))
                Text(
                    androidx.compose.ui.text.buildAnnotatedString {
                        append("往$terminal")
                        if (next != null) {
                            pushStyle(androidx.compose.ui.text.SpanStyle(color = D.colors.textTertiary)); append(" · 下一站 "); pop()
                            append(next)
                        }
                    },
                    style = DType.caption, color = D.colors.textSecondary, maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (highlight) { Spacer(Modifier.width(6.dp)); Pill(hint!!) }
            }
            Spacer(Modifier.height(6.dp))
            if (ended) {
                Text(
                    "今日已停运" + (tomorrowFirst?.let { " · 明早首班 ${formatClock(it.toDouble())}" } ?: ""),
                    style = DType.body, color = D.colors.text,
                )
            } else if (isInterval && info != null) {
                IntervalBody(info, now)
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Countdown(deps[0].minutes - now)
                    deps[0].trainCode?.let {
                        Spacer(Modifier.width(6.dp)); Pill(it + (deps[0].trainKind?.takeIf { k -> k != "站站停" }?.let { k -> " $k" } ?: ""))
                    }
                    if (!deps[0].official) Text("·", style = DType.caption, color = D.colors.textTertiary, modifier = Modifier.padding(start = 2.dp))
                    deps[0].shortTurnTo?.let { Spacer(Modifier.width(6.dp)); Pill("到${name(it)}", fg = D.colors.danger, bg = D.colors.dangerSoft) }
                    // 车次号 + 区间终点都显示时位置不够，省掉"下一班"
                    deps.getOrNull(1)?.takeIf { deps[0].trainCode == null || deps[0].shortTurnTo == null }?.let {
                        Spacer(Modifier.width(10.dp))
                        Text(
                            "下一班 ${formatClock(it.minutes)}" + (it.shortTurnTo?.let { t -> " 到${name(t)}" } ?: ""),
                            style = DType.caption, color = D.colors.textSecondary, maxLines = 1,
                        )
                    }
                }
            }
        }
        if (!ended) {
            DButton("等车", color = line.composeColor(), haptic = true,
                onClick = { TripStarter.waitAt(ctx, line, dir.forward, s.id) },
                onLongClick = { TripStarter.waitAt(ctx, line, dir.forward, s.id, boarded = true) })
        }
    }
}

/**
 * 只有官方首末班 + 间隔的线路：首班前倒计时到首班，末班前 15 分钟倒计时到末班，其余时间只显示官方间隔。
 */
@Composable
private fun IntervalBody(info: IntervalInfo, now: Double) {
    val span = "首 ${formatClock(info.first.toDouble())} · 末 ${formatClock(info.last.toDouble())}"
    Row(verticalAlignment = Alignment.CenterVertically) {
        when {
            info.status == IntervalInfo.Status.BEFORE_FIRST -> {
                Countdown(info.first - now)
                Spacer(Modifier.width(6.dp)); Pill("首班 ${formatClock(info.first.toDouble())}")
            }
            info.last - now <= LAST_TRAIN_WARN_MIN -> {
                Countdown(info.last - now)
                Spacer(Modifier.width(6.dp)); Pill("末班 ${formatClock(info.last.toDouble())}", fg = D.colors.danger, bg = D.colors.dangerSoft)
            }
            else -> {
                Column {
                    Text(info.label ?: "运营中", style = DType.station, color = D.colors.text)
                    Text(span, style = DType.caption, color = D.colors.textSecondary, maxLines = 1)
                }
            }
        }
    }
}

private const val LAST_TRAIN_WARN_MIN = 15

/** 手动切换城市。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CityPicker(current: String, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    val app = LocalContext.current.app
    val cities = remember { app.repo.cities() }
    val auto by app.settings.state.collectAsStateWithLifecycle()
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = D.colors.card) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 32.dp)) {
            Text("选择城市", style = DType.station, color = D.colors.text)
            Spacer(Modifier.height(12.dp))
            cities.forEach { c ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).pressable { onPick(c.id) }.padding(horizontal = 8.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(c.name, style = DType.body, color = D.colors.text, modifier = Modifier.weight(1f))
                    if (c.id == current) Pill("当前")
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("根据定位自动切换", style = DType.body, color = D.colors.text, modifier = Modifier.weight(1f))
                Switch(auto.cityAuto, { v -> app.settings.update { it.copy(cityAuto = v) } })
            }
        }
    }
}
