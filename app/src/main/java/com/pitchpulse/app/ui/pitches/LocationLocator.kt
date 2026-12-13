package com.pitchpulse.app.ui.pitches

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Address
import android.location.Geocoder
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.pitchpulse.app.domain.algorithm.PitchGpsFix
import com.pitchpulse.app.domain.algorithm.solvePerimeterCorners
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Collections
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.math.min

sealed interface OneShotLocationResult {
    data class Success(val lat: Double, val lng: Double, val accuracyMeters: Float) : OneShotLocationResult
    data class Error(val message: String) : OneShotLocationResult
}

data class PlaceSearchHit(
    val title: String,
    val subtitle: String,
    val lat: Double,
    val lng: Double,
)

sealed interface PlaceSearchResult {
    data class Hits(val items: List<PlaceSearchHit>) : PlaceSearchResult
    data class Error(val message: String) : PlaceSearchResult
}

data class GpsSample(
    val lat: Double,
    val lng: Double,
    val accuracyMeters: Float,
    val timeMs: Long,
)

internal data class LiveMapLocation(
    val lat: Double,
    val lng: Double,
    val accuracyMeters: Float,
    val elapsedRealtimeMs: Long,
) {
    fun remainingMs(nowMs: Long): Long {
        val age = nowMs - elapsedRealtimeMs
        return if (age < 0) 0 else (MAP_FIX_LIFETIME_MS - age).coerceAtLeast(0)
    }

    fun shouldReplace(previous: LiveMapLocation?, nowMs: Long): Boolean {
        if (remainingMs(nowMs) == 0L) return false
        if (previous == null || previous.remainingMs(nowMs) == 0L) return true
        if (elapsedRealtimeMs <= previous.elapsedRealtimeMs) return false
        // Prefer a recent accurate fix over a coarse jump from another provider.
        return elapsedRealtimeMs - previous.elapsedRealtimeMs >= 5_000L ||
            accuracyMeters <= previous.accuracyMeters * 2
    }
}

private const val MAP_FIX_LIFETIME_MS = 15_000L

/** Foreground map marker in WGS-84. A missing or expired fix clears the marker. */
@OptIn(ExperimentalCoroutinesApi::class)
@SuppressLint("MissingPermission")
internal fun observeMapLocation(context: Context): Flow<LiveMapLocation?> =
    callbackFlow<LiveMapLocation> {
        val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        if (lm == null || (!fine && !coarse)) {
            close(IllegalStateException("无法读取位置，请检查应用定位权限"))
            return@callbackFlow
        }

        val providers = buildList {
            if (fine) add(LocationManager.GPS_PROVIDER)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(LocationManager.FUSED_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER)
        }
        var previous: LiveMapLocation? = null
        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                if (location.latitude !in -90.0..90.0 || location.longitude !in -180.0..180.0) return
                if (!location.hasAccuracy() || !location.accuracy.isFinite() || location.accuracy <= 0f) return
                val fix = LiveMapLocation(
                    location.latitude, location.longitude, location.accuracy,
                    location.elapsedRealtimeNanos / 1_000_000,
                )
                if (fix.shouldReplace(previous, SystemClock.elapsedRealtime())) {
                    previous = fix
                    trySend(fix)
                }
            }

            @Deprecated("Deprecated in Java")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
            override fun onProviderEnabled(provider: String) {}
            override fun onProviderDisabled(provider: String) {}
        }

        var listening = false
        for (provider in providers) {
            if (runCatching { lm.isProviderEnabled(provider) }.getOrDefault(false)) {
                runCatching {
                    lm.requestLocationUpdates(provider, 1_000L, 0f, listener, Looper.getMainLooper())
                }.onSuccess { listening = true }
            }
        }
        if (!listening) {
            close(IllegalStateException("系统定位不可用，请开启手机定位后重试"))
            return@callbackFlow
        }
        awaitClose { runCatching { lm.removeUpdates(listener) } }
    }.conflate().transformLatest<LiveMapLocation, LiveMapLocation?> { fix ->
        val remaining = fix.remainingMs(SystemClock.elapsedRealtime())
        if (remaining > 0) {
            emit(fix)
            delay(remaining)
        }
        emit(null)
    }

