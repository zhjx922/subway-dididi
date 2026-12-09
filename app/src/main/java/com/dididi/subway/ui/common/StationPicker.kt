package com.dididi.subway.ui.common

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.dididi.subway.data.Line
import com.dididi.subway.data.Station
import com.dididi.subway.data.Timetable
import com.dididi.subway.ui.theme.D
import com.dididi.subway.ui.theme.DType
import com.dididi.subway.ui.theme.Motion
import com.dididi.subway.ui.theme.onLineColor
import com.dididi.subway.ui.theme.reducedMotion

/**
 * 选站底部面板：第一步选线路（色块网格），第二步按线路顺序选站（时间轴样式）。
 * 两步之间横向滑动，前进/后退方向一致（空间一致性）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StationPickerDialog(tt: Timetable, title: String, onDismiss: () -> Unit, onPick: (Station) -> Unit) {
    var line by remember { mutableStateOf<Line?>(null) }
    val reduced = reducedMotion()
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = D.colors.card, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        AnimatedContent(
            targetState = line,
            transitionSpec = {
                val forward = targetState != null
                val spec = tween<androidx.compose.ui.unit.IntOffset>(if (reduced) 0 else 250, easing = Motion.EaseInOut)
                (slideInHorizontally(spec) { w -> if (forward) w / 3 else -w / 3 } + fadeIn(tween(if (reduced) 0 else 200))) togetherWith
                    (slideOutHorizontally(spec) { w -> if (forward) -w / 3 else w / 3 } + fadeOut(tween(if (reduced) 0 else 120)))
            },
            label = "picker",
        ) { l ->
            Column(Modifier.fillMaxWidth().heightIn(min = 360.dp, max = 620.dp).padding(horizontal = 20.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 12.dp)) {
                    if (l != null) {
                        IconButton(onClick = { line = null }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回选线路", tint = D.colors.text) }
                    }
                    Text(title, style = DType.title, color = D.colors.text)
                    if (l != null) { Spacer(Modifier.width(10.dp)); LineBadge(l) }
                }
                if (l == null) LineGrid(tt) { line = it } else StationList(tt, l, onPick)
            }
        }
    }
}

@Composable
private fun LineGrid(tt: Timetable, onPick: (Line) -> Unit) {
    Text("选择线路", style = DType.caption, color = D.colors.textSecondary, modifier = Modifier.padding(bottom = 8.dp))
    LazyVerticalGrid(GridCells.Fixed(2), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = 24.dp)) {
        items(tt.lines, key = { it.id }) { ln ->
            val bg = ln.composeColor(); val fg = onLineColor(bg)
            val ids = ln.stationIds
            Column(
                Modifier.clip(RoundedCornerShape(18.dp)).background(bg).pressable { onPick(ln) }.padding(16.dp),
            ) {
                Text(ln.name, style = DType.station, color = fg)
                Spacer(Modifier.height(18.dp))
                Text(if (ln.loop) "环线 · ${ids.size} 站" else "${tt.stationById[ids.first()]?.name} — ${tt.stationById[ids.last()]?.name}",
                    style = DType.caption, color = fg.copy(alpha = 0.8f), maxLines = 1)
            }
        }
    }
}

@Composable
private fun StationList(tt: Timetable, l: Line, onPick: (Station) -> Unit) {
    val lc = l.composeColor()
    LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
        itemsIndexed(l.stationIds, key = { _, id -> id }) { i, id ->
            val s = tt.stationById.getValue(id)
            val others = tt.linesAt(id).filter { it.id != l.id }
            Row(Modifier.fillMaxWidth().height(52.dp).clip(RoundedCornerShape(12.dp)).pressable { onPick(s) }, verticalAlignment = Alignment.CenterVertically) {
                // 时间轴：线路色竖线 + 站点圆点（首尾不画外侧线）
                Box(Modifier.width(28.dp).fillMaxHeight(), contentAlignment = Alignment.Center) {
                    Column(Modifier.fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.width(4.dp).weight(1f).background(if (i == 0 && !l.loop) androidx.compose.ui.graphics.Color.Transparent else lc))
                        Box(Modifier.width(4.dp).weight(1f).background(if (i == l.stationIds.lastIndex && !l.loop) androidx.compose.ui.graphics.Color.Transparent else lc))
                    }
                    Box(Modifier.size(if (others.isEmpty()) 10.dp else 14.dp).clip(CircleShape).background(D.colors.card))
                    Box(Modifier.size(if (others.isEmpty()) 6.dp else 9.dp).clip(CircleShape).background(if (others.isEmpty()) lc else D.colors.text))
                }
                Spacer(Modifier.width(12.dp))
                Text(s.name, style = DType.body, color = D.colors.text, modifier = Modifier.weight(1f))
                others.forEach { Spacer(Modifier.width(4.dp)); LineBadge(it) }
                Spacer(Modifier.width(4.dp))
            }
        }
    }
}
