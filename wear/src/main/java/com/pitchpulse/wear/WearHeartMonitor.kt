package com.pitchpulse.wear

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.health.services.client.HealthServices
import androidx.health.services.client.MeasureCallback
import androidx.health.services.client.data.Availability
import androidx.health.services.client.data.DataPointContainer
import androidx.health.services.client.data.DataType
import androidx.health.services.client.data.DataTypeAvailability
import androidx.health.services.client.data.DeltaDataType
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.TaskCompletionSource
import com.pitchpulse.protocol.WearHeartResponse
import com.pitchpulse.protocol.WearHeartStatus
import com.pitchpulse.protocol.WearProtocol
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

internal val wearHeartPermission: String
    get() = if (Build.VERSION.SDK_INT >= 36) "android.permission.health.READ_HEART_RATE"
    else Manifest.permission.BODY_SENSORS

internal fun Context.canReadWearHeart() = checkSelfPermission(wearHeartPermission) == PackageManager.PERMISSION_GRANTED

internal class WearHeartMonitor(private val context: Context) {
    private data class Sample(val bpm: Int, val stamp: Long) {
        fun response() = WearHeartResponse(WearHeartStatus.MEASURED, bpm,
            System.currentTimeMillis() - (SystemClock.elapsedRealtime() - stamp))
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val client by lazy { HealthServices.getClient(context).measureClient }
    private var dashboardActive = false
    private var dashboardJob: Job? = null
    private var latestSample: Sample? = null
    private val result = MutableStateFlow(WearHeartResponse(WearHeartStatus.OPEN_WATCH))

    fun showDashboard(visible: Boolean) {
        val shouldCapture = visible && context.canReadWearHeart()
        if (shouldCapture == dashboardActive) return
        dashboardActive = shouldCapture
        dashboardJob?.cancel()
        if (shouldCapture) {
            result.value = WearHeartResponse(WearHeartStatus.WAITING_FOR_SAMPLE)
            dashboardJob = scope.launch { captureDashboard() }
        } else {
            dashboardJob = null
            result.value = WearHeartResponse(WearHeartStatus.OPEN_WATCH)
        }
    }

    private fun recentSample(maxAge: Long = WearProtocol.HEART_FRESH_MS) = latestSample?.takeIf {
        SystemClock.elapsedRealtime() - it.stamp in 0L..maxAge
    }

    fun dashboardLabel(): String = when (result.value.status) {
        WearHeartStatus.MEASURED -> recentSample()?.let { "心率 ${it.bpm} bpm" } ?: "心率 · 等待新读数"
        WearHeartStatus.UNAVAILABLE -> "心率服务暂不可用"
        WearHeartStatus.PERMISSION -> "请允许读取心率"
        else -> "心率 · 请戴稳手表"
    }

    fun respond(): Task<ByteArray> {
        val reply = TaskCompletionSource<ByteArray>()
        scope.launch {
            val result = try {
                read()
            } catch (_: CancellationException) {
                WearHeartResponse(WearHeartStatus.OPEN_WATCH)
            }
            reply.setResult(result.encode())
        }
        return reply.task
    }

    private suspend fun read(): WearHeartResponse {
        val state = WearRecordingService.state.value
        if (!context.canReadWearHeart()) return WearHeartResponse(WearHeartStatus.PERMISSION)
        if (state.mode == RecordingMode.MATCH) {
            val match = withTimeoutOrNull(12_000L) {
                WearRecordingService.state.first { it.mode != RecordingMode.MATCH || it.currentHeartRate() > 0 }
            }
            val bpm = match?.currentHeartRate()?.takeIf { it > 0 }
            if (match != null && bpm != null) return Sample(bpm, match.heartRateAt).response()
            return WearHeartResponse(WearHeartStatus.WAITING_FOR_SAMPLE)
        }
        recentSample(maxAge = 90_000L)?.let { return it.response() }
        if (!dashboardActive) return WearHeartResponse(WearHeartStatus.OPEN_WATCH)
        return withTimeoutOrNull(17_000L) {
            result.first { it.status != WearHeartStatus.WAITING_FOR_SAMPLE &&
                (it.status != WearHeartStatus.MEASURED || recentSample() != null) }
        } ?: WearHeartResponse(WearHeartStatus.WAITING_FOR_SAMPLE)
    }