/**
 * Samples live GPS fixes for [durationMs] while standing still at a corner flag,
 * computes the inverse-variance weighted WGS-84 average of fresh, accurate samples.
 */
@SuppressLint("MissingPermission")
suspend fun sampleAveragedCornerFix(
    context: Context,
    durationMs: Long = 3_500L,
    onProgress: (sampleCount: Int, bestAccuracyMeters: Float) -> Unit = { _, _ -> },
): OneShotLocationResult {
    val fineGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    if (!fineGranted) {
        return OneShotLocationResult.Error("采集角旗需要精确定位权限")
    }

    val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        ?: return OneShotLocationResult.Error("当前设备不支持系统定位服务")

    if (!lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
        return OneShotLocationResult.Error("GPS 尚未开启，请打开手机定位")
    }

    val samples = Collections.synchronizedList(ArrayList<Location>())
    val startedAt = SystemClock.elapsedRealtimeNanos()
    val listener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            if (!location.isUsableCalibrationFix(startedAt)) return
            if (samples.lastOrNull()?.elapsedRealtimeNanos?.let { it >= location.elapsedRealtimeNanos } == true) return
            samples.add(location)
            onProgress(samples.size, samples.minOf { it.accuracy })
        }

        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
    }
    try {
        lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 500L, 0f, listener, Looper.getMainLooper())
        delay(durationMs)
    } catch (_: SecurityException) {
        return OneShotLocationResult.Error("请恢复精确定位权限后重试")
    } finally {
        runCatching { lm.removeUpdates(listener) }
    }

    val snapshot = synchronized(samples) { samples.toList() }
    if (snapshot.size < 2) {
        return OneShotLocationResult.Error("未收到足够的精确 GPS 定位（需至少 2 点，精度 ≤ 15 米），请在角旗处站稳后重试")
    }
    var sumW = 0.0
    var sumLat = 0.0
    var sumLng = 0.0
    var bestAcc = Float.MAX_VALUE
    for (loc in snapshot) {
        val acc = loc.accuracy.coerceAtLeast(2f)
        bestAcc = min(bestAcc, loc.accuracy)
        val w = 1.0 / (acc * acc)
        sumW += w
        sumLat += w * loc.latitude
        sumLng += w * loc.longitude
    }
    return OneShotLocationResult.Success(
        lat = sumLat / sumW,
        lng = sumLng / sumW,
        accuracyMeters = bestAcc,
    )
}

internal fun isUsableCalibrationFix(accuracyMeters: Float, fixTime: Long, startedAt: Long) =
    accuracyMeters > 0f && accuracyMeters <= 15f && fixTime >= startedAt

private fun Location.isUsableCalibrationFix(startedAt: Long) =
    hasAccuracy() && isUsableCalibrationFix(accuracy, elapsedRealtimeNanos, startedAt) &&
        latitude in -90.0..90.0 && longitude in -180.0..180.0

/** Streams continuous ~1Hz WGS-84 fixes for walking the perimeter of the pitch. */
@SuppressLint("MissingPermission")
fun observePerimeterGps(context: Context): Flow<GpsSample> = callbackFlow {
    val fineGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    if (!fineGranted) {
        close(IllegalStateException("未授予位置权限，请先允许精确位置访问"))
        return@callbackFlow
    }

    val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
    if (lm == null) {
        close(IllegalStateException("当前设备不支持系统定位服务"))
        return@callbackFlow
    }

    if (!lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
        close(IllegalStateException("GPS 定位未开启，请先打开系统位置开关"))
        return@callbackFlow
    }

    val startedAt = SystemClock.elapsedRealtimeNanos()
    val listener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            if (location.isUsableCalibrationFix(startedAt)) {
                trySend(
                    GpsSample(
                        lat = location.latitude,
                        lng = location.longitude,
                        accuracyMeters = location.accuracy,
                        timeMs = location.time.takeIf { it > 0L } ?: System.currentTimeMillis(),
                    ),
                )
            }
        }

        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
    }

    runCatching {
        lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0.5f, listener, Looper.getMainLooper())
    }.onFailure { err ->
        close(err)
        return@callbackFlow
    }

    awaitClose {
        runCatching { lm.removeUpdates(listener) }
    }
}

