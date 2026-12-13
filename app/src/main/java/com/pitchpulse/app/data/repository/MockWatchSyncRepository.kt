package com.pitchpulse.app.data.repository

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ExerciseRoute
import androidx.health.connect.client.records.ExerciseRouteResult
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import com.google.android.gms.wearable.ChannelClient
import com.google.android.gms.wearable.MessageClient
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.Wearable
import com.pitchpulse.app.data.diagnostics.FieldDiagnostics
import com.pitchpulse.app.data.file.TrackFileStore
import com.pitchpulse.app.data.local.newMatchEntity
import com.pitchpulse.app.data.model.MatchSource
import com.pitchpulse.app.data.model.PlayerPosition
import com.pitchpulse.app.data.model.TrackPoint
import com.pitchpulse.app.data.model.decodedAttackSections
import com.pitchpulse.app.data.model.withinRecording
import com.pitchpulse.app.data.settings.SettingsRepository
import com.pitchpulse.app.domain.algorithm.HalfTimeDetector
import com.pitchpulse.app.domain.algorithm.GeoMath
import com.pitchpulse.app.domain.algorithm.MatchStatsCalculator
import com.pitchpulse.app.domain.algorithm.PitchEstimator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.time.Instant
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.reflect.KClass

/**
 * Wear OS / Health Connect watch integration repository.
 *
 * - Discovers connected Wear OS watches via GMS Wearable Data Layer (`NodeClient`) with Bluetooth
 *   bonded/active device fallback (recognizing Galaxy Watch 5 / Wear OS watches even on CN ROMs).
 * - Listens on Wearable `ChannelClient` & `MessageClient` (`/pitchpulse/track_jsonl`) for live or
 *   post-match JSONL track transfers from a watch companion app.
 * - Reads real watch biometrics (`HeartRateRecord`, `RestingHeartRateRecord`,
 *   `OxygenSaturationRecord`, `ExerciseSessionRecord` + `ExerciseRoute`) via Jetpack Health
 *   Connect, automatically calibrating max/resting HR and enriching stored matches.
 */
