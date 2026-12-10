package com.dididi.subway.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.dididi.subway.app
import com.dididi.subway.data.AlertStyle
import com.dididi.subway.data.AppSettings
import com.dididi.subway.data.SoundStyle
import com.dididi.subway.trip.notify.IslandText
import com.dididi.subway.trip.notify.SoundAlerter
import com.dididi.subway.ui.common.BtnKind
import com.dididi.subway.ui.common.DButton
import com.dididi.subway.data.leadLabel
import com.dididi.subway.ui.common.pressable
import com.dididi.subway.ui.theme.D
import com.dididi.subway.ui.theme.DType

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsSheet(onDismiss: () -> Unit) {
    val store = LocalContext.current.app.settings
    val s by store.state.collectAsState()
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = D.colors.card, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Text("设置", style = DType.title, color = D.colors.text)
            LeadPicker("到站提醒", "下车或换乘前提前提醒", s.arriveLeadSec) { v -> store.update { it.copy(arriveLeadSec = v) } }
            LeadPicker("进站提醒", "等车时列车进站前提醒", s.boardLeadSec) { v -> store.update { it.copy(boardLeadSec = v) } }
            HorizontalDivider(thickness = 1.dp, color = D.colors.hairline)
            CommuteHours(s) { f -> store.update(f) }
            Toggle("末班车提醒", "「下班」路线在末班车出发前 30 分钟、15 分钟各提醒一次；设了出门提醒的会算上步行时间；当天已经坐这条路线回家就不提醒", s.lastTrainAlert) { v ->
                store.update { it.copy(lastTrainAlert = v) }
            }
            HorizontalDivider(thickness = 1.dp, color = D.colors.hairline)
            com.dididi.subway.ui.common.NotifyGuideSection()
            HorizontalDivider(thickness = 1.dp, color = D.colors.hairline)
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("提醒通知形式", style = DType.body.copy(fontWeight = FontWeight.SemiBold), color = D.colors.text)
                Text(
                    if (s.alertStyle == AlertStyle.PUSH) "始终发一条普通消息通知，亮屏时也不弹横幅，手表可同步接收"
                    else "亮屏时弹出横幅提醒；锁屏时按下方设置推送消息",
                    style = DType.caption, color = D.colors.textSecondary,
                )
                Segmented(AlertStyle.entries, s.alertStyle, { it.label }) { v -> store.update { it.copy(alertStyle = v) } }
            }
            if (s.alertStyle == AlertStyle.AUTO) {
                Toggle("锁屏时推送消息", "锁屏状态下到站会推送一条消息，手表可同步接收", s.lockScreenPush) { v ->
                    store.update { it.copy(lockScreenPush = v) }
                }
            }
            SoundSection(s) { f -> store.update(f) }
            Toggle("灵动岛", "行程倒计时显示在灵动岛 / 实时活动；关闭后只在通知栏显示普通常驻通知", s.island) { v -> store.update { it.copy(island = v) } }
            if (s.island) {
                Toggle("灵动岛闪烁", "提醒时刻岛上图标变为线路色并闪烁；关闭则常亮", s.islandFlash) { v -> store.update { it.copy(islandFlash = v) } }
            }
            Toggle("自动校准位置", "乘车时只在经过车站时定位，自动修正到站时间；会记住各站信号好坏，挑信号好的站定位", s.autoCalibrate) { v ->
                store.update { it.copy(autoCalibrate = v) }
            }
            HorizontalDivider(thickness = 1.dp, color = D.colors.hairline)
            Text("实验功能", style = DType.caption.copy(fontWeight = FontWeight.SemiBold), color = D.colors.textSecondary)
            Toggle("打开 App 时自动识别已上车", "仅日常路线；根据定位和时刻表判断车已开出，地下定位可能不准，识别后可撤销", s.autoDetect) { v ->
                store.update { it.copy(autoDetect = v) }
            }
        }
    }
}

@Composable
private fun LeadPicker(title: String, desc: String, value: Int, onChange: (Int) -> Unit) {
    Column {
        Text(title, style = DType.body.copy(fontWeight = FontWeight.SemiBold), color = D.colors.text)
        Text(desc, style = DType.caption, color = D.colors.textSecondary)
        Spacer(Modifier.height(10.dp))
        Segmented(AppSettings.LEAD_OPTIONS, value, { "提前 " + leadLabel(it).replace(" ", "") }, onChange)
    }
}

/** 分段选择器：选中项为品牌色实底。 */
@Composable
private fun <T> Segmented(options: List<T>, value: T, label: (T) -> String, onChange: (T) -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(D.colors.chip).padding(3.dp)) {
        options.forEach { opt ->
            val sel = opt == value
            Box(
                Modifier.weight(1f).clip(RoundedCornerShape(9.dp)).background(if (sel) D.colors.accent else D.colors.chip)
                    .pressable { onChange(opt) }.padding(vertical = 9.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(label(opt), style = DType.caption.copy(fontWeight = FontWeight.SemiBold), color = if (sel) D.colors.onAccent else D.colors.text)
            }
        }
    }
}

