package com.pitchpulse.wear

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Looper
import android.os.SystemClock
import androidx.health.services.client.ExerciseUpdateCallback
import androidx.health.services.client.HealthServices
import androidx.health.services.client.data.Availability
import androidx.health.services.client.data.DataType
import androidx.health.services.client.data.ExerciseConfig
import androidx.health.services.client.data.ExerciseLapSummary
import androidx.health.services.client.data.ExerciseTrackedStatus
import androidx.health.services.client.data.ExerciseType
import androidx.health.services.client.data.ExerciseUpdate
import androidx.health.services.client.data.LocationAccuracy
import androidx.health.services.client.data.LocationAvailability
import androidx.health.services.client.data.WarmUpConfig
import com.pitchpulse.app.data.model.AttackSection
import com.pitchpulse.app.data.model.PitchConfig
import com.pitchpulse.app.data.model.resumeAttackSection
import com.pitchpulse.app.data.model.TrackPoint
import com.pitchpulse.app.data.model.UserSettings
import com.pitchpulse.app.domain.algorithm.HeatmapGenerator
import com.pitchpulse.app.domain.algorithm.MatchStatsCalculator
import com.pitchpulse.app.domain.algorithm.PitchCornerSolver
import com.pitchpulse.app.domain.algorithm.PitchGpsFix
import com.pitchpulse.app.domain.algorithm.PitchProjector
import com.pitchpulse.app.domain.algorithm.solvePerimeterCorners
import com.google.common.util.concurrent.ListenableFuture
import com.pitchpulse.protocol.WearProtocol
import com.pitchpulse.protocol.WearMatchSummary
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs
import kotlin.math.roundToInt

enum class RecordingMode { IDLE, MATCH, CORNERS, PERIMETER }

data class RecordingState(
    val mode: RecordingMode = RecordingMode.IDLE,
    val recordId: String? = null,
    val pitchId: String? = null,
    val starting: Boolean = false,
    val ending: Boolean = false,
    val capturingCorner: Boolean = false,
    val paused: Boolean = false,
    val half: Int = 1,
    val fixes: Int = 0,
    val heartRate: Int = 0,
    val heartRateAt: Long = 0L,
    val accuracy: Double? = null,
    val distanceMeters: Double? = null,
    val runningSince: Long = 0L,
    val elapsed: Long = 0L,
    val message: String = "",
    val savedMatchId: String? = null,
) {
    fun elapsedNow(): Long = elapsed + if (runningSince > 0L) SystemClock.elapsedRealtime() - runningSince else 0L

    fun currentHeartRate(): Int = if (!starting && !paused && !ending && heartRateAt > 0L &&
        SystemClock.elapsedRealtime() - heartRateAt in 0L..WearProtocol.HEART_FRESH_MS) heartRate else 0
}