class MockWatchSyncRepository(
    private val context: Context,
    private val trackStore: TrackFileStore,
    private val pitchRepository: PitchRepository,
    private val matchRepository: MatchRepository,
    private val thumbnails: ThumbnailRepository,
    private val settingsRepository: SettingsRepository,
    private val liveSessionRepository: LiveSessionRepository? = null,
) : WatchSyncRepository {

    private data class TimedSample(
        val timeMs: Long,
        val value: Int,
        val dataOrigin: String,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val importLock = Mutex()
    private val pendingSessionCache = java.util.concurrent.ConcurrentHashMap<String, ExerciseSessionRecord>()
    @Volatile private var cachedHrSamples: List<TimedSample> = emptyList()
    @Volatile private var cachedSpo2Samples: List<TimedSample> = emptyList()

    private val _state = MutableStateFlow<WatchConnectionState>(WatchConnectionState.AwaitingWatch())
    override val connectionState: StateFlow<WatchConnectionState> = _state.asStateFlow()

    private val _health = MutableStateFlow(WatchHealthSnapshot())
    override val healthSnapshot: StateFlow<WatchHealthSnapshot> = _health.asStateFlow()

    override val requiredHealthPermissions: Set<String> = setOf(
        HealthPermission.getReadPermission(HeartRateRecord::class),
        HealthPermission.getReadPermission(RestingHeartRateRecord::class),
        HealthPermission.getReadPermission(OxygenSaturationRecord::class),
        HealthPermission.getReadPermission(ExerciseSessionRecord::class),
    )

    private val channelCallback = object : ChannelClient.ChannelCallback() {
        override fun onChannelOpened(channel: ChannelClient.Channel) {
            if (channel.path != PATH_TRACK_JSONL || !WearBridge.syncAllowed(context)) return
            scope.launch {
                val temp = File(context.cacheDir, "wear-ch-${UUID.randomUUID()}.jsonl")
                runCatching {
                    val stream = Wearable.getChannelClient(context).getInputStream(channel).await()
                    stream.use { input -> temp.outputStream().use { out -> input.copyTo(out) } }
                    importTrackJsonl(temp, ImportOptions(source = MatchSource.WATCH))
                    refreshConnection()
                }
                temp.delete()
            }
        }
    }

    private val messageListener = MessageClient.OnMessageReceivedListener { event: MessageEvent ->
        if (event.path != PATH_TRACK_JSONL || event.data.isEmpty() || !WearBridge.syncAllowed(context)) return@OnMessageReceivedListener
        scope.launch {
            val temp = File(context.cacheDir, "wear-msg-${UUID.randomUUID()}.jsonl")
            runCatching {
                temp.writeBytes(event.data)
                importTrackJsonl(temp, ImportOptions(source = MatchSource.WATCH))
                refreshConnection()
            }
            temp.delete()
        }
    }

    init {
        runCatching { Wearable.getChannelClient(context).registerChannelCallback(channelCallback) }
        runCatching { Wearable.getMessageClient(context).addListener(messageListener) }
        scope.launch { refreshConnection() }
    }

    override suspend fun importTrackJsonl(file: File, options: ImportOptions): ImportResult =
        importLock.withLock { importTrack(file, options) }

    private suspend fun importTrack(file: File, options: ImportOptions): ImportResult {
        val parsed = trackStore.parse(file)
        val points = parsed.points.sortedBy { it.t }
        require(points.size >= MIN_POINTS) {
            "有效轨迹点不足（${points.size} 个，至少需要 $MIN_POINTS 个；跳过 ${parsed.skippedLines} 行无法解析的数据）"
        }

        val firstFix = points.first().t
        val lastFix = points.last().t
        val startMs = if (options.deferPitch) {
            options.attackSections.firstOrNull()?.startTimeMs?.takeIf { it in 1L..firstFix } ?: firstFix
        } else firstFix
        val endMs = if (options.deferPitch) maxOf(lastFix, options.attackSections.lastOrNull()?.startTimeMs ?: lastFix)
            else lastFix
        val liveSession = when {
            options.deferPitch || options.source == MatchSource.SIMULATION -> null
            options.liveSessionId != null -> liveSessionRepository?.getById(options.liveSessionId)
                ?.takeIf { it.status == LiveSessionRepository.STATUS_PENDING_IMPORT }
                ?: error("这场比赛已导入或已不存在，请返回比赛列表")
            options.source == MatchSource.WATCH -> {
                val candidate = liveSessionRepository?.findUniquePendingMatch(startMs, endMs)
                val pitch = candidate?.let { pitchRepository.getPitch(it.pitchId) }
                val centroid = pitch?.let { PitchEstimator.centroid(points) }
                candidate?.takeIf {
                    (options.preferredPitchId == null || it.pitchId == options.preferredPitchId) &&
                        pitch != null && centroid != null &&
                        GeoMath.distanceMeters(centroid[0], centroid[1], pitch.centerLat, pitch.centerLng) <=
                        maxOf(100.0, Math.hypot(pitch.lengthMeters.toDouble(), pitch.widthMeters.toDouble()))
                }
            }
            else -> null
        }
        val resolvedPreferredPitch = options.preferredPitchId ?: liveSession?.pitchId
        val resolvedPosition = options.position ?: liveSession?.position?.let {
            runCatching { PlayerPosition.valueOf(it) }.getOrNull()
        }
        val recordedDirections = options.attackSections.ifEmpty {
            liveSession?.attackSectionsJson?.decodedAttackSections().orEmpty()
        }
        // The pending timeline is relative to kickoff, including direction changes before the first fix.
        val attackSections = if (options.deferPitch) recordedDirections else recordedDirections.withinRecording(startMs, endMs)
        val initialAttackLeft = attackSections.firstOrNull()?.attackLeft ?: false
        val secondHalfAttack = points.firstOrNull { it.p == TrackPoint.PHASE_SECOND_HALF }?.t?.let { second ->
            attackSections.lastOrNull { it.startTimeMs <= second }
        }
        val resolvedSwap = secondHalfAttack?.let { it.attackLeft != initialAttackLeft }
            ?: (options.swapSecondHalf ?: liveSession?.swappedSides ?: !options.deferPitch)

        val resolution = if (options.deferPitch) null else pitchRepository.resolveForTrack(points, resolvedPreferredPitch)
        val pitch = resolution?.pitch
        val settings = settingsRepository.current()
        val calibrated = if (options.source != MatchSource.SIMULATION) {
            val peak = withContext(Dispatchers.Default) { MatchStatsCalculator.detectSustainedPeakHr(points) }
            settings.autoCalibratedMaxHr(peak)?.also { settingsRepository.update(it) }
        } else {
            null
        }
        val effectiveSettings = calibrated ?: settings
        val stats = withContext(Dispatchers.Default) {
            MatchStatsCalculator(MatchStatsCalculator.Config.from(effectiveSettings)).analyze(points, pitch = pitch).stats
        }

        val matchId = UUID.randomUUID().toString()
        val target = trackStore.fileFor(matchId)
        val entity = newMatchEntity(
            id = matchId,
            pitchId = pitch?.id,
            startTime = startMs,
            endTime = endMs,
            source = options.source,
            position = resolvedPosition,
            trackFileName = target.name,
            stats = stats,
            swapSecondHalf = resolvedSwap,
            invertAttackDirection = initialAttackLeft,
            externalSessionId = options.externalSessionId,
            dataOrigin = options.dataOrigin,
            liveSessionId = liveSession?.id,
            attackSections = attackSections,
        )
        withContext(Dispatchers.IO + NonCancellable) {
            try {
                trackStore.write(target, points)
                matchRepository.insert(entity)
            } catch (e: Exception) {
                target.delete()
                throw e
            }
        }
        if (pitch != null) runCatching {
            thumbnails.generate(
                matchId = matchId,
                pitch = pitch,
                points = points,
                settings = effectiveSettings,
                swapSecondHalf = resolvedSwap,
                invertAttackDirection = initialAttackLeft,
                attackSections = attackSections,
            )
        }

        return ImportResult(
            matchId = matchId,
            pitch = pitch,
            pitchAutoCreated = resolution?.autoCreated ?: false,
            pitchDistanceMeters = resolution?.distanceMeters ?: 0.0,
            stats = stats,
            skippedLines = parsed.skippedLines,
            calibratedMaxHr = calibrated?.maxHr,
        )
    }

    override suspend fun refreshConnection() = withContext(Dispatchers.IO) {
        val nodes = runCatching {
            withTimeoutOrNull(1_500L) {
                Wearable.getNodeClient(context).connectedNodes.await()
            }.orEmpty()
        }.getOrDefault(emptyList())

        val lastSync = _health.value.lastSyncedAt
        val primaryNode = nodes.sortedByDescending { it.isNearby }.firstOrNull()
        if (primaryNode != null) {
            _state.value = WatchConnectionState.Connected(
                deviceName = primaryNode.displayName.ifBlank { "Wear OS 手表" },
                channelLabel = "Wear OS 数据层",
                activeLink = primaryNode.isNearby,
                lastSyncAt = lastSync,
            )
        } else {
            val btResult = inspectBluetoothWatch()
            if (btResult != null) {
                _state.value = btResult.copy(lastSyncAt = lastSync)
            } else {
                val missingBtPerm = !hasBluetoothPermission()
                _state.value = WatchConnectionState.AwaitingWatch(
                    message = if (missingBtPerm) {
                        "请授权蓝牙权限以识别已配对的 Wear OS 手表"
                    } else {
                        "未检测到已配对的 Wear OS 手表（请先在系统蓝牙或穿戴应用配对）"
                    },
                    needsBluetoothPermission = missingBtPerm,
                )
            }
        }

        FieldDiagnostics.record(context) {
            val state = _state.value
            val stateName = when {
                primaryNode != null -> if (primaryNode.isNearby) "nearby" else "remote"
                state is WatchConnectionState.Connected -> "bluetooth_only"
                state is WatchConnectionState.AwaitingWatch && state.needsBluetoothPermission -> "permission_required"
                else -> "unavailable"
            }
            "wear_connection state=$stateName peers=${nodes.size}"
        }
        val sdkStatus = runCatching { HealthConnectClient.getSdkStatus(context) }
            .getOrDefault(HealthConnectClient.SDK_UNAVAILABLE)
        val hcAvail = sdkStatus == HealthConnectClient.SDK_AVAILABLE
        var hrGranted = false
        var exGranted = false
        var allGranted = false
        if (hcAvail) {
            runCatching {
                val granted = HealthConnectClient.getOrCreate(context).permissionController.getGrantedPermissions()
                hrGranted = HealthPermission.getReadPermission(HeartRateRecord::class) in granted
                exGranted = HealthPermission.getReadPermission(ExerciseSessionRecord::class) in granted
                allGranted = requiredHealthPermissions.all { it in granted }
            }
        }
        _health.update {
            it.copy(
                healthConnectAvailable = hcAvail,
                permissionsGranted = allGranted,
                hrPermissionGranted = hrGranted,
                exercisePermissionGranted = exGranted,
            )
        }
    }

    override suspend fun syncWatchHealthData(): String = withContext(Dispatchers.IO) {
        refreshConnection()

        val sdkStatus = runCatching { HealthConnectClient.getSdkStatus(context) }
            .getOrDefault(HealthConnectClient.SDK_UNAVAILABLE)
        if (sdkStatus != HealthConnectClient.SDK_AVAILABLE) {
            val msg = if (sdkStatus == HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED) {
                "请更新系统 Health Connect 组件后再同步"
            } else {
                "当前系统未启用 Health Connect 服务"
            }
            _health.update { it.copy(healthConnectAvailable = false, statusMessage = msg) }
            return@withContext msg
        }

        val client = HealthConnectClient.getOrCreate(context)
        val grantedResult = runCatching { client.permissionController.getGrantedPermissions() }
        if (grantedResult.isFailure) {
            val msg = "检查 Health Connect 权限失败：${grantedResult.exceptionOrNull()?.message ?: "未知错误"}"
            _health.update { it.copy(statusMessage = msg, readErrors = listOf(msg)) }
            return@withContext msg
        }
        val granted = grantedResult.getOrThrow()
        val permHeartRate = HealthPermission.getReadPermission(HeartRateRecord::class)
        val permRestingHr = HealthPermission.getReadPermission(RestingHeartRateRecord::class)
        val permSpo2 = HealthPermission.getReadPermission(OxygenSaturationRecord::class)
        val permExercise = HealthPermission.getReadPermission(ExerciseSessionRecord::class)
        val canReadHr = permHeartRate in granted
        val canReadExercise = permExercise in granted
        val allGranted = requiredHealthPermissions.all { it in granted }
        if (!canReadHr && !canReadExercise && permRestingHr !in granted && permSpo2 !in granted) {
            val msg = "请在弹窗中授予 Health Connect 心率、血氧与运动读取权限"
            _health.update {
                it.copy(
                    healthConnectAvailable = true,
                    permissionsGranted = false,
                    hrPermissionGranted = false,
                    exercisePermissionGranted = false,
                    statusMessage = msg,
                )
            }
            return@withContext msg
        }

        val now = Instant.now()
        val windowStart = now.minusSeconds(30L * 24L * 3600L)
        val filter = TimeRangeFilter.between(windowStart, now)
        val readErrors = ArrayList<String>()

        val hrRecords = if (canReadHr) {
            readAllRecordsSafe(client, HeartRateRecord::class, filter, "心率", readErrors)
        } else {
            emptyList()
        }
        val hrSamples = hrRecords
            .flatMap { rec ->
                val origin = rec.metadata.dataOrigin.packageName
                rec.samples.map { TimedSample(it.time.toEpochMilli(), it.beatsPerMinute.toInt(), origin) }
            }
            .filter { it.value in 30..240 }
            .sortedBy { it.timeMs }

        val restingRecords = if (permRestingHr in granted) {
            readAllRecordsSafe(client, RestingHeartRateRecord::class, filter, "静息心率", readErrors)
        } else {
            emptyList()
        }
        val latestRestingHr = restingRecords
            .maxByOrNull { it.time }
            ?.beatsPerMinute
            ?.toInt()
            ?.takeIf { it in 35..120 }

        val spo2Records = if (permSpo2 in granted) {
            readAllRecordsSafe(client, OxygenSaturationRecord::class, filter, "血氧", readErrors)
        } else {
            emptyList()
        }
        val spo2Samples = spo2Records
            .map {
                TimedSample(
                    timeMs = it.time.toEpochMilli(),
                    value = it.percentage.value.roundToInt(),
                    dataOrigin = it.metadata.dataOrigin.packageName,
                )
            }
            .filter { it.value in 70..100 }
            .sortedBy { it.timeMs }

        val exerciseRecords = if (canReadExercise) {
            readAllRecordsSafe(client, ExerciseSessionRecord::class, filter, "运动记录", readErrors)
        } else {
            emptyList()
        }

        cachedHrSamples = hrSamples
        cachedSpo2Samples = spo2Samples

        val latestHr = hrSamples.lastOrNull()?.value
        val peakHr = hrSamples.maxOfOrNull { it.value }
        val latestSpo2 = spo2Samples.lastOrNull()?.value

        // Update personal profile (resting HR + sustained peak max HR auto-calibration)
        var settings = settingsRepository.current()
        var settingsChanged = false
        if (latestRestingHr != null && latestRestingHr in 35..95) {
            val clampedRest = latestRestingHr.coerceAtMost(settings.maxHr - 20)
            if (clampedRest != settings.restingHr) {
                settings = settings.copy(restingHr = clampedRest)
                settingsChanged = true
            }
        }
        if (hrSamples.size >= 5) {
            val hrAsTrack = hrSamples.map { TrackPoint(t = it.timeMs, lat = 0.0, lng = 0.0, hr = it.value, p = 1) }
            val sustainedPeak = MatchStatsCalculator.detectSustainedPeakHr(hrAsTrack)
            val calibrated = settings.autoCalibratedMaxHr(sustainedPeak)
            if (calibrated != null) {
                settings = calibrated
                settingsChanged = true
            }
        }
        if (settingsChanged) settingsRepository.update(settings)

        // Import football ExerciseSessionRecords and expose ConsentRequired sessions to UI
        var importedRoutes = 0
        var skippedNonFootball = 0
        val pendingRoutes = ArrayList<PendingRouteSession>()
        val existingDenied = _health.value.pendingRouteSessions.associate { it.sessionId to it.consentDenied }
        pendingSessionCache.clear()

        val importedExtIds = matchRepository.getAllEntities().mapNotNull { it.externalSessionId }.toMutableSet()

        for (session in exerciseRecords.sortedByDescending { it.startTime }) {
            val extId = session.metadata.id
            val origin = session.metadata.dataOrigin.packageName
            val sStart = session.startTime.toEpochMilli()
            val sEnd = session.endTime.toEpochMilli()

            if (!isFootballExercise(session)) {
                skippedNonFootball++
                continue
            }

            if (extId in importedExtIds) {
                continue
            }

            when (val routeResult = session.exerciseRouteResult) {
                is ExerciseRouteResult.Data -> {
                    val locations = routeResult.exerciseRoute.route
                    if (locations.size < MIN_POINTS) continue
                    if (importRouteLocations(locations, extId, origin, sStart, sEnd, hrSamples, spo2Samples)) {
                        importedExtIds += extId
                        importedRoutes++
                    }
                }
                is ExerciseRouteResult.ConsentRequired -> {
                    pendingSessionCache[extId] = session
                    pendingRoutes += PendingRouteSession(
                        sessionId = extId,
                        title = session.title?.takeIf { it.isNotBlank() } ?: "手表足球训练",
                        exerciseTypeLabel = exerciseTypeLabel(session.exerciseType),
                        startTimeMs = sStart,
                        endTimeMs = sEnd,
                        dataOrigin = origin,
                        isFootball = true,
                        consentDenied = existingDenied[extId] == true,
                    )
                }
                else -> Unit
            }
        }

        // Keep measurements scoped to the original source whenever the match has one.
        var enrichedMatches = 0
        if (hrSamples.isNotEmpty() || spo2Samples.isNotEmpty()) {
            val calc = MatchStatsCalculator(MatchStatsCalculator.Config.from(settings))
            for (entity in matchRepository.getAllEntities()) {
                if (entity.source == MatchSource.SIMULATION.name) continue
                if (entity.externalSessionId != null && entity.dataOrigin == null) continue
                val hrPool = selectSamplesForOrigin(hrSamples, entity.dataOrigin, entity.startTime - 5 * 60_000L, entity.endTime + 5 * 60_000L)
                val spo2Pool = selectSamplesForOrigin(spo2Samples, entity.dataOrigin, entity.startTime - SPO2_WINDOW_MS, entity.endTime + SPO2_WINDOW_MS)
                val hasOverlap = hrPool.any { it.timeMs in (entity.startTime - 5 * 60_000L)..(entity.endTime + 5 * 60_000L) } ||
                    spo2Pool.any { it.timeMs in (entity.startTime - SPO2_WINDOW_MS)..(entity.endTime + SPO2_WINDOW_MS) }
                if (!hasOverlap) continue

                val pts = trackStore.readFile(entity.trackFileName)
                if (pts.isEmpty()) continue
                var updatedCount = 0
                val spo2Attachments = attachSpo2NearestPoints(pts, spo2Pool)
                val updatedPts = pts.mapIndexed { idx, pt ->
                    val newHr = if (pt.hr !in 30..250 && pt.p != TrackPoint.PHASE_PAUSED) {
                        nearestSample(hrPool, pt.t, 30_000L)?.also { updatedCount++ } ?: pt.hr
                    } else {
                        pt.hr
                    }
                    val targetSpo2 = spo2Attachments[idx]
                    val newSpo2 = if (pt.spo2 == null && targetSpo2 != null) {
                        updatedCount++
                        targetSpo2
                    } else {
                        pt.spo2
                    }
                    if (newHr != pt.hr || newSpo2 != pt.spo2) pt.copy(hr = newHr, spo2 = newSpo2) else pt
                }
                if (updatedCount > 0) {
                    val pitch = entity.pitchId?.let { pitchRepository.getPitch(it) }
                    val newStats = withContext(Dispatchers.Default) { calc.analyze(updatedPts, pitch = pitch).stats }
                    if (matchRepository.updateMatchPointsAndStats(entity, updatedPts, newStats)) {
                        enrichedMatches++
                    }
                }
            }
        }

        val syncNow = System.currentTimeMillis()
        val footballCount = exerciseRecords.count(::isFootballExercise)
        val summary = buildString {
            val parts = ArrayList<String>()
            latestHr?.let { parts += "心率 $it bpm" }
            latestRestingHr?.let { parts += "静息 $it bpm" }
            latestSpo2?.let { parts += "血氧 $it%" }
            if (footballCount > 0) parts += "足球记录 $footballCount 场"
            if (importedRoutes > 0) parts += "新导入轨迹 $importedRoutes 场"
            if (pendingRoutes.isNotEmpty()) parts += "待授权轨迹 ${pendingRoutes.size} 场"
            if (enrichedMatches > 0) parts += "补全 $enrichedMatches 场数据"
            if (skippedNonFootball > 0) parts += "已忽略非足球 $skippedNonFootball 条"
            if (readErrors.isNotEmpty()) {
                append("部分读取异常（${readErrors.joinToString("；")}）")
                if (parts.isNotEmpty()) append(" · ${parts.joinToString(" · ")}")
            } else if (parts.isEmpty()) {
                append("已连接 Health Connect，近 30 天暂无足球/心率同步记录")
            } else {
                append("同步完成：${parts.joinToString(" · ")}")
            }
        }

        _health.value = WatchHealthSnapshot(
            healthConnectAvailable = true,
            permissionsGranted = allGranted,
            hrPermissionGranted = canReadHr,
            exercisePermissionGranted = canReadExercise,
            latestHrBpm = latestHr,
            peakHr30dBpm = peakHr,
            restingHrBpm = latestRestingHr,
            latestSpo2Pct = latestSpo2,
            exerciseCount30d = footballCount,
            skippedNonFootballCount = skippedNonFootball,
            pendingRouteSessions = pendingRoutes,
            readErrors = readErrors,
            enrichedMatchesCount = enrichedMatches,
            importedRoutesCount = importedRoutes,
            lastSyncedAt = syncNow,
            statusMessage = summary,
        )
        _state.update { s ->
            when (s) {
                is WatchConnectionState.Connected -> s.copy(lastSyncAt = syncNow)
                is WatchConnectionState.AwaitingWatch -> s
            }
        }
        return@withContext summary
    }

    override suspend fun importConsentedRoute(sessionId: String, route: ExerciseRoute?): String =
        withContext(Dispatchers.IO) {
            if (route == null) {
                _health.update { snap ->
                    snap.copy(
                        pendingRouteSessions = snap.pendingRouteSessions.map {
                            if (it.sessionId == sessionId) it.copy(consentDenied = true) else it
                        },
                        statusMessage = "已取消该场足球轨迹授权，可点击「授权导入轨迹」重试",
                    )
                }
                return@withContext "用户取消了轨迹授权"
            }

            if (matchRepository.findByExternalSessionId(sessionId) != null) {
                _health.update { snap ->
                    snap.copy(pendingRouteSessions = snap.pendingRouteSessions.filterNot { it.sessionId == sessionId })
                }
                return@withContext "该场比赛轨迹已导入，已跳过重复入库"
            }

            val locations = route.route
            if (locations.size < MIN_POINTS) {
                _health.update { snap ->
                    snap.copy(pendingRouteSessions = snap.pendingRouteSessions.filterNot { it.sessionId == sessionId })
                }
                return@withContext "授权成功，但轨迹点不足（${locations.size} 个）"
            }

            val cachedSession = pendingSessionCache[sessionId]
            val origin = cachedSession?.metadata?.dataOrigin?.packageName
                ?: _health.value.pendingRouteSessions.firstOrNull { it.sessionId == sessionId }?.dataOrigin
            val sStart = cachedSession?.startTime?.toEpochMilli() ?: locations.minOf { it.time.toEpochMilli() }
            val sEnd = cachedSession?.endTime?.toEpochMilli() ?: locations.maxOf { it.time.toEpochMilli() }

            val ok = importRouteLocations(
                locations = locations,
                extId = sessionId,
                origin = origin,
                sStart = sStart,
                sEnd = sEnd,
                hrSamples = cachedHrSamples,
                spo2Samples = cachedSpo2Samples,
            )
            pendingSessionCache.remove(sessionId)
            _health.update { snap ->
                snap.copy(
                    pendingRouteSessions = snap.pendingRouteSessions.filterNot { it.sessionId == sessionId },
                    importedRoutesCount = snap.importedRoutesCount + if (ok) 1 else 0,
                    statusMessage = if (ok) "已导入授权的足球轨迹（1 场）" else "该条轨迹点不足或已存在",
                )
            }
            if (ok) "成功导入授权轨迹" else "该场比赛已存在，未重复导入"
        }

    private suspend fun importRouteLocations(
        locations: List<ExerciseRoute.Location>,
        extId: String,
        origin: String?,
        sStart: Long,
        sEnd: Long,
        hrSamples: List<TimedSample>,
        spo2Samples: List<TimedSample>,
    ): Boolean = importLock.withLock {
        if (locations.size < MIN_POINTS || matchRepository.findByExternalSessionId(extId) != null) {
            return@withLock false
        }
        val hrPool = if (origin == null) emptyList() else
            selectSamplesForOrigin(hrSamples, origin, sStart - 5 * 60_000L, sEnd + 5 * 60_000L)
        val spo2Pool = if (origin == null) emptyList() else
            selectSamplesForOrigin(spo2Samples, origin, sStart - SPO2_WINDOW_MS, sEnd + SPO2_WINDOW_MS)
        val basePoints = locations.map { loc ->
            val t = loc.time.toEpochMilli()
            TrackPoint(
                t = t,
                lat = loc.latitude,
                lng = loc.longitude,
                acc = (loc.horizontalAccuracy?.inMeters?.toFloat() ?: 8f).coerceIn(1f, 30f),
                spd = 0f,
                hr = nearestSample(hrPool, t, 30_000L) ?: 0,
                p = 1,
                spdValid = false,
                spo2 = null,
            )
        }
        val spo2ByIdx = attachSpo2NearestPoints(basePoints, spo2Pool)
        val withSpo2 = if (spo2ByIdx.isEmpty()) basePoints else basePoints.mapIndexed { idx, pt ->
            spo2ByIdx[idx]?.let { pt.copy(spo2 = it) } ?: pt
        }
        val phased = HalfTimeDetector.assignPhases(withSpo2)
        val temp = File(context.cacheDir, "hc-route-${UUID.randomUUID()}.jsonl")
        try {
            trackStore.write(temp, phased)
            importTrack(
                temp,
                ImportOptions(
                    source = MatchSource.WATCH,
                    externalSessionId = extId,
                    dataOrigin = origin,
                ),
            )
            true
        } finally {
            temp.delete()
        }
    }

    private suspend fun <T : Record> readAllRecordsSafe(
        client: HealthConnectClient,
        recordType: KClass<T>,
        filter: TimeRangeFilter,
        label: String,
        errors: MutableList<String>,
    ): List<T> {
        val out = ArrayList<T>()
        var pageToken: String? = null
        var pages = 0
        try {
            do {
                val res = client.readRecords(
                    ReadRecordsRequest(
                        recordType = recordType,
                        timeRangeFilter = filter,
                        pageSize = 500,
                        pageToken = pageToken,
                    ),
                )
                out += res.records
                pageToken = res.pageToken
                pages++
            } while (pageToken != null && pages < 20)
        } catch (e: Exception) {
            errors += "$label 读取失败(${e.javaClass.simpleName})"
        }
        return out
    }

    private fun isFootballExercise(session: ExerciseSessionRecord): Boolean =
        session.exerciseType == ExerciseSessionRecord.EXERCISE_TYPE_SOCCER

    private fun exerciseTypeLabel(type: Int): String = when (type) {
        ExerciseSessionRecord.EXERCISE_TYPE_SOCCER -> "足球"
        ExerciseSessionRecord.EXERCISE_TYPE_RUNNING -> "跑步"
        ExerciseSessionRecord.EXERCISE_TYPE_WALKING -> "步行"
        else -> "运动 #$type"
    }

    private fun selectSamplesForOrigin(
        samples: List<TimedSample>,
        preferredOrigin: String?,
        windowStartMs: Long,
        windowEndMs: Long,
    ): List<TimedSample> {
        return samples.filter {
            it.timeMs in windowStartMs..windowEndMs &&
                (preferredOrigin == null || it.dataOrigin == preferredOrigin)
        }
    }

    /** Attaches each distinct SpO2 measurement (within <= 5 min of match points) ONLY to the single nearest TrackPoint. */
    private fun attachSpo2NearestPoints(
        points: List<TrackPoint>,
        spo2Samples: List<TimedSample>,
    ): Map<Int, Int> {
        if (points.isEmpty() || spo2Samples.isEmpty()) return emptyMap()
        val pStart = points.first().t - SPO2_WINDOW_MS
        val pEnd = points.last().t + SPO2_WINDOW_MS
        val scoped = spo2Samples.filter { it.timeMs in pStart..pEnd }
        if (scoped.isEmpty()) return emptyMap()

        val result = HashMap<Int, Pair<Long, Int>>()
        for (sample in scoped) {
            var lo = 0
            var hi = points.lastIndex
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                val t = points[mid].t
                when {
                    t < sample.timeMs -> lo = mid + 1
                    t > sample.timeMs -> hi = mid - 1
                    else -> {
                        lo = mid
                        hi = mid
                        break
                    }
                }
            }
            var bestIdx = -1
            var bestDist = Long.MAX_VALUE
            for (idx in listOf(hi, lo)) {
                if (idx in points.indices) {
                    val d = abs(points[idx].t - sample.timeMs)
                    if (d <= SPO2_WINDOW_MS && d < bestDist) {
                        bestDist = d
                        bestIdx = idx
                    }
                }
            }
            if (bestIdx >= 0) {
                val prev = result[bestIdx]
                if (prev == null || bestDist < prev.first) {
                    result[bestIdx] = bestDist to sample.value
                }
            }
        }
        return result.mapValues { it.value.second }
    }

    private fun nearestSample(
        sorted: List<TimedSample>,
        targetMs: Long,
        maxDeltaMs: Long,
    ): Int? {
        if (sorted.isEmpty()) return null
        var lo = 0
        var hi = sorted.lastIndex
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val t = sorted[mid].timeMs
            when {
                t < targetMs -> lo = mid + 1
                t > targetMs -> hi = mid - 1
                else -> return sorted[mid].value
            }
        }
        var bestVal: Int? = null
        var bestDist = Long.MAX_VALUE
        for (idx in listOf(hi, lo)) {
            if (idx in sorted.indices) {
                val dist = abs(sorted[idx].timeMs - targetMs)
                if (dist <= maxDeltaMs && dist < bestDist) {
                    bestDist = dist
                    bestVal = sorted[idx].value
                }
            }
        }
        return bestVal
    }

    private fun hasBluetoothPermission(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

    @SuppressLint("MissingPermission")
    private fun inspectBluetoothWatch(): WatchConnectionState.Connected? {
        if (!hasBluetoothPermission()) return null
        val manager = context.getSystemService(BluetoothManager::class.java) ?: return null
        val adapter = manager.adapter ?: return null
        val bonded = runCatching { adapter.bondedDevices }.getOrNull().orEmpty()
        val watches = bonded.filter { dev ->
            val name = runCatching { dev.name }.getOrNull().orEmpty()
            val wearableClass = runCatching {
                dev.bluetoothClass?.majorDeviceClass == BluetoothClass.Device.Major.WEARABLE
            }.getOrDefault(false)
            wearableClass || WATCH_NAME_REGEX.containsMatchIn(name)
        }
        if (watches.isEmpty()) return null
        val picked = watches.sortedByDescending { isBluetoothConnected(it) }.first()
        val active = isBluetoothConnected(picked)
        val name = runCatching { picked.name }.getOrNull()?.takeIf { it.isNotBlank() } ?: "Wear OS 手表"
        return WatchConnectionState.Connected(
            deviceName = name,
            channelLabel = if (active) "蓝牙已连接 · Wear OS" else "蓝牙已配对 · Wear OS",
            activeLink = active,
        )
    }

    private fun isBluetoothConnected(device: BluetoothDevice): Boolean =
        runCatching {
            val method = device.javaClass.getMethod("isConnected")
            (method.invoke(device) as? Boolean) == true
        }.getOrDefault(false)

    companion object {
        const val MIN_POINTS = 30
        const val PATH_TRACK_JSONL = "/pitchpulse/track_jsonl"
        private const val SPO2_WINDOW_MS = 5 * 60_000L
        private val WATCH_NAME_REGEX = Regex("(?i)(watch|galaxy|wear|pixel|ticwatch|xiaomi|huawei|amazfit|garmin)")
    }
}