/** 声音提醒分组：总开关打开后才展开形式、仅耳机与试听。 */
@Composable
private fun SoundSection(s: AppSettings, update: ((AppSettings) -> AppSettings) -> Unit) {
    val ctx = LocalContext.current
    var hint by remember { mutableStateOf<String?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Toggle("到站声音提醒", "提醒时响铃或语音播报，播放时自动压低音乐", s.soundAlert) { v -> update { it.copy(soundAlert = v) } }
        if (s.soundAlert) {
            Segmented(SoundStyle.entries, s.soundStyle, { it.label }) { v -> update { it.copy(soundStyle = v) } }
            Toggle("仅连接耳机时", "有线、蓝牙耳机连接时才发声，避免车厢外放", s.soundHeadsetOnly) { v -> update { it.copy(soundHeadsetOnly = v) } }
        }
        Toggle("睡眠模式", "到站前持续响铃并强振动，直到点「我醒了」；未戴耳机时会外放", s.sleepMode) { v -> update { it.copy(sleepMode = v) } }
        if (s.soundAlert || s.sleepMode) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                DButton("试听", kind = BtnKind.Secondary, onClick = {
                    if (s.sleepMode) {
                        // 试响 5 秒叫醒铃，并弹出"我醒了"通知/弹窗
                        com.dididi.subway.trip.Wake.start(ctx, "快到 知春路 了 · 下车换乘 10号线", IslandText.speech("知春路", "10号线"), maxMs = 5_000)
                        return@DButton
                    }
                    hint = "播放中…"
                    SoundAlerter.play(ctx, IslandText.speech("知春路", "10号线"), s, force = true) { o ->
                        hint = when (o) {
                            SoundAlerter.Outcome.NO_HEADSET -> "未连接耳机，不会播放"
                            SoundAlerter.Outcome.VOICE_UNAVAILABLE -> "系统语音引擎不支持中文，已改为滴滴滴"
                            else -> null
                        }
                    }
                })
                hint?.let { Text(it, style = DType.caption, color = D.colors.textSecondary, modifier = Modifier.padding(start = 12.dp)) }
            }
        }
    }
}

@Composable
private fun Toggle(title: String, desc: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = DType.body.copy(fontWeight = FontWeight.SemiBold), color = D.colors.text)
            Text(desc, style = DType.caption, color = D.colors.textSecondary)
        }
        Switch(checked, onChange, colors = SwitchDefaults.colors(checkedTrackColor = D.colors.accent, checkedThumbColor = D.colors.onAccent))
    }
}

/** 上下班时间：「上班」「下班」日常路线在这段时间置顶到附近、参与自动识别。 */
@Composable
private fun CommuteHours(s: AppSettings, update: ((AppSettings) -> AppSettings) -> Unit) {
    // editing：am / pm；step 0 选开始、1 选结束
    var editing by remember { mutableStateOf<String?>(null) }
    var step by remember { mutableIntStateOf(0) }
    var start by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("上下班时间", style = DType.body.copy(fontWeight = FontWeight.SemiBold), color = D.colors.text)
        Text("「上班」「下班」路线在这段时间置顶到附近", style = DType.caption, color = D.colors.textSecondary)
        listOf(Triple("am", "上班", s.amFrom to s.amTo), Triple("pm", "下班", s.pmFrom to s.pmTo)).forEach { (k, label, w) ->
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(D.colors.chip)
                    .pressable { editing = k; step = 0; error = null }.padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(label, style = DType.body, color = D.colors.text, modifier = Modifier.weight(1f))
                Text("${hm(w.first)}–${hm(w.second)}", style = DType.body.copy(fontWeight = FontWeight.SemiBold), color = D.colors.text)
            }
        }
        error?.let { Text(it, style = DType.caption, color = D.colors.danger) }
    }
    val k = editing ?: return
    val cur = if (k == "am") s.amFrom to s.amTo else s.pmFrom to s.pmTo
    val initial = if (step == 0) cur.first else cur.second
    TimeDialog(
        title = (if (k == "am") "上班" else "下班") + if (step == 0) " · 开始" else " · 结束",
        initial = initial, onDismiss = { editing = null },
    ) { m ->
        if (step == 0) { start = m; step = 1; return@TimeDialog }
        editing = null
        if (m <= start) { error = "结束时间要晚于开始时间，未保存"; return@TimeDialog }
        error = null
        update { if (k == "am") it.copy(amFrom = start, amTo = m) else it.copy(pmFrom = start, pmTo = m) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimeDialog(title: String, initial: Int, onDismiss: () -> Unit, onOk: (Int) -> Unit) {
    // key = title：开始/结束切换时重建选择器
    key(title) {
        val state = rememberTimePickerState(initial / 60 % 24, initial % 60, is24Hour = true)
        AlertDialog(
            onDismissRequest = onDismiss, containerColor = D.colors.card,
            title = { Text(title, style = DType.station) },
            text = { TimePicker(state) },
            confirmButton = { DButton(if (title.endsWith("开始")) "下一步" else "保存", onClick = { onOk(state.hour * 60 + state.minute) }) },
            dismissButton = { DButton("取消", kind = BtnKind.Ghost, onClick = onDismiss) },
        )
    }
}

private fun hm(m: Int) = "%02d:%02d".format(m / 60 % 24, m % 60)