fun fitCornersFromPerimeter(samples: List<GpsSample>): List<DoubleArray>? =
    solvePerimeterCorners(samples.map { PitchGpsFix(it.lat, it.lng, it.accuracyMeters) })

private val COORD_REGEX = Regex("""^\s*(-?\d+(?:\.\d+)?)\s*[,，\s]\s*(-?\d+(?:\.\d+)?)\s*$""")

/**
 * UI-level venue / address / coordinate lookup using Android's built-in Geocoder (returns WGS-84).
 */
suspend fun searchPitchLocation(context: Context, query: String): PlaceSearchResult {
    val q = query.trim()
    if (q.isEmpty()) return PlaceSearchResult.Hits(emptyList())

    COORD_REGEX.matchEntire(q)?.let { m ->
        val lat = m.groupValues[1].toDoubleOrNull()
        val lng = m.groupValues[2].toDoubleOrNull()
        if (lat != null && lng != null && lat in -90.0..90.0 && lng in -180.0..180.0) {
            return PlaceSearchResult.Hits(
                listOf(
                    PlaceSearchHit(
                        title = "定位到坐标",
                        subtitle = String.format(Locale.US, "%.5f, %.5f", lat, lng),
                        lat = lat,
                        lng = lng,
                    ),
                ),
            )
        }
    }

    if (!Geocoder.isPresent()) {
        return PlaceSearchResult.Error("当前设备未提供系统地名解析服务，可直接拖动地图或输入「纬度, 经度」")
    }

    val geocoder = Geocoder(context, Locale.CHINA)
    val addresses: List<Address>? = withContext(Dispatchers.IO) {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                withTimeoutOrNull(6_000L) {
                    suspendCancellableCoroutine { cont ->
                        geocoder.getFromLocationName(
                            q,
                            5,
                            object : Geocoder.GeocodeListener {
                                override fun onGeocode(results: MutableList<Address>) {
                                    if (cont.isActive) cont.resume(results)
                                }

                                override fun onError(errorMessage: String?) {
                                    if (cont.isActive) cont.resume(emptyList())
                                }
                            },
                        )
                    }
                }
            } else {
                @Suppress("DEPRECATION")
                geocoder.getFromLocationName(q, 5).orEmpty()
            }
        }.getOrNull()
    }

    if (addresses == null) {
        return PlaceSearchResult.Error("地名解析服务暂不可用，请检查网络或直接拖动地图寻找球场")
    }
    val hits = addresses.filter { it.hasLatitude() && it.hasLongitude() }.map { addr ->
        val title = addr.featureName?.takeIf { it.isNotBlank() && it != q }
            ?: addr.thoroughfare?.takeIf { it.isNotBlank() }
            ?: addr.subLocality?.takeIf { it.isNotBlank() }
            ?: q
        val parts = listOfNotNull(addr.adminArea, addr.locality, addr.subLocality, addr.thoroughfare)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        val subtitle = parts.joinToString(" · ").ifBlank {
            String.format(Locale.US, "%.5f, %.5f", addr.latitude, addr.longitude)
        }
        PlaceSearchHit(title = title, subtitle = subtitle, lat = addr.latitude, lng = addr.longitude)
    }

    return if (hits.isEmpty()) {
        PlaceSearchResult.Error("未找到匹配地点，建议加上城市名搜索，或点右上定位后拖动地图")
    } else {
        PlaceSearchResult.Hits(hits)
    }
}