class WearRecordingService : Service(), LocationListener {
    private data class Fix(
        val time: Long, val lat: Double, val lng: Double, val accuracy: Double,
        val speed: Double? = null, val heartRate: Int = 0, val estimated: Boolean = false,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val exercise by lazy { HealthServices.getClient(this).exerciseClient }
    private val sync get() = (application as WearApp).sync
    private val locations by lazy { getSystemService(LocationManager::class.java) }
    private val bootTime = System.currentTimeMillis() - SystemClock.elapsedRealtime()
    private var draft: File? = null
    private var stream: FileOutputStream? = null
    private var writer: BufferedWriter? = null
    private var callbackActive = false
    private var exerciseOwned = false
    private var locationActive = false
    private var lastFix: Fix? = null
    private val liveDistance = LiveMatchDistance()
    private var lastHeart = 0 to 0L
    private var lastSpeed = 0.0 to 0L
    private var attackSections = emptyList<AttackSection>()
    private val phaseChanges = mutableListOf<Pair<Long, Int>>()
    private val cornerSamples = mutableListOf<Fix>()
    private var startGpsAt = 0L
    private var registration = CompletableDeferred<Unit>()
    private var gpsReady = CompletableDeferred<Unit>()
    private var recordedPitch: PhonePitch? = null
    private var heartSum = 0L
    private var heartCount = 0
    private var peakHeart = 0
    private var endTime: Long? = null
    private var startJob: Job? = null

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            START_MATCH -> begin(RecordingMode.MATCH, intent.getStringExtra(WearProtocol.PITCH_ID),
                ownHalfOnRight = intent.getBooleanExtra(OWN_HALF_ON_RIGHT, false))
            START_MATCH_PENDING_PITCH -> begin(RecordingMode.MATCH, deferPitch = true)
            START_CORNERS -> begin(RecordingMode.CORNERS)
            START_PERIMETER -> begin(RecordingMode.PERIMETER)
            CORNER -> captureCorner()
            PAUSE -> changePause()
            RESUME -> changePause(resuming = true, switchedEnds = intent.getBooleanExtra(SWITCHED_ENDS, false))
            SECOND_HALF -> changePause(nextHalf = true, resuming = true,
                switchedEnds = intent.getBooleanExtra(SWITCHED_ENDS, false))
            SAVE -> if (state.value.mode != RecordingMode.IDLE && !state.value.ending) {
                if (state.value.mode == RecordingMode.PERIMETER && state.value.fixes < 8) {
                    state.value = state.value.copy(message = "已录 ${state.value.fixes} 点，至少需要 8 点")
                } else scope.launch { finish() }
            }
            CANCEL -> if (state.value.mode != RecordingMode.IDLE && !state.value.ending) scope.launch { finish(discard = true) }
        }
        return START_NOT_STICKY
    }

    private fun begin(
        mode: RecordingMode,
        verifiedPitchId: String? = null,
        ownHalfOnRight: Boolean = false,
        deferPitch: Boolean = false,
    ) {
        if (state.value.mode != RecordingMode.IDLE) return
        try {
            check(checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
                "需要精确定位权限"
            }
            check(locations.isProviderEnabled(LocationManager.GPS_PROVIDER)) { "请先打开手表定位" }
            recordedPitch = if (mode == RecordingMode.MATCH && !deferPitch) {
                val verified = sync.pitches.value.firstOrNull { it.id == verifiedPitchId && it.geometry != null }
                    ?: error("请重新选择并定位球场")
                sync.selectPitch(verified)
            } else null
            (application as WearApp).heartMonitor.showDashboard(false)
            val canReadHeart = mode == RecordingMode.MATCH && canReadWearHeart()
            showForeground(canReadHeart)
            endTime = null
            lastFix = null
            liveDistance.reset()
            lastHeart = 0 to 0L
            lastSpeed = 0.0 to 0L
            heartSum = 0L
            heartCount = 0
            peakHeart = 0
            phaseChanges.clear()
            attackSections = emptyList()
            val id = UUID.randomUUID().toString()
            state.value = RecordingState(mode = mode, recordId = id, pitchId = recordedPitch?.id,
                starting = true, message = "正在搜星")
            val file = sync.createDraft(id, recordedPitch)
            draft = file
            stream = FileOutputStream(file)
            writer = stream?.bufferedWriter()
            if (mode == RecordingMode.MATCH) startJob = scope.launch {
                try { startMatch(canReadHeart, ownHalfOnRight, warmUp = !deferPitch) } catch (_: kotlinx.coroutines.TimeoutCancellationException) {
                    finish(discard = true, failure = "连接手表运动服务超时，请重试")
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (e: Exception) { finish(discard = true, failure = e.message ?: "运动服务启动失败") }
            } else {
                startGpsAt = SystemClock.elapsedRealtimeNanos()
                locations.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, this, Looper.getMainLooper())
                locationActive = true
                state.value = state.value.copy(starting = false)
            }
        } catch (e: Exception) {
            scope.launch { finish(discard = true, failure = e.message ?: "无法开始记录") }
        }
    }

    private suspend fun startMatch(canReadHeart: Boolean, ownHalfOnRight: Boolean, warmUp: Boolean) {
        val capabilities = withTimeout(6000L) { exercise.getCapabilitiesAsync().result() }
        val type = listOf(ExerciseType.SOCCER, ExerciseType.RUNNING).firstOrNull {
            it in capabilities.supportedExerciseTypes &&
                DataType.LOCATION in capabilities.getExerciseTypeCapabilities(it).supportedDataTypes
        } ?: error("本机运动服务暂不支持 GPS 记录")
        val supported = capabilities.getExerciseTypeCapabilities(type).supportedDataTypes
        val metrics = setOf(DataType.LOCATION, DataType.SPEED, DataType.HEART_RATE_BPM).filterTo(mutableSetOf()) {
            it in supported && (it != DataType.HEART_RATE_BPM || canReadHeart)
        }
        val tracked = withTimeout(6000L) { exercise.getCurrentExerciseInfoAsync().result() }.exerciseTrackedStatus
        check(tracked != ExerciseTrackedStatus.OTHER_APP_IN_PROGRESS) { "请先结束手表上的其他运动记录" }
        if (tracked == ExerciseTrackedStatus.OWNED_EXERCISE_IN_PROGRESS) {
            withTimeoutOrNull(4000L) { exercise.endExerciseAsync().result() }
        }
        registration = CompletableDeferred()
        gpsReady = CompletableDeferred()
        exercise.setUpdateCallback(mainExecutor, exerciseCallback)
        callbackActive = true
        withTimeout(6000L) { registration.await() }
        if (warmUp) {
            try {
                withTimeout(4000L) { exercise.prepareExerciseAsync(WarmUpConfig(type, metrics - DataType.SPEED)).result() }
                withTimeoutOrNull(6000L) { gpsReady.await() }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                if (cancelled !is kotlinx.coroutines.TimeoutCancellationException) throw cancelled
            } catch (_: Exception) {
                // Some exercise types can record GPS but do not implement warm-up.
            }
        }
        if (state.value.ending) return
        withTimeout(6000L) {
            exercise.startExerciseAsync(ExerciseConfig(type, metrics, isAutoPauseAndResumeEnabled = false, isGpsEnabled = true)).result()
        }
        exerciseOwned = true
        val start = SystemClock.elapsedRealtime()
        phaseChanges += (bootTime + start) to 1
        attackSections = listOf(AttackSection(bootTime + start, attackLeft = ownHalfOnRight))
        state.value = state.value.copy(starting = false, runningSince = start, message = "")
        scope.launch {
            while (state.value.mode == RecordingMode.MATCH && !state.value.ending) {
                sendLive()
                delay(5000L)
            }
        }
    }

    private val exerciseCallback = object : ExerciseUpdateCallback {
        override fun onRegistered() { registration.complete(Unit) }
        override fun onRegistrationFailed(throwable: Throwable) { registration.completeExceptionally(throwable) }
        override fun onLapSummaryReceived(lapSummary: ExerciseLapSummary) = Unit
        override fun onAvailabilityChanged(dataType: DataType<*, *>, availability: Availability) {
            if (dataType == DataType.LOCATION && availability == LocationAvailability.ACQUIRED_UNTETHERED) gpsReady.complete(Unit)
        }

        override fun onExerciseUpdateReceived(update: ExerciseUpdate) {
            if (state.value.mode != RecordingMode.MATCH) return
            val data = update.latestMetrics
            val start = phaseChanges.firstOrNull()?.first
            val heart = data.getData(DataType.HEART_RATE_BPM)
                .map { it.value.roundToInt() to bootTime + it.timeDurationFromBoot.toMillis() }.filter { it.first in 30..240 }
            for ((value, time) in heart) {
                if (start == null || time < start || time <= lastHeart.second || time > (endTime ?: Long.MAX_VALUE) ||
                    phaseChanges.lastOrNull { it.first <= time }?.second == 0) continue
                heartSum += value
                heartCount++
                peakHeart = maxOf(peakHeart, value)
            }
            val speeds = data.getData(DataType.SPEED)
                .map { it.value to bootTime + it.timeDurationFromBoot.toMillis() }.filter { it.first in 0.0..12.0 }
            if (start != null) for (location in data.getData(DataType.LOCATION).sortedBy { it.timeDurationFromBoot }) {
                val stamp = bootTime + location.timeDurationFromBoot.toMillis()
                if (stamp < start || stamp <= (lastFix?.time ?: 0L) || stamp > (endTime ?: Long.MAX_VALUE)) continue
                val (segmentStart, phase) = phaseChanges.lastOrNull { it.first <= stamp } ?: continue
                if (phase == 0) continue
                val measured = (location.accuracy as? LocationAccuracy)?.horizontalPositionErrorMeters?.takeIf { it.isFinite() && it > 0 }
                val hr = (heart + lastHeart).filter { abs(stamp - it.second) <= 8000L }.minByOrNull { abs(stamp - it.second) }
                val speed = (speeds + lastSpeed).filter { abs(stamp - it.second) <= 1000L }.minByOrNull { abs(stamp - it.second) }
                record(Fix(stamp, location.value.latitude, location.value.longitude, measured ?: 10.0,
                    speed?.first, hr?.first ?: 0, measured == null), phase, segmentStart)
            }
            heart.maxByOrNull { it.second }?.takeIf { it.second >= lastHeart.second }?.let {
                lastHeart = it
                state.value = state.value.copy(heartRate = it.first, heartRateAt = it.second - bootTime)
            }
            speeds.maxByOrNull { it.second }?.takeIf { it.second >= lastSpeed.second }?.let { lastSpeed = it }
            if (exerciseOwned && update.exerciseStateInfo.state.isEnded && !state.value.ending) {
                exerciseOwned = false
                scope.launch { finish() }
            }
        }
    }

    private fun changePause(nextHalf: Boolean = false, resuming: Boolean = false, switchedEnds: Boolean = false) {
        val previous = state.value
        if (previous.mode != RecordingMode.MATCH || previous.starting || previous.ending || previous.paused != resuming) return
        val now = SystemClock.elapsedRealtime()
        val half = if (nextHalf) 2 else previous.half
        if (previous.paused) {
            phaseChanges += (bootTime + now) to half
            attackSections = attackSections.resumeAttackSection(bootTime + now, switchedEnds)
            state.value = previous.copy(paused = false, half = half, runningSince = now)
            scope.launch { runCatching { exercise.resumeExerciseAsync().result() }.onFailure { commandFailed() } }
        } else {
            phaseChanges += (bootTime + now) to 0
            state.value = previous.copy(paused = true, runningSince = 0, elapsed = previous.elapsedNow())
            lastFix?.let { runCatching { writeFix(it.copy(time = bootTime + now, speed = null, heartRate = 0), 0) } }
            scope.launch { runCatching { exercise.pauseExerciseAsync().result() }.onFailure { commandFailed() } }
        }
        sendLive()
    }

    private fun commandFailed() {
        if (!state.value.ending) state.value = state.value.copy(message = "运动服务暂未确认操作")
    }

    override fun onLocationChanged(location: Location) {
        val mode = state.value.mode
        if (mode != RecordingMode.CORNERS && mode != RecordingMode.PERIMETER) return
        if (!location.hasAccuracy() || location.elapsedRealtimeNanos < startGpsAt ||
            SystemClock.elapsedRealtimeNanos() - location.elapsedRealtimeNanos > 8_000_000_000L) return
        state.value = state.value.copy(accuracy = location.accuracy.toDouble())
        if (location.accuracy !in 0.1f..15f || state.value.ending) return
        val current = Fix(location.time, location.latitude, location.longitude, location.accuracy.toDouble())
        if (mode == RecordingMode.PERIMETER) record(current, 1)
        else if (state.value.capturingCorner && current.time > (cornerSamples.lastOrNull()?.time ?: 0L)) cornerSamples += current
    }

    private fun captureCorner() {
        if (state.value.mode != RecordingMode.CORNERS || state.value.capturingCorner || state.value.ending) return
        cornerSamples.clear()
        state.value = state.value.copy(capturingCorner = true, message = "请原地停留 6 秒")
        scope.launch {
            delay(6000L)
            if (state.value.ending || state.value.mode != RecordingMode.CORNERS) return@launch
            state.value = state.value.copy(capturingCorner = false)
            if (cornerSamples.size < 2) {
                state.value = state.value.copy(message = "定位精度不足，请重试")
                return@launch
            }
            val weights = cornerSamples.map { 1.0 / (it.accuracy * it.accuracy) }
            val sum = weights.sum()
            val point = Fix(
                cornerSamples.last().time,
                cornerSamples.zip(weights).sumOf { it.first.lat * it.second } / sum,
                cornerSamples.zip(weights).sumOf { it.first.lng * it.second } / sum,
                cornerSamples.minOf { it.accuracy },
            )
            record(point, 1)
            state.value = state.value.copy(message = "角旗已记录")
            if (state.value.fixes == 4) finish()
        }
    }

    private fun record(fix: Fix, phase: Int, segmentStart: Long? = null) {
        if (fix.lat !in -90.0..90.0 || fix.lng !in -180.0..180.0 || fix.time <= (lastFix?.time ?: 0L)) return
        try {
            writeFix(fix, phase)
            if (segmentStart != null) liveDistance.add(
                TrackPoint(
                    t = fix.time, lat = fix.lat, lng = fix.lng, acc = fix.accuracy.toFloat(),
                    spd = fix.speed?.toFloat() ?: 0f, spdValid = fix.speed != null, accEstimated = fix.estimated,
                ),
                segmentStart,
            )
            lastFix = fix
            val count = state.value.fixes + 1
            if (count % 12 == 0) writer?.flush()
            state.value = state.value.copy(fixes = count, accuracy = fix.accuracy, distanceMeters = liveDistance.meters)
        } catch (_: Exception) {
            if (!state.value.ending) scope.launch { finish(discard = true, failure = "存储失败，请检查剩余空间") }
        }
    }

    private fun writeFix(fix: Fix, phase: Int) {
        checkNotNull(writer).apply {
            append(JSONObject().put("t", fix.time).put("lat", fix.lat).put("lng", fix.lng)
                .put("acc", fix.accuracy).put("spd", fix.speed ?: 0.0).put("spdValid", fix.speed != null)
                .put("hr", fix.heartRate).put("p", phase).put("accEstimated", fix.estimated).toString())
            newLine()
        }
    }

    private suspend fun finish(discard: Boolean = false, failure: String? = null) {
        val current = state.value
        if (current.ending) return
        val duration = current.elapsedNow()
        endTime = bootTime + SystemClock.elapsedRealtime()
        state.value = current.copy(ending = true, elapsed = duration, runningSince = 0L)
        startJob?.takeIf { it != coroutineContext[Job] }?.cancel()
        if (exerciseOwned) {
            runCatching { withTimeout(3500L) { exercise.flushAsync().result() } }
            runCatching { withTimeout(3500L) { exercise.endExerciseAsync().result() } }
            exerciseOwned = false
        }
        if (callbackActive) {
            exercise.clearUpdateCallbackAsync(exerciseCallback)
            callbackActive = false
        }
        if (locationActive) { locations.removeUpdates(this); locationActive = false }
        val recorded = state.value.fixes
        val isMatch = current.mode == RecordingMode.MATCH
        val minimum = when (current.mode) {
            RecordingMode.MATCH -> WearProtocol.MIN_MATCH_FIXES
            RecordingMode.CORNERS -> 4
            else -> 8
        }
        var completedMessage = "已保存在手表，等待手机"
        var savedMatchId: String? = null
        val result = runCatching {
            writer?.flush()
            stream?.fd?.sync()
            writer?.close()
            val file = draft
            if (file != null) {
                if (discard) sync.discardDraft(file)
                else if (isMatch) {
                    val points = runCatching { sync.tracks.parse(file).points }.getOrDefault(emptyList())
                    val canSync = points.count { it.p != TrackPoint.PHASE_PAUSED &&
                        it.acc in 0.1f..WearProtocol.MAX_FIX_ACCURACY_METERS } >= minimum
                    val summary = WearMatchSummary(file.nameWithoutExtension,
                        phaseChanges.firstOrNull()?.first ?: System.currentTimeMillis(),
                        recordedPitch?.name ?: "待定球场", duration,
                        if (heartCount > 0) (heartSum / heartCount).toInt() else 0, peakHeart,
                        pitchId = recordedPitch?.id, needsMoreFixes = !canSync,
                        directionsAligned = recordedPitch != null && attackSections.isNotEmpty())
                    sync.sealMatch(file, canSync, attackSections, pendingPitch = recordedPitch == null)
                    sync.saveSummary(summary)
                    savedMatchId = summary.id
                    val analysis = runCatching { makeRecap(summary, points) }.getOrNull()
                    if (analysis != null) sync.saveSummary(analysis)
                    if (!canSync) completedMessage = "记录已保存 · GPS 点不足，暂无法同步"
                } else {
                    val field = if (recorded < minimum) null else fitPitch(file, current.mode)
                    sync.discardDraft(file)
                    if (field == null) completedMessage = "未能拟合球场，请沿边线重测"
                    else {
                        sync.draftPitch.value = field
                        completedMessage = "确认球场范围"
                    }
                }
            }
        }
        if (isMatch && !current.starting) sendLive(ended = true)
        writer = null
        state.value = RecordingState(savedMatchId = savedMatchId, message = failure ?: when {
            result.isFailure -> "保存失败，请检查剩余空间"
            discard -> "已取消"
            else -> completedMessage
        })
        if (isMatch) sync.refresh(sendPending = true)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private suspend fun fitPitch(file: File, mode: RecordingMode): PhonePitch? {
        val points = sync.tracks.parse(file).points
        return withContext(Dispatchers.Default) {
            val corners = if (mode == RecordingMode.CORNERS) {
                points.takeIf { it.size == 4 }?.map { doubleArrayOf(it.lat, it.lng) }
            } else solvePerimeterCorners(points.map { PitchGpsFix(it.lat, it.lng, it.acc) })
            val solution = corners?.let(PitchCornerSolver::solve) ?: return@withContext null
            if (solution.lengthMeters !in 15f..180f || solution.widthMeters !in 10f..120f ||
                solution.maxCornerResidualMeters > 8f || solution.skewDegrees > 20f) return@withContext null
            val name = "球场 " + SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(Date())
            val pitch = PitchConfig(file.nameWithoutExtension, name,
                PitchConfig.closestType(solution.lengthMeters, solution.widthMeters),
                solution.centerLat, solution.centerLng, solution.lengthMeters, solution.widthMeters, solution.bearingDegrees)
            PhonePitch(pitch.id, pitch.name, null, pitch)
        }
    }

    private suspend fun makeRecap(summary: WearMatchSummary, points: List<TrackPoint>): WearMatchSummary {
        val geometry = recordedPitch?.geometry ?: return summary
        if (points.isEmpty()) return summary
        val (stats, bitmap) = withContext(Dispatchers.Default) {
            val calculator = MatchStatsCalculator()
            val analysis = calculator.analyze(points, pitch = geometry)
            val projected = PitchProjector(geometry).project(analysis.clean, swapSecondHalf = true,
                attackSections = attackSections)
            analysis.stats to projected.takeIf { it.isNotEmpty() }
                ?.let { HeatmapGenerator.generate(it, UserSettings.DEFAULT_HEATMAP_SIGMA) }
        }
        val hasHeat = bitmap?.let { sync.storeLocalHeat(summary.id, it) } == true
        return summary.copy(meters = stats.totalDistanceMeters.toDouble(), sprints = stats.sprintCount,
            speedKmh = stats.maxSpeedKmh.toDouble(), heatAvailable = hasHeat)
    }

    private fun sendLive(ended: Boolean = false) {
        val id = draft?.nameWithoutExtension ?: return
        val current = state.value
        sync.sendLive(JSONObject().put("id", id).put("sentAt", System.currentTimeMillis())
            .put("pitch", recordedPitch?.name.orEmpty()).put("elapsed", current.elapsedNow())
            .put("fixes", current.fixes).put("heart", current.currentHeartRate())
            .put("paused", current.paused).put("ended", ended))
    }

    private fun showForeground(heart: Boolean) {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel("recording", "PitchPulse 记录", NotificationManager.IMPORTANCE_LOW),
        )
        val tap = PendingIntent.getActivity(this, 0, Intent(this, WearMainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(this, "recording").setSmallIcon(R.drawable.ic_pulse)
            .setContentTitle("PitchPulse").setContentText("正在记录").setOngoing(true).setContentIntent(tap).build()
        var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        if (Build.VERSION.SDK_INT >= 34 && heart) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH
        startForeground(1, notification, type)
    }

    override fun onDestroy() {
        if (locationActive) locations.removeUpdates(this)
        if (callbackActive) exercise.clearUpdateCallbackAsync(exerciseCallback)
        if (exerciseOwned) exercise.endExerciseAsync()
        runCatching { writer?.close() }
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        val state = MutableStateFlow(RecordingState())
        const val START_MATCH = "startMatch"
        const val START_MATCH_PENDING_PITCH = "startMatchPendingPitch"
        const val START_CORNERS = "startCorners"
        const val START_PERIMETER = "startPerimeter"
        const val CORNER = "corner"
        const val PAUSE = "pause"
        const val RESUME = "resume"
        const val OWN_HALF_ON_RIGHT = "ownHalfOnRight"
        const val SWITCHED_ENDS = "switchedEnds"
        const val SECOND_HALF = "secondHalf"
        const val SAVE = "save"
        const val CANCEL = "cancel"
    }
}

internal suspend fun <T> ListenableFuture<T>.result(): T = suspendCancellableCoroutine { continuation ->
    addListener({
        try { continuation.resume(get()) } catch (e: Exception) {
            continuation.resumeWithException((e as? java.util.concurrent.ExecutionException)?.cause ?: e)
        }
    }, java.util.concurrent.Executor { it.run() })
    continuation.invokeOnCancellation { cancel(true) }
}
