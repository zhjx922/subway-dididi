package com.dididi.subway

import android.os.Bundle
import androidx.compose.material3.Badge
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.launch
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.ui.unit.dp
import com.dididi.subway.ui.theme.D
import com.dididi.subway.ui.theme.DididiTheme
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.background
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DirectionsSubway
import androidx.compose.material.icons.filled.NearMe
import androidx.compose.material.icons.filled.Route
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.dididi.subway.ui.home.NearbyScreen
import com.dididi.subway.ui.routes.CommuteScreen
import com.dididi.subway.ui.trip.TripScreen

class MainActivity : ComponentActivity() {
    /** debug：模拟定位，触发一次自动识别。 */
    private val debugFix = kotlinx.coroutines.flow.MutableStateFlow<Pair<com.dididi.subway.trip.Fix, com.dididi.subway.trip.Fix?>?>(null)

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent); handleDebugIntent(intent)
    }

    /** 仅 debug 包：adb shell am start -n com.dididi.subway/.MainActivity --es line 13 --es station shangdi --ez forward true --ez boarded true */
    private fun handleDebugIntent(i: android.content.Intent?) {
        if (!BuildConfig.DEBUG || i == null) return
        // 附近页模拟定位：--ef nearLat 31.23 --ef nearLng 121.47
        if (i.hasExtra("nearLat")) {
            app.debugLocation.value = i.getFloatExtra("nearLat", 0f).toDouble() to i.getFloatExtra("nearLng", 0f).toDouble(); return
        }
        if (i.hasExtra("lat")) {
            val nowMs = System.currentTimeMillis()
            val fix = com.dididi.subway.trip.Fix(i.getFloatExtra("lat", 0f).toDouble(), i.getFloatExtra("lng", 0f).toDouble(), 50f, nowMs)
            val prev = if (i.hasExtra("lat0")) com.dididi.subway.trip.Fix(i.getFloatExtra("lat0", 0f).toDouble(), i.getFloatExtra("lng0", 0f).toDouble(), 50f, nowMs - 60_000) else null
            debugFix.value = fix to prev
            return
        }
        if (i.hasExtra("wakeIn")) { com.dididi.subway.trip.TripService.debugAlert(this, i.getIntExtra("wakeIn", 10) * 1000L, wake = true); return }
        if (i.hasExtra("alertIn")) { com.dididi.subway.trip.TripService.debugAlert(this, i.getIntExtra("alertIn", 10) * 1000L); return }
        if (i.getBooleanExtra("stop", false)) { app.trips.set(null); return }
        val line = app.timetable.lineById[i.getStringExtra("line") ?: return] ?: return
        val station = i.getStringExtra("station") ?: return
        val to = i.getStringExtra("to")
        val boarded = i.getBooleanExtra("boarded", false)
        val ok = if (to != null) com.dididi.subway.trip.TripStarter.startRoute(this, station, to, boarded)
        else com.dididi.subway.trip.TripStarter.waitAt(this, line, i.getBooleanExtra("forward", true), station, boarded)
        android.util.Log.i("dididi", "debug trip line=${line.id} station=$station to=$to ok=$ok")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleDebugIntent(intent)
        setContent {
            DididiTheme {
                var tab by rememberSaveable { mutableIntStateOf(0) }
                val trip by app.trips.trip.collectAsState()
                LaunchedEffect(trip != null) { if (trip != null) tab = 1 }
                LaunchedEffect(Unit) { app.repo.checkForUpdate() }
                val c = D.colors
                val snackbar = remember { SnackbarHostState() }
                val scope = rememberCoroutineScope()
                val undone = remember { mutableStateListOf<String>() }
                fun show(r: com.dididi.subway.trip.AutoDetectResult?) {
                    r ?: return
                    scope.launch {
                        val res = snackbar.showSnackbar(r.message, actionLabel = "撤销", duration = SnackbarDuration.Long)
                        if (res == SnackbarResult.ActionPerformed) { undone += r.key; app.trips.set(r.previous) }
                    }
                }
                // 实验：每次回到前台识别一次"已开车"（仅日常路线）
                LifecycleResumeEffect(Unit) {
                    val job = scope.launch { show(com.dididi.subway.trip.AutoDetectRunner.run(this@MainActivity, skipKeys = undone.toSet())) }
                    onPauseOrDispose { job.cancel() }
                }
                val dbg by debugFix.collectAsState()
                LaunchedEffect(dbg) {
                    dbg?.let { show(com.dididi.subway.trip.AutoDetectRunner.run(this@MainActivity, it, undone.toSet())); debugFix.value = null }
                }
                val waking by com.dididi.subway.trip.notify.WakeAlarm.state.collectAsState()
                waking?.let { msg -> WakeDialog(msg) { com.dididi.subway.trip.Wake.stop() } }
                // 叫醒期间允许显示在锁屏之上并点亮屏幕（全屏通知拉起时直接看到"我醒了"）
                LaunchedEffect(waking != null) { setShowWhenLocked(waking != null); setTurnScreenOn(waking != null) }
                Scaffold(containerColor = c.bg, snackbarHost = { SnackbarHost(snackbar) }, bottomBar = {
                    NavigationBar(containerColor = c.card, tonalElevation = 0.dp) {
                        val item = NavigationBarItemDefaults.colors(
                            selectedIconColor = c.text, selectedTextColor = c.text, indicatorColor = c.chip,
                            unselectedIconColor = c.textTertiary, unselectedTextColor = c.textTertiary,
                        )
                        NavigationBarItem(tab == 0, { tab = 0 }, { Icon(Icons.Default.NearMe, null) }, label = { Text("附近") }, colors = item)
                        NavigationBarItem(tab == 1, { tab = 1 }, {
                            BadgedBox(badge = { if (trip != null) Badge(containerColor = c.danger) }) { Icon(Icons.Default.DirectionsSubway, null) }
                        }, label = { Text("行程") }, colors = item)
                        NavigationBarItem(tab == 2, { tab = 2 }, { Icon(Icons.Default.Route, null) }, label = { Text("日常路线") }, colors = item)
                    }
                }) { pad ->
                    val m = Modifier.padding(pad)
                    when (tab) {
                        0 -> NearbyScreen(m) { from ->
                            scope.launch {
                                val r = snackbar.showSnackbar("已切换到 ${app.timetable.city.name}", actionLabel = "改回", duration = SnackbarDuration.Long)
                                if (r == SnackbarResult.ActionPerformed) app.switchCity(from)   // 本次不再自动切
                            }
                        }
                        1 -> TripScreen(m)
                        else -> CommuteScreen(m)
                    }
                }
            }
        }
    }
}

