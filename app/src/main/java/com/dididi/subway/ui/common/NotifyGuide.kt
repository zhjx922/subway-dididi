package com.dididi.subway.ui.common

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.dididi.subway.app
import com.dididi.subway.trip.notify.IslandNotifier
import com.dididi.subway.ui.theme.D
import com.dididi.subway.ui.theme.DType

/** 通知是否可用：总开关、以及三个渠道是否被单独关闭。 */
data class NotifyState(val appEnabled: Boolean, val blockedChannel: String?) {
    val ok get() = appEnabled && blockedChannel == null
}

private val CHANNEL_NAMES = linkedMapOf(
    IslandNotifier.CH_TRIP to "行程倒计时", IslandNotifier.CH_ALERT to "到站提醒", IslandNotifier.CH_PUSH to "锁屏到站推送",
)

fun notifyState(ctx: Context): NotifyState {
    IslandNotifier(ctx) // 确保渠道已创建
    val nm = ctx.getSystemService(NotificationManager::class.java)
    val blocked = CHANNEL_NAMES.keys.firstOrNull { nm.getNotificationChannel(it)?.importance == NotificationManager.IMPORTANCE_NONE }
    return NotifyState(nm.areNotificationsEnabled(), blocked)
}

/** 每次回到页面重新检查（用户可能刚从系统设置回来）。 */
@Composable
fun rememberNotifyState(): State<NotifyState> {
    val ctx = LocalContext.current
    val state = remember { mutableStateOf(notifyState(ctx)) }
    LifecycleResumeEffect(Unit) { state.value = notifyState(ctx); onPauseOrDispose { } }
    return state
}

fun openAppNotificationSettings(ctx: Context) = ctx.startActivity(
    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
)

fun openChannelSettings(ctx: Context, channel: String) = ctx.startActivity(
    Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)
        .putExtra(Settings.EXTRA_CHANNEL_ID, channel).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
)

/** 小米运动健康（新旧两个包名），用于让手表同步通知。 */
private val WEAR_APPS = listOf("com.mi.health", "com.xiaomi.wearable")
fun wearAppIntent(ctx: Context): Intent? =
    WEAR_APPS.firstNotNullOfOrNull { ctx.packageManager.getLaunchIntentForPackage(it) }

/** 通知被关闭时的引导卡：首页和行程页顶部显示，可暂时关闭。 */
@Composable
fun NotifyGuideCard(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val state by rememberNotifyState()
    var dismissed by rememberSaveable { mutableStateOf(false) }
    var asked by remember { mutableStateOf(false) }
    val perm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        // 用户拒绝过两次后系统不再弹窗，此时直接跳设置
        if (!granted) openAppNotificationSettings(ctx)
    }
    if (dismissed || state.ok) return
    val (title, desc, action) = when {
        !state.appEnabled -> Triple("打开通知，才能收到到站提醒", "灵动岛倒计时、到站/换乘提醒、手表同步都依赖通知权限。", "允许通知")
        else -> Triple("「${CHANNEL_NAMES[state.blockedChannel]}」已被关闭", "这类通知关闭后会漏掉提醒，建议重新打开。", "去打开")
    }
    DCard(modifier) {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Text(title, style = DType.body.copy(fontWeight = FontWeight.SemiBold), color = D.colors.text)
                Text(desc, style = DType.caption, color = D.colors.textSecondary)
            }
            IconButton(onClick = { dismissed = true }, modifier = Modifier.size(32.dp)) { Icon(Icons.Default.Close, "关闭", tint = D.colors.textTertiary) }
        }
        Spacer(Modifier.height(10.dp))
        DButton(action, haptic = true, onClick = {
            val canAsk = Build.VERSION.SDK_INT >= 33 && !asked &&
                ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            when {
                !state.appEnabled && canAsk -> { asked = true; perm.launch(Manifest.permission.POST_NOTIFICATIONS) }
                !state.appEnabled -> openAppNotificationSettings(ctx)
                else -> openChannelSettings(ctx, state.blockedChannel!!)
            }
        })
    }
}

/** 设置页里的"通知与手表"分组：状态 + 锁屏显示 + 手表同步的引导。 */
@Composable
fun NotifyGuideSection() {
    val ctx = LocalContext.current
    val state by rememberNotifyState()
    val wear = remember { wearAppIntent(ctx) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("通知与手表", style = DType.body.copy(fontWeight = FontWeight.SemiBold), color = D.colors.text)
                Text(
                    if (state.ok) "通知已开启" else if (!state.appEnabled) "通知已关闭，将收不到任何提醒" else "「${CHANNEL_NAMES[state.blockedChannel]}」已关闭",
                    style = DType.caption, color = if (state.ok) D.colors.textSecondary else D.colors.danger,
                )
            }
            if (!state.ok) Pill("需处理", fg = D.colors.danger, bg = D.colors.dangerSoft)
        }
        Text(
            "1. 通知设置里打开「锁屏通知」，锁屏时才能看到到站消息。\n2. 在小米运动健康 → 手表 → 应用通知中勾选「地铁滴滴滴」，手表即可同步。",
            style = DType.caption, color = D.colors.textSecondary,
        )
        val sleep by ctx.app.settings.state.collectAsState()
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (sleep.sleepMode && Build.VERSION.SDK_INT >= 34 && !nm.canUseFullScreenIntent()) {
            Text("睡眠模式需要「全屏提醒」权限，锁屏时才能亮屏叫醒。", style = DType.caption, color = D.colors.danger)
            DButton("允许全屏提醒", kind = BtnKind.Secondary, onClick = {
                ctx.startActivity(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, android.net.Uri.parse("package:${ctx.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            })
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DButton("通知设置", kind = BtnKind.Secondary, onClick = { openAppNotificationSettings(ctx) })
            if (wear != null) DButton("打开小米运动健康", kind = BtnKind.Secondary, onClick = { ctx.startActivity(wear.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) })
        }
    }
}
