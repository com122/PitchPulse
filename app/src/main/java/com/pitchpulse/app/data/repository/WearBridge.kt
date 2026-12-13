package com.pitchpulse.app.data.repository

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.wearable.Asset
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.DataClient
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataItem
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import com.pitchpulse.app.PitchPulseApp
import com.pitchpulse.app.BuildConfig
import com.pitchpulse.app.data.diagnostics.FieldDiagnostics
import com.pitchpulse.app.data.file.TrackFileStore
import com.pitchpulse.app.data.local.toRecord
import com.pitchpulse.app.data.local.WearDeletionDao
import com.pitchpulse.app.data.model.MatchSource
import com.pitchpulse.app.data.model.MatchRecord
import com.pitchpulse.app.data.model.PitchConfig
import com.pitchpulse.app.data.model.TrackPoint
import com.pitchpulse.app.data.model.decodedAttackSections
import com.pitchpulse.app.data.settings.SettingsRepository
import com.pitchpulse.app.domain.algorithm.GeoMath
import com.pitchpulse.app.domain.algorithm.PitchEstimator
import com.pitchpulse.app.service.ActiveMatchController
import com.pitchpulse.protocol.WearProtocol
import com.pitchpulse.protocol.WearDeletion
import com.pitchpulse.protocol.WearDeletionKind
import com.pitchpulse.protocol.WearHeartResponse
import com.pitchpulse.protocol.WearHeartStatus
import com.pitchpulse.protocol.WearMatchSummary
import com.pitchpulse.protocol.readWearPitch
import com.pitchpulse.protocol.wearJson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File

data class WearCalibration(val id: String, val recordedAt: Long, val points: List<TrackPoint>)
data class WearLiveReading(
    val id: String, val sentAt: Long, val receivedAt: Long, val pitch: String, val elapsed: Long,
    val heart: Int, val fixes: Int, val paused: Boolean, val ended: Boolean,
)