/** 叫醒中：全屏大按钮，一下就能点到。 */
@androidx.compose.runtime.Composable
private fun WakeDialog(msg: String, onAwake: () -> Unit) {
    androidx.compose.ui.window.Dialog(onDismissRequest = {}, properties = androidx.compose.ui.window.DialogProperties(
        dismissOnBackPress = false, dismissOnClickOutside = false, usePlatformDefaultWidth = false)) {
        androidx.compose.foundation.layout.Column(
            androidx.compose.ui.Modifier.fillMaxSize().background(D.colors.danger).padding(32.dp),
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
            horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
        ) {
            Text("⏰", style = com.dididi.subway.ui.theme.DType.countdownXL)
            androidx.compose.foundation.layout.Spacer(androidx.compose.ui.Modifier.height(16.dp))
            Text(msg.removePrefix("醒醒，"), style = com.dididi.subway.ui.theme.DType.title, color = androidx.compose.ui.graphics.Color.White,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            androidx.compose.foundation.layout.Spacer(androidx.compose.ui.Modifier.height(48.dp))
            androidx.compose.material3.Button(
                onClick = onAwake,
                modifier = androidx.compose.ui.Modifier.fillMaxWidth().height(72.dp),
                colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = androidx.compose.ui.graphics.Color.White,
                    contentColor = D.colors.danger),
            ) { Text("我醒了", style = com.dididi.subway.ui.theme.DType.station) }
        }
    }
}