    private suspend fun captureDashboard() {
        try {
            captureAndroidSensor()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Log.i("PitchPulseHeart", "Android heart-rate sensor unavailable: ${failure.message}")
            try {
                captureHealthServices()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: SecurityException) {
                result.value = WearHeartResponse(WearHeartStatus.PERMISSION)
            } catch (measureFailure: Exception) {
                Log.i("PitchPulseHeart", "MeasureClient unavailable (${measureFailure.javaClass.simpleName}): ${measureFailure.message}")
                result.value = WearHeartResponse(WearHeartStatus.UNAVAILABLE)
            }
        }
    }

    private suspend fun captureHealthServices() {
        val capture = currentCoroutineContext()
        val failure = CompletableDeferred<Throwable>()
        val startedAt = SystemClock.elapsedRealtime()
        val callback = object : MeasureCallback {
            override fun onAvailabilityChanged(dataType: DeltaDataType<*, *>, availability: Availability) {
                if (capture.isActive && availability == DataTypeAvailability.UNAVAILABLE_DEVICE_OFF_BODY) {
                    noSample()
                }
            }

            override fun onRegistrationFailed(throwable: Throwable) {
                failure.complete(throwable)
            }

            override fun onDataReceived(data: DataPointContainer) {
                if (!capture.isActive) return
                val point = data.getData(DataType.HEART_RATE_BPM)
                    .filter { it.value.isFinite() && it.timeDurationFromBoot.toMillis() >= startedAt }
                    .maxByOrNull { it.timeDurationFromBoot } ?: return
                acceptSample(point.value, point.timeDurationFromBoot.toMillis(), startedAt)
            }
        }
        var registered = false
        try {
            val capabilities = withTimeoutOrNull(4_000L) { client.getCapabilitiesAsync().result() }
                ?: error("measurement capability request timed out")
            check(DataType.HEART_RATE_BPM in capabilities.supportedDataTypesMeasure) { "heart rate is absent from measurement capabilities" }
            client.registerMeasureCallback(DataType.HEART_RATE_BPM, context.mainExecutor, callback)
            registered = true
            throw failure.await()
        } finally {
            if (registered) withContext(NonCancellable) {
                runCatching {
                    withTimeoutOrNull(2_000L) { client.unregisterMeasureCallbackAsync(DataType.HEART_RATE_BPM, callback).result() }
                }
            }
        }
    }

    private suspend fun captureAndroidSensor() {
        val manager = context.getSystemService(SensorManager::class.java)
        val sensor = manager.getDefaultSensor(Sensor.TYPE_HEART_RATE, false)
            ?: manager.getDefaultSensor(Sensor.TYPE_HEART_RATE) ?: error("no Android heart-rate sensor")
        val capture = currentCoroutineContext()
        val startedAt = SystemClock.elapsedRealtime()
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                if (!capture.isActive) return
                if (event.accuracy <= SensorManager.SENSOR_STATUS_UNRELIABLE) {
                    noSample()
                    return
                }
                val rate = event.values.firstOrNull() ?: return
                acceptSample(rate.toDouble(), event.timestamp / 1_000_000L, startedAt)
            }

            override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) {
                if (capture.isActive && accuracy <= SensorManager.SENSOR_STATUS_UNRELIABLE) noSample()
            }
        }
        check(manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_NORMAL)) { "heart-rate listener registration failed" }
        Log.i("PitchPulseHeart", "Android heart-rate sensor active in dashboard")
        try {
            awaitCancellation()
        } finally {
            manager.unregisterListener(listener)
        }
    }

    private fun noSample() {
        result.value = WearHeartResponse(WearHeartStatus.WAITING_FOR_SAMPLE)
    }

    private fun acceptSample(value: Double, stamp: Long, startedAt: Long) {
        if (!value.isFinite() || stamp !in startedAt..(SystemClock.elapsedRealtime() + 1_000L)) return
        val bpm = value.roundToInt().takeIf { it in 30..240 } ?: return
        if (stamp < (latestSample?.stamp ?: 0L)) return
        val sample = Sample(bpm, stamp)
        if (result.value.status != WearHeartStatus.MEASURED) {
            Log.i("PitchPulseHeart", "Dashboard received a valid heart-rate sample")
        }
        latestSample = sample
        result.value = sample.response()
    }
}
