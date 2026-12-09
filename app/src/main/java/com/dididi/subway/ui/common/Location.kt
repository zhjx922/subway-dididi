package com.dididi.subway.ui.common

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.dididi.subway.data.Station
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/** 只用系统 LocationManager（国行小米没有 GMS），优先网络定位，速度快、地铁口足够准。 */
object Locator {
    @SuppressLint("MissingPermission")
    suspend fun current(ctx: Context): Location? {
        val lm = ctx.getSystemService(LocationManager::class.java) ?: return null
        val providers = listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER).filter { lm.isProviderEnabled(it) }
        val last = providers.mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
            .maxByOrNull { it.time }
        if (last != null && System.currentTimeMillis() - last.time < 2 * 60_000) return last
        if (Build.VERSION.SDK_INT < 30 || providers.isEmpty()) return last
        val fresh = withTimeoutOrNull(8_000) {
            suspendCancellableCoroutine<Location?> { cont ->
                lm.getCurrentLocation(providers.first(), null, ContextCompat.getMainExecutor(ctx)) { cont.resume(it) }
            }
        }
        return fresh ?: last
    }

    /** 系统缓存的最近一次定位（不发起新定位）。 */
    @SuppressLint("MissingPermission")
    fun lastKnown(ctx: Context): Location? {
        val lm = ctx.getSystemService(LocationManager::class.java) ?: return null
        return listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER).filter { lm.isProviderEnabled(it) }
            .mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }.maxByOrNull { it.time }
    }

    /** 强制发起一次新定位（网络优先），超时返回 null。 */
    @SuppressLint("MissingPermission")
    suspend fun fresh(ctx: Context, timeoutMs: Long = 8_000): Location? {
        val lm = ctx.getSystemService(LocationManager::class.java) ?: return null
        val p = listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER).firstOrNull { lm.isProviderEnabled(it) } ?: return null
        if (Build.VERSION.SDK_INT < 30) return null
        return withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine<Location?> { cont ->
                lm.getCurrentLocation(p, null, ContextCompat.getMainExecutor(ctx)) { cont.resume(it) }
            }
        }
    }

    fun distanceMeters(lat: Double, lng: Double, s: Station): Float {
        val r = FloatArray(1); Location.distanceBetween(lat, lng, s.lat, s.lng, r); return r[0]
    }
}

fun formatClock(minutes: Double): String {
    val m = (minutes.toInt() % 1440)
    return "%02d:%02d".format(m / 60, m % 60)
}

fun formatCountdown(minutesLeft: Double): String = when {
    minutesLeft < 0.5 -> "即将进站"
    minutesLeft < 1 -> "${(minutesLeft * 60).toInt()} 秒"
    else -> "${minutesLeft.toInt()} 分 ${((minutesLeft % 1) * 60).toInt()} 秒"
}