/** Durable Data Layer assets bridge both devices. The watch clears a recording after phone acknowledgement. */
class WearBridge(
    private val context: Context,
    private val trackStore: TrackFileStore,
    private val pitches: PitchRepository,
    private val matches: MatchRepository,
    private val liveSessions: LiveSessionRepository,
    private val watchSync: WatchSyncRepository,
    private val thumbnails: ThumbnailRepository,
    private val settings: SettingsRepository,
    private val deletions: WearDeletionDao,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val _syncEnabled = MutableStateFlow(syncAllowed(context))
    val syncEnabled = _syncEnabled.asStateFlow()
    private var policySentAt: Long? = null
    private val _calibration = MutableStateFlow<WearCalibration?>(null)
    val calibration = _calibration.asStateFlow()
    private val _live = MutableStateFlow<WearLiveReading?>(null)
    val live = _live.asStateFlow()
    private var lastLoggedLive: WearLiveReading? = null
    private val publishLock = Mutex()
    private val publishedLists = mutableMapOf<String, String>()
    private val heatRequests = mutableMapOf<String, Long>()

    init {
        runCatching {
            Wearable.getMessageClient(context).addListener { event ->
                if (!_syncEnabled.value || event.path != WearProtocol.LIVE || event.data.size > 2000) return@addListener
                val packet = runCatching {
                    val raw = JSONObject(event.data.toString(Charsets.UTF_8))
                    WearLiveReading(raw.getString("id"), raw.getLong("sentAt"), SystemClock.elapsedRealtime(),
                        raw.optString("pitch").take(80), raw.optLong("elapsed").coerceAtLeast(0L),
                        raw.optInt("heart").takeIf { it in 30..240 } ?: 0, raw.optInt("fixes").coerceAtLeast(0),
                        raw.optBoolean("paused"), raw.optBoolean("ended"))
                }.getOrNull() ?: return@addListener
                if (!WearProtocol.isId(packet.id)) return@addListener
                val previous = _live.value
                if (previous == null || packet.sentAt >= previous.sentAt) {
                    _live.value = packet
                    if (BuildConfig.FIELD_DIAGNOSTICS) logLive(packet)
                }
            }
        }
    }

    private fun logLive(packet: WearLiveReading) {
        val last = lastLoggedLive
        if (last != null && last.id == packet.id && last.paused == packet.paused &&
            last.ended == packet.ended && (last.heart > 0) == (packet.heart > 0) &&
            packet.receivedAt - last.receivedAt < 30_000L) return
        lastLoggedLive = packet
        FieldDiagnostics.record(context) {
            val phase = if (packet.ended) "ended" else if (packet.paused) "paused" else "recording"
            "wear_live ref=${packet.id.takeLast(8)} phase=$phase elapsed_ms=${packet.elapsed} " +
                "gps_points=${packet.fixes} hr_available=${packet.heart > 0}"
        }
    }

    suspend fun requestHeartRate(): WearHeartResponse {
        if (!_syncEnabled.value) return WearHeartResponse(WearHeartStatus.WATCH_OFFLINE)
        return try {
            val capability = withTimeoutOrNull(4_000L) {
                Wearable.getCapabilityClient(context)
                    .getCapability(WearProtocol.HEART_CAPABILITY, CapabilityClient.FILTER_REACHABLE).await()
            } ?: return WearHeartResponse(WearHeartStatus.NO_REPLY)
            val node = capability.nodes.maxByOrNull { it.isNearby }
            if (node == null) {
                val connected = withTimeoutOrNull(2_000L) { Wearable.getNodeClient(context).connectedNodes.await() }.orEmpty()
                return WearHeartResponse(if (connected.isEmpty()) WearHeartStatus.WATCH_OFFLINE else WearHeartStatus.UPDATE_WATCH)
            }
            val packet = withTimeoutOrNull(24_000L) {
                Wearable.getMessageClient(context).sendRequest(node.id, WearProtocol.HEART_REQUEST, byteArrayOf()).await()
            }
            packet?.let(WearHeartResponse::decode) ?: WearHeartResponse(WearHeartStatus.NO_REPLY)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            WearHeartResponse(WearHeartStatus.NO_REPLY)
        }
    }

    suspend fun setSyncEnabled(enabled: Boolean) = withContext(Dispatchers.IO) {
        lock.withLock {
            if (enabled == _syncEnabled.value) return@withLock
            val stamp = maxOf(System.currentTimeMillis(), prefs.getLong(POLICY_TIME, 0L) + 1)
            check(prefs.edit().putBoolean(WearProtocol.SYNC_ENABLED, enabled).putLong(POLICY_TIME, stamp).commit())
            _syncEnabled.value = enabled
            if (!enabled) _live.value = null
        }
        FieldDiagnostics.record(context) { "wear_sync_switch enabled=$enabled" }
        refresh()
        if (enabled) {
            publishPitchCatalog(pitches.getAll())
            publishHistory(matches.observeMatches().first())
        }
    }

    fun publishPitchCatalog(list: List<PitchConfig>) = publishList(WearProtocol.PITCH_CATALOG, JSONArray().apply {
        list.forEach { put(it.wearJson()) }
    })

    fun publishHistory(list: List<MatchRecord>) = publishList(WearProtocol.HISTORY, JSONArray().apply {
        list.filter { it.source != MatchSource.SIMULATION }.forEach { match ->
            val stats = match.stats
            val id = WearProtocol.matchId(match.id, match.externalSessionId)
            val hasPitch = match.pitchId != null
            put(WearMatchSummary(id, match.startTime, match.pitchName, stats.effectiveDurationMs,
                stats.avgHr, stats.maxHr, stats.totalDistanceMeters.toDouble().takeIf { hasPitch },
                stats.sprintCount.takeIf { hasPitch }, stats.maxSpeedKmh.toDouble().takeIf { hasPitch },
                match.pitchId, heatAvailable = hasPitch && stats.validPointCount > 0,
                directionsAligned = hasPitch && match.attackSections.isNotEmpty()).toJson())
        }
    })

    private fun publishList(path: String, list: JSONArray) {
        val text = list.toString()
        scope.launch {
            publishLock.withLock {
                if (!_syncEnabled.value || publishedLists[path] == text) return@withLock
                val bytes = text.toByteArray(Charsets.UTF_8)
                if (bytes.size > WearProtocol.MAX_PAYLOAD_BYTES) return@withLock
                runCatching {
                    val request = PutDataMapRequest.create(path).apply {
                        dataMap.putAsset(WearProtocol.PAYLOAD, Asset.createFromBytes(bytes))
                        dataMap.putLong(WearProtocol.RECORDED_AT, System.currentTimeMillis())
                    }.asPutDataRequest().setUrgent()
                    Wearable.getDataClient(context).putDataItem(request).await()
                    publishedLists[path] = text
                    FieldDiagnostics.record(context) {
                        "wear_catalog_enqueued type=${path.substringAfterLast('/')} count=${list.length()}"
                    }
                }.onFailure { failure ->
                    FieldDiagnostics.record(context) {
                        "wear_catalog_failed type=${path.substringAfterLast('/')} error=${failure.javaClass.simpleName}"
                    }
                }
            }
        }
    }

    fun refresh() {
        scope.launch {
            lock.withLock {
                if (_calibration.value == null) {
                    _calibration.value = prefs.getString("calibration", null)?.let { stored ->
                        runCatching { decodeCalibration(JSONObject(stored)) }.getOrNull()
                    }
                }
                try {
                    val client = Wearable.getDataClient(context)
                    publishSyncPolicy(client)
                    if (!_syncEnabled.value) return@withLock
                    publishDeletions(client)
                    val items = client.dataItems.await()
                    try {
                        for (item in items) receiveDeletion(item)
                        for (item in items) if (item.uri.path.orEmpty().startsWith(WearProtocol.NEW_PITCH)) receivePitch(item)
                        for (item in items) receive(item)
                        for (item in items) if (item.uri.path == WearProtocol.HEAT_REQUEST) sendHeat(item)
                    } finally { items.release() }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    // The sender keeps its asset. Resumption and later Data Layer events retry it.
                    FieldDiagnostics.record(context) {
                        "wear_refresh_failed error=${failure.javaClass.simpleName} status=${(failure as? ApiException)?.statusCode}"
                    }
                }
            }
        }
    }

    private suspend fun publishSyncPolicy(client: DataClient) {
        val stamp = prefs.getLong(POLICY_TIME, 1L)
        if (policySentAt == stamp) return
        val request = PutDataMapRequest.create(WearProtocol.SYNC_POLICY).apply {
            dataMap.putBoolean(WearProtocol.SYNC_ENABLED, _syncEnabled.value)
            dataMap.putLong(WearProtocol.RECORDED_AT, stamp)
        }.asPutDataRequest().setUrgent()
        client.putDataItem(request).await()
        policySentAt = stamp
    }

    private suspend fun publishDeletions(client: DataClient) {
        for (deletion in deletions.pending()) {
            val path = WearDeletion(WearDeletionKind.valueOf(deletion.kind), deletion.id).path
            val request = PutDataMapRequest.create(path).apply {
                dataMap.putBoolean("deleted", true)
            }.asPutDataRequest().setUrgent()
            client.putDataItem(request).await()
            deletions.markSent(deletion.kind, deletion.id)
            FieldDiagnostics.record(context) {
                "wear_delete_enqueued type=${deletion.kind} ref=${deletion.id.takeLast(8)}"
            }
        }
    }

    private suspend fun receiveDeletion(item: DataItem) {
        val deletion = WearDeletion.fromPath(item.uri.path.orEmpty()) ?: return
        if (!DataMapItem.fromDataItem(item).dataMap.getBoolean("deleted")) return
        val outcome = when (deletion.kind) {
            WearDeletionKind.PITCH -> {
                val deleted = pitches.delete(deletion.id, publish = false)
                if (deleted == null) "deferred_active_match" else "processed"
            }
            WearDeletionKind.MATCH -> {
                matches.deleteWearMatch(deletion.id)
                "processed"
            }
        }
        FieldDiagnostics.record(context) {
            "wear_delete_seen type=${deletion.kind} ref=${deletion.id.takeLast(8)} outcome=$outcome"
        }
    }

    fun publishPitch(pitch: PitchConfig, matchSessionId: String? = null) {
        scope.launch {
            if (!_syncEnabled.value) return@launch
            runCatching {
                val request = PutDataMapRequest.create(WearProtocol.PITCH).apply {
                    dataMap.putString(WearProtocol.PITCH_ID, pitch.id)
                    dataMap.putString(WearProtocol.PITCH_NAME, pitch.name)
                    dataMap.putString(WearProtocol.PITCH_GEOMETRY, pitch.wearJson().toString())
                    dataMap.putLong(WearProtocol.RECORDED_AT, System.currentTimeMillis())
                    matchSessionId?.let { dataMap.putString(WearProtocol.MATCH_SESSION_ID, it) }
                }.asPutDataRequest().setUrgent()
                Wearable.getDataClient(context).putDataItem(request).await()
            }
        }
    }

    private suspend fun receivePitch(item: DataItem) {
        val id = item.uri.lastPathSegment.orEmpty()
        if (!WearProtocol.isId(id)) return
        if (pitches.isDeleted(id)) {
            acknowledge(id)
            return
        }
        val raw = DataMapItem.fromDataItem(item).dataMap.getString(WearProtocol.PITCH_GEOMETRY).orEmpty()
        val pitch = raw.takeIf { it.length <= 4096 }?.let {
            runCatching { readWearPitch(JSONObject(it)) }.getOrNull()
        }?.takeIf { it.id == id } ?: return
        if (!prefs.getBoolean("field:$id", false)) {
            if (pitches.getPitch(id) == null) pitches.save(pitch)
            check(prefs.edit().putBoolean("field:$id", true).commit())
            FieldDiagnostics.record(context) { "wear_field_saved ref=${id.takeLast(8)}" }
        }
        acknowledge(id)
    }

    private suspend fun sendHeat(item: DataItem) {
        val data = DataMapItem.fromDataItem(item).dataMap
        val id = data.getString(WearProtocol.RECORD_ID).orEmpty()
        val stamp = data.getLong(WearProtocol.RECORDED_AT)
        val node = item.uri.authority.orEmpty()
        if (!WearProtocol.isId(id) || stamp <= (heatRequests[node] ?: 0L)) return
        val entity = matches.findByExternalSessionId(WearProtocol.MATCH_EXTERNAL_PREFIX + id) ?: matches.getEntity(id) ?: return
        val pitch = entity.pitchId?.let { pitches.getPitch(it) } ?: return
        val match = entity.toRecord(pitch)
        if (match.source == MatchSource.SIMULATION) return
        val bitmap = thumbnails.get(match.id, pitch, settings.current(), match.swapSecondHalf,
            match.invertAttackDirection, match.attackSections) ?: return
        val bytes = ByteArrayOutputStream().use { stream ->
            if (bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)) stream.toByteArray() else null
        } ?: return
        if (bytes.size > WearProtocol.MAX_HEAT_BYTES) return
        val response = PutDataMapRequest.create(WearProtocol.HEATMAP).apply {
            dataMap.putString(WearProtocol.RECORD_ID, id)
            dataMap.putLong(WearProtocol.RECORDED_AT, System.currentTimeMillis())
            dataMap.putAsset(WearProtocol.PAYLOAD, Asset.createFromBytes(bytes))
        }.asPutDataRequest().setUrgent()
        Wearable.getDataClient(context).putDataItem(response).await()
        heatRequests[node] = stamp
    }

    private suspend fun receive(item: DataItem) {
        val path = item.uri.path ?: return
        val isCalibration = path.startsWith(WearProtocol.CALIBRATION)
        val matchPrefix = WearProtocol.trackPrefix(path)
        if (!isCalibration && matchPrefix == null) return
        val deferPitch = matchPrefix == WearProtocol.TRACK_PENDING_PITCH
        val id = path.substringAfterLast('/')
        if (!WearProtocol.isId(id)) return
        val externalId = WearProtocol.MATCH_EXTERNAL_PREFIX + id
        FieldDiagnostics.record(context) {
            "wear_record_seen kind=${if (isCalibration) "calibration" else "match"} ref=${id.takeLast(8)}"
        }
        if (!isCalibration && (matches.isWearDeleted(id) || matches.findByExternalSessionId(externalId) != null)) {
            FieldDiagnostics.record(context) { "wear_record_skipped ref=${id.takeLast(8)} reason=already_processed_or_deleted" }
            if (_live.value?.id == id) _live.value = null
            acknowledge(id)
            return
        }
        val data = DataMapItem.fromDataItem(item).dataMap
        if (!isCalibration && data.getString(WearProtocol.PITCH_ID)?.let { pitches.isDeleted(it) } == true) {
            FieldDiagnostics.record(context) { "wear_record_skipped ref=${id.takeLast(8)} reason=pitch_deleted" }
            acknowledge(id)
            return
        }
        val receivedAt = data.getLong(WearProtocol.RECORDED_AT)
        if (isCalibration && (_calibration.value?.recordedAt ?: 0) >= receivedAt) {
            acknowledge(id)
            return
        }
        val session = data.getString(WearProtocol.MATCH_SESSION_ID)?.takeUnless { deferPitch }?.takeIf(WearProtocol::isId)
            ?.let { liveSessions.getById(it) }
        val asset = data.getAsset(WearProtocol.PAYLOAD) ?: run {
            FieldDiagnostics.record(context) { "wear_record_pending ref=${id.takeLast(8)} reason=asset_missing" }
            return
        }
        val client = Wearable.getDataClient(context)
        val file = File(context.cacheDir, "wear-in-$id.jsonl")
        try {
            val stream = client.getFdForAsset(asset).await().inputStream ?: return
            val withinLimit = stream.use { input ->
                file.outputStream().use { output ->
                    val buffer = ByteArray(16 * 1024)
                    var total = 0
                    var read = input.read(buffer)
                    while (read >= 0 && total + read <= WearProtocol.MAX_PAYLOAD_BYTES) {
                        output.write(buffer, 0, read)
                        total += read
                        read = input.read(buffer)
                    }
                    read < 0
                }
            }
            if (!withinLimit) {
                FieldDiagnostics.record(context) { "wear_record_rejected ref=${id.takeLast(8)} reason=asset_too_large" }
                acknowledge(id, "手表记录过大，保留在手表")
                return
            }
            val points = trackStore.parse(file).points
            FieldDiagnostics.record(context) {
                "wear_record_read ref=${id.takeLast(8)} points=${points.size} bytes=${file.length()}"
            }
            if (isCalibration) {
                val fixes = points.filter { it.acc in 0.1f..15f && it.lat in -90.0..90.0 && it.lng in -180.0..180.0 }
                if (fixes.size != 4 && fixes.size !in 8..4000) {
                    FieldDiagnostics.record(context) {
                        "wear_record_rejected ref=${id.takeLast(8)} reason=calibration_fix_count fixes=${fixes.size}"
                    }
                    acknowledge(id, "标定定位点不足，请在场地重测")
                    return
                }
                val packet = JSONObject().put("id", id).put("time", receivedAt).put("fixes", JSONArray().apply {
                    fixes.forEach { put(JSONArray().put(it.t).put(it.lat).put(it.lng).put(it.acc)) }
                })
                check(prefs.edit().putString("calibration", packet.toString()).commit()) { "无法保存手表标定" }
                _calibration.value = WearCalibration(id, receivedAt, fixes)
            } else {
                val activeFixes = points.count { it.p != TrackPoint.PHASE_PAUSED }
                if (activeFixes < WearProtocol.MIN_MATCH_FIXES) {
                    FieldDiagnostics.record(context) {
                        "wear_record_rejected ref=${id.takeLast(8)} reason=insufficient_gps_fixes fixes=$activeFixes"
                    }
                    acknowledge(id, "有效定位不足，记录保存在手表")
                    return
                }
                val requestedPitchId = data.getString(WearProtocol.PITCH_ID)
                val claimedGeometry = data.getString(WearProtocol.PITCH_GEOMETRY)?.takeIf { it.length in 1..4096 }
                    ?.let { runCatching { readWearPitch(JSONObject(it)) }.getOrNull() }
                    ?.takeIf { it.id == requestedPitchId }
                val preferred = requestedPitchId?.let { pitches.getPitch(it) }
                if (claimedGeometry != null && preferred == null) {
                    // Its field item may arrive after the track. Keep the track pending for the next event.
                    FieldDiagnostics.record(context) { "wear_record_pending ref=${id.takeLast(8)} reason=waiting_for_pitch" }
                    if (prefs.getBoolean("field:$requestedPitchId", false)) acknowledge(id, "关联球场已删除，记录保存在手表")
                    return
                }
                val centroid = PitchEstimator.centroid(points)
                val fitsSessionPitch = preferred?.let {
                    centroid != null && GeoMath.distanceMeters(centroid[0], centroid[1], it.centerLat, it.centerLng) <=
                        maxOf(100.0, Math.hypot(it.lengthMeters.toDouble(), it.widthMeters.toDouble()))
                } == true
                val pitchId = preferred?.id?.takeIf { claimedGeometry != null || fitsSessionPitch }
                val first = points.minOf { it.t }
                val last = points.maxOf { it.t }
                val matchesSession = session != null && pitchId == session.pitchId && fitsSessionPitch &&
                    last > first && last in session.startedAt..(session.startedAt + 43_200_000L) &&
                    last - maxOf(first, session.startedAt) >= (last - first) / 2
                if (matchesSession && session?.status == LiveSessionRepository.STATUS_ACTIVE) {
                    val ending = withContext(Dispatchers.Main) {
                        if (ActiveMatchController.state.value.sessionId == session.id) {
                            ActiveMatchController.finish(last, watchDataArrived = true)
                            true
                        } else false
                    }
                    if (ending) {
                        FieldDiagnostics.record(context) { "wear_record_pending ref=${id.takeLast(8)} reason=ending_phone_timer" }
                        return
                    }
                }
                val result = watchSync.importTrackJsonl(file, ImportOptions(
                    source = MatchSource.WATCH, preferredPitchId = pitchId, externalSessionId = externalId,
                    dataOrigin = "com.pitchpulse.app:wear",
                    deferPitch = deferPitch,
                    attackSections = data.getString(WearProtocol.ATTACK_SECTIONS)?.takeIf { it.length <= 32_768 }
                        ?.decodedAttackSections().orEmpty(),
                    liveSessionId = session?.id?.takeIf {
                        matchesSession && session.status == LiveSessionRepository.STATUS_PENDING_IMPORT
                    },
                ))
                FieldDiagnostics.record(context) {
                    "wear_match_saved ref=${id.takeLast(8)} valid_points=${result.stats.validPointCount} " +
                        "skipped_lines=${result.skippedLines} pitch_auto_created=${result.pitchAutoCreated}"
                }
                if (_live.value?.id == id) _live.value = null
                watchSync.refreshConnection()
            }
            acknowledge(id)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            // The watch retains its file until successful processing.
            FieldDiagnostics.record(context) {
                "wear_record_failed ref=${id.takeLast(8)} error=${failure.javaClass.simpleName} status=${(failure as? ApiException)?.statusCode}"
            }
        } finally {
            file.delete()
        }
    }

    private suspend fun acknowledge(id: String, error: String? = null) {
        val request = PutDataMapRequest.create(WearProtocol.ACK + id).apply {
            dataMap.putBoolean("received", error == null)
            error?.let { dataMap.putString(WearProtocol.ERROR, it) }
        }.asPutDataRequest()
        Wearable.getDataClient(context).putDataItem(request).await()
        FieldDiagnostics.record(context) { "wear_record_ack_enqueued ref=${id.takeLast(8)} accepted=${error == null}" }
    }

    private fun decodeCalibration(data: JSONObject): WearCalibration {
        val fixes = data.getJSONArray("fixes")
        return WearCalibration(data.getString("id"), data.getLong("time"), List(fixes.length()) { index ->
            val fix = fixes.getJSONArray(index)
            TrackPoint(fix.getLong(0), fix.getDouble(1), fix.getDouble(2), fix.getDouble(3).toFloat())
        })
    }

    companion object {
        private const val PREFS = "wear-bridge"
        private const val POLICY_TIME = "syncPolicyTime"

        internal fun syncAllowed(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(WearProtocol.SYNC_ENABLED, true)
    }
}

class PhoneWearListener : WearableListenerService() {
    override fun onDataChanged(dataEvents: DataEventBuffer) {
        if (dataEvents.any {
                val path = it.dataItem.uri.path.orEmpty()
                WearProtocol.trackPrefix(path) != null || path.startsWith(WearProtocol.CALIBRATION) ||
                    path.startsWith(WearProtocol.NEW_PITCH) || path == WearProtocol.HEAT_REQUEST ||
                    WearDeletion.fromPath(path) != null
            }) (application as PitchPulseApp).container.wearBridge.refresh()
    }
}
