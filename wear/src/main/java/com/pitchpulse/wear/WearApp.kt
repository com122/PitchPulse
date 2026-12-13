package com.pitchpulse.wear

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.AtomicFile
import android.util.Log
import com.google.android.gms.tasks.Task
import com.google.android.gms.wearable.Asset
import com.google.android.gms.wearable.DataClient
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import com.pitchpulse.protocol.WearProtocol
import com.pitchpulse.protocol.WearDeletion
import com.pitchpulse.protocol.WearDeletionKind
import com.pitchpulse.protocol.WearHeartResponse
import com.pitchpulse.protocol.WearHeartStatus
import com.pitchpulse.protocol.WearMatchSummary
import com.pitchpulse.protocol.readWearPitch
import com.pitchpulse.protocol.wearJson
import com.pitchpulse.app.data.model.AttackSection
import com.pitchpulse.app.data.model.PitchConfig
import com.pitchpulse.app.data.model.encodedAttackSections
import com.pitchpulse.app.data.file.TrackFileStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

class WearApp : Application() {
    lateinit var sync: WatchSync
        private set
    internal val heartMonitor by lazy { WearHeartMonitor(this) }

    override fun onCreate() {
        super.onCreate()
        sync = WatchSync(this)
    }
}

data class PhonePitch(val id: String, val name: String, val sessionId: String?, val geometry: PitchConfig? = null)

class WatchSync(private val context: Context) {
    private companion object {
        const val SHARED_PITCH_DELETIONS = "sharedPitchDeletionIds"
        const val PITCH_DELETION_SCOPES_RECONCILED = "pitchDeletionScopesReconciled"
    }

    private data class Removals(val matches: Set<String>, val pitches: Set<String>) {
        fun excludesMatch(id: String, pitchId: String?) = id in matches || (pitchId != null && pitchId in pitches)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val refreshRequests = Channel<Unit>(Channel.CONFLATED)
    private val pendingTransfers = AtomicBoolean()
    private val localLock = Mutex()
    private val preferences = context.getSharedPreferences("phone-pitch", Context.MODE_PRIVATE)
    private val folder = File(context.filesDir, "outbox").apply { mkdirs() }
    private val heatFolder = File(context.filesDir, "heatmaps").apply { mkdirs() }
    val tracks = TrackFileStore(context.filesDir)
    val pitch = MutableStateFlow<PhonePitch?>(null)
    val draftPitch = MutableStateFlow<PhonePitch?>(null)
    val message = MutableStateFlow("")
    val pitches = MutableStateFlow(readPitches())
    val history = MutableStateFlow(readHistory())
    val heatUpdates = MutableStateFlow(0L)
    @Volatile var syncEnabled = preferences.getBoolean(WearProtocol.SYNC_ENABLED, true)
        private set

    init {
        val lastPhoneId = preferences.getString("id", null)
        val selection = pitches.value.firstOrNull { it.id == preferences.getString("selectedId", null) }
        pitch.value = when {
            selection != null -> selection.copy(sessionId = preferences.getString("session", null).takeIf { selection.id == lastPhoneId })
            lastPhoneId != null -> pitches.value.firstOrNull { it.id == lastPhoneId }?.copy(sessionId = preferences.getString("session", null))
            else -> pitches.value.firstOrNull()
        }
        scope.launch {
            for (request in refreshRequests) refreshOnce(pendingTransfers.getAndSet(false))
        }
    }

    fun selectPitch(selected: PhonePitch): PhonePitch {
        preferences.edit().putString("selectedId", selected.id).apply()
        val session = if (selected.id == preferences.getString("id", null)) preferences.getString("session", null) else null
        return selected.copy(sessionId = session).also { pitch.value = it }
    }

    suspend fun savePitch(selected: PhonePitch): Boolean = withContext(Dispatchers.IO) {
        val geometry = selected.geometry ?: return@withContext false
        val raw = geometry.wearJson()
        val saved = localLock.withLock {
            if (selected.id in removed().pitches) return@withLock false
            val file = AtomicFile(File(folder, "${selected.id}.field.json"))
            val output = file.startWrite()
            try {
                output.write(raw.toString().toByteArray(Charsets.UTF_8))
                file.finishWrite(output)
            } catch (failure: Exception) {
                file.failWrite(output)
                throw failure
            }
            val local = readArray(preferences.getString("localFields", null), ::readCatalogItem)
                .filter { it.id != selected.id }
            val packet = JSONArray().apply {
                local.forEach { it.geometry?.let { field -> put(field.wearJson()) } }
                put(raw)
            }
            if (!preferences.edit().putString("localFields", packet.toString()).commit()) {
                file.delete()
                return@withLock false
            }
            pitches.value = readPitches()
            true
        }
        refresh(sendPending = true)
        saved
    }

    suspend fun storeLocalHeat(id: String, bitmap: Bitmap): Boolean = withContext(Dispatchers.IO) {
        localLock.withLock {
            val saved = id !in removed().matches && writeHeat(id) { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            if (saved) heatUpdates.update { it + 1 }
            saved
        }
    }

    suspend fun loadHeat(id: String): Bitmap? = withContext(Dispatchers.IO) {
        if (!WearProtocol.isId(id)) null else {
            runCatching { AtomicFile(File(heatFolder, "$id.png")).openRead().use { BitmapFactory.decodeStream(it) } }.getOrNull()
        }
    }

    fun requestHeat(id: String) {
        if (!WearProtocol.isId(id)) return
        scope.launch {
            if (!syncEnabled) return@launch
            runCatching {
                val request = PutDataMapRequest.create(WearProtocol.HEAT_REQUEST).apply {
                    dataMap.putString(WearProtocol.RECORD_ID, id)
                    dataMap.putLong(WearProtocol.RECORDED_AT, System.currentTimeMillis())
                }.asPutDataRequest().setUrgent()
                Wearable.getDataClient(context).putDataItem(request).await()
            }
        }
    }

    suspend fun saveSummary(summary: WearMatchSummary) = withContext(Dispatchers.IO) {
        localLock.withLock {
            val current = removed()
            if (current.excludesMatch(summary.id, summary.pitchId)) {
                if (summary.id !in current.matches) {
                    check(preferences.edit().putStringSet("removedHistoryIds", current.matches + summary.id).commit())
                }
                purgeMatchFiles(summary.id)
                return@withLock
            }
            val local = readArray(preferences.getString("localHistory", null), WearMatchSummary::read)
                .filter { it.id != summary.id } + summary
            val packet = JSONArray().apply { local.forEach { put(it.toJson()) } }
            check(preferences.edit().putString("localHistory", packet.toString()).commit())
            history.value = readHistory()
        }
    }

    suspend fun deleteFromWatch(id: String) = withContext(Dispatchers.IO) {
        applyDeletion(WearDeletion(WearDeletionKind.MATCH, id), publish = true)
        refresh()
    }

    suspend fun deletePitchFromWatch(id: String) = withContext(Dispatchers.IO) {
        applyDeletion(WearDeletion(WearDeletionKind.PITCH, id), publish = true)
        refresh()
    }

    private suspend fun applyDeletion(deletion: WearDeletion, publish: Boolean = false) {
        localLock.withLock {
            val id = deletion.id
            val active = WearRecordingService.state.value
            val isPitch = deletion.kind == WearDeletionKind.PITCH
            val activeId = if (isPitch) active.pitchId else active.recordId
            if (active.mode == RecordingMode.MATCH && id == activeId) return@withLock
            val current = removed()
            val editor = preferences.edit()
            val sharedPitches = preferences.getStringSet(SHARED_PITCH_DELETIONS, null).orEmpty()
            val newSharedPitchDeletion = isPitch && id !in sharedPitches
            if (newSharedPitchDeletion) editor.putStringSet(SHARED_PITCH_DELETIONS, sharedPitches + id)
            if (id in if (isPitch) current.pitches else current.matches) {
                if (newSharedPitchDeletion) check(editor.commit()) { "无法保存球场删除记录" }
                return@withLock
            }
            if (publish && deletion.kind.accepts(id)) {
                editor.putStringSet("pendingDeletions", pendingDeletions() + deletion.path)
            }
            if (isPitch) {
                val matchIds = history.value.filter { it.pitchId == id }.mapTo(mutableSetOf()) { it.id }
                for (metadata in folder.listFiles { file -> file.extension == "pitch" }.orEmpty()) {
                    if (runCatching { metadata.useLines { it.firstOrNull() } }.getOrNull() == id) {
                        matchIds += metadata.nameWithoutExtension
                    }
                }
                val updated = Removals(current.matches + matchIds, current.pitches + id)
                editor.putStringSet("removedPitchIds", updated.pitches)
                    .putString("catalog", withoutRemovedPitches(preferences.getString("catalog", null), updated.pitches))
                    .putString("localFields", withoutRemovedPitches(preferences.getString("localFields", null), updated.pitches))
                if (preferences.getString("selectedId", null) == id) editor.remove("selectedId")
                if (preferences.getString("id", null) == id) editor.remove("id").remove("name").remove("session")
                persistMatchRemovals(editor, updated)
                matchIds.forEach(::purgeMatchFiles)
                if (WearProtocol.isId(id)) AtomicFile(File(folder, "$id.field.json")).delete()
                pitches.value = readPitches()
                if (pitch.value?.id == id) pitch.value = pitches.value.firstOrNull()
            } else {
                persistMatchRemovals(editor, current.copy(matches = current.matches + id))
                purgeMatchFiles(id)
            }
            history.value = readHistory()
        }
    }

    private fun pendingDeletions(): Set<String> = preferences.getStringSet("pendingDeletions", null).orEmpty()

    private suspend fun publishDeletions(client: DataClient) {
        for (path in pendingDeletions().filter { WearDeletion.fromPath(it) != null }) {
            val request = PutDataMapRequest.create(path).apply {
                dataMap.putBoolean("deleted", true)
            }.asPutDataRequest().setUrgent()
            client.putDataItem(request).await()
            localLock.withLock {
                check(preferences.edit().putStringSet("pendingDeletions", pendingDeletions() - path).commit())
            }
        }
    }

    private fun receiveSyncPolicy(items: Iterable<com.google.android.gms.wearable.DataItem>) {
        val policy = items.asSequence().filter { it.uri.path == WearProtocol.SYNC_POLICY }
            .map { DataMapItem.fromDataItem(it).dataMap }
            .maxByOrNull { it.getLong(WearProtocol.RECORDED_AT) } ?: return
        val stamp = policy.getLong(WearProtocol.RECORDED_AT)
        if (stamp <= preferences.getLong("syncPolicyTime", 0L)) return
        val enabled = policy.getBoolean(WearProtocol.SYNC_ENABLED, true)
        if (preferences.edit().putLong("syncPolicyTime", stamp).putBoolean(WearProtocol.SYNC_ENABLED, enabled).commit()) {
            if (syncEnabled != enabled) message.value = if (enabled) "" else "手机暂停了同步"
            syncEnabled = enabled
        }
    }

    private fun persistMatchRemovals(editor: SharedPreferences.Editor, removed: Removals) {
        val saved = editor.putStringSet("removedHistoryIds", removed.matches)
            .putString("localHistory", withoutRemovedHistory(preferences.getString("localHistory", null), removed))
            .putString("phoneHistory", withoutRemovedHistory(preferences.getString("phoneHistory", null), removed))
            .commit()
        check(saved) { "无法保存修改" }
    }

    private fun purgeMatchFiles(id: String) {
        if (!WearProtocol.isId(id)) return
        tracks.deleteFile("$id.jsonl")
        AtomicFile(File(heatFolder, "$id.png")).delete()
        File(folder, "$id.jsonl").delete()
        File(folder, "$id.pitch").delete()
        preferences.edit().remove("heat:$id").apply()
    }

    fun sendLive(packet: JSONObject) {
        scope.launch {
            if (!syncEnabled) return@launch
            runCatching {
                val bytes = packet.toString().toByteArray(Charsets.UTF_8)
                val nodes = Wearable.getNodeClient(context).connectedNodes.await()
                val client = Wearable.getMessageClient(context)
                for (node in nodes) client.sendMessage(node.id, WearProtocol.LIVE, bytes).await()
            }
        }
    }

    fun refresh(sendPending: Boolean = false) {
        if (sendPending) pendingTransfers.set(true)
        refreshRequests.trySend(Unit)
    }

    private suspend fun refreshOnce(sendPending: Boolean) {
        try {
            val client = Wearable.getDataClient(context)
            val items = client.dataItems.await()
            val confirmed = mutableListOf<Pair<String, Uri>>()
            val rejected = mutableMapOf<String, String>()
            val removedTransfers = mutableListOf<Uri>()
            var latestPitch = preferences.getLong("timestamp", 0L)
            try {
                receiveSyncPolicy(items)
                if (!syncEnabled) return
                for (item in items) {
                    val deletion = WearDeletion.fromPath(item.uri.path.orEmpty()) ?: continue
                    if (DataMapItem.fromDataItem(item).dataMap.getBoolean("deleted")) applyDeletion(deletion)
                }
                for (item in items) {
                    val path = item.uri.path ?: continue
                    if (path == WearProtocol.PITCH) {
                        val data = DataMapItem.fromDataItem(item).dataMap
                        val stamp = data.getLong(WearProtocol.RECORDED_AT)
                        val id = data.getString(WearProtocol.PITCH_ID).orEmpty()
                        if (stamp < latestPitch || id.isBlank()) continue
                        latestPitch = stamp
                        val selected = PhonePitch(id, data.getString(WearProtocol.PITCH_NAME).orEmpty(),
                            data.getString(WearProtocol.MATCH_SESSION_ID)?.takeIf(WearProtocol::isId),
                            data.getString(WearProtocol.PITCH_GEOMETRY)?.let { parsePitch(it) })
                        localLock.withLock {
                            if (id !in removed().pitches) {
                                preferences.edit().putString("id", selected.id).putString("name", selected.name)
                                    .putString("session", selected.sessionId).putLong("timestamp", stamp).apply()
                                val choice = preferences.getString("selectedId", null)
                                if (choice == null || choice == selected.id) pitch.value = selected
                            }
                        }
                    } else if (path == WearProtocol.PITCH_CATALOG || path == WearProtocol.HISTORY) {
                        val data = DataMapItem.fromDataItem(item).dataMap
                        val isCatalog = path == WearProtocol.PITCH_CATALOG
                        val key = if (isCatalog) "catalog" else "phoneHistory"
                        val stamp = data.getLong(WearProtocol.RECORDED_AT)
                        val storedStamp = preferences.getLong("$key:time", 0L)
                        val reconcileCachedCatalog = isCatalog && stamp > 0L &&
                            !preferences.getBoolean(PITCH_DELETION_SCOPES_RECONCILED, false)
                        if (stamp < storedStamp || (stamp == storedStamp && !reconcileCachedCatalog)) continue
                        val asset = data.getAsset(WearProtocol.PAYLOAD) ?: continue
                        val stream = client.getFdForAsset(asset).await().inputStream ?: continue
                        val text = stream.bufferedReader().use { it.readText() }
                        JSONArray(text)
                        localLock.withLock {
                            if (key == "phoneHistory") receiveHistory(text, stamp)
                            else receivePitchCatalog(text, stamp)
                        }
                    } else if (path == WearProtocol.HEATMAP) {
                        val data = DataMapItem.fromDataItem(item).dataMap
                        val id = data.getString(WearProtocol.RECORD_ID).orEmpty()
                        val stamp = data.getLong(WearProtocol.RECORDED_AT)
                        if (!WearProtocol.isId(id) || id in removed().matches || stamp <= preferences.getLong("heat:$id", 0L)) continue
                        val asset = data.getAsset(WearProtocol.PAYLOAD) ?: continue
                        val stream = client.getFdForAsset(asset).await().inputStream ?: continue
                        val bytes = stream.use { it.readBounded(WearProtocol.MAX_HEAT_BYTES) } ?: continue
                        localLock.withLock {
                            if (id !in removed().matches && writeHeat(id) { it.write(bytes); true }) {
                                preferences.edit().putLong("heat:$id", stamp).apply()
                                heatUpdates.update { it + 1 }
                            }
                        }
                    } else if (WearProtocol.trackPrefix(path) != null) {
                        val removals = removed()
                        val field = if (removals.pitches.isEmpty()) null else DataMapItem.fromDataItem(item).dataMap.getString(WearProtocol.PITCH_ID)
                        if (removals.excludesMatch(path.substringAfterLast('/'), field)) {
                            removedTransfers += item.uri
                        }
                    } else if (path.startsWith(WearProtocol.NEW_PITCH) && path.removePrefix(WearProtocol.NEW_PITCH) in removed().pitches) {
                        removedTransfers += item.uri
                    } else if (path.startsWith(WearProtocol.ACK)) {
                        val id = path.removePrefix(WearProtocol.ACK)
                        if (!WearProtocol.isId(id)) continue
                        val problem = DataMapItem.fromDataItem(item).dataMap.getString(WearProtocol.ERROR)
                        if (problem.isNullOrEmpty()) confirmed += id to item.uri else rejected[id] = problem
                    }
                }
            } finally {
                items.release()
            }
            publishDeletions(client)
            for (uri in removedTransfers) client.deleteDataItems(uri, 0).await()
            for ((id, ack) in confirmed) {
                val match = File(folder, "$id.jsonl")
                val calibration = File(folder, "$id.cal.jsonl")
                val field = File(folder, "$id.field.json")
                val local = if (match.exists()) match else if (calibration.exists()) calibration else field
                if (!local.exists()) continue
                val prefix = when (local) {
                    match -> matchTrackPrefix(File(folder, "$id.pitch").takeIf { it.isFile }?.readLines().orEmpty())
                    calibration -> WearProtocol.CALIBRATION
                    else -> WearProtocol.NEW_PITCH
                }
                client.deleteDataItems(ack.buildUpon().authority("*").path(prefix + id).build(), 0).await()
                if (local.delete()) {
                    File(folder, "$id.pitch").delete()
                    message.value = "已同步到手机"
                }
            }
            if (sendPending) for (field in folder.listFiles().orEmpty().filter { it.name.endsWith(".field.json") }) {
                val id = field.name.substringBefore('.')
                if (!WearProtocol.isId(id) || id in rejected) continue
                val request = localLock.withLock buildField@{
                    if (id in removed().pitches || field.length() !in 1..4096L) return@buildField null
                    PutDataMapRequest.create(WearProtocol.NEW_PITCH + id).apply {
                        dataMap.putString(WearProtocol.PITCH_GEOMETRY, field.readText())
                    }.asPutDataRequest().setUrgent()
                } ?: continue
                client.putDataItem(request).await()
            }
            var pending = false
            for (file in folder.listFiles().orEmpty().filter { it.extension == "jsonl" }) {
                val id = file.name.substringBefore('.')
                if (!WearProtocol.isId(id) || id in removed().matches || file.length() !in 1..WearProtocol.MAX_PAYLOAD_BYTES.toLong()) continue
                rejected[id]?.let { message.value = it }
                pending = true
                if (!sendPending || id in rejected) continue
                val request = localLock.withLock buildRequest@{
                    if (!file.isFile) return@buildRequest null
                    val info = File(folder, "$id.pitch")
                    val owner = if (info.isFile) info.readLines() else emptyList()
                    if (removed().excludesMatch(id, owner.firstOrNull())) return@buildRequest null
                    val prefix = if (file.name.endsWith(".cal.jsonl")) WearProtocol.CALIBRATION else matchTrackPrefix(owner)
                    PutDataMapRequest.create(prefix + id).apply {
                        dataMap.putAsset(WearProtocol.PAYLOAD, Asset.createFromBytes(file.readBytes()))
                        dataMap.putLong(WearProtocol.RECORDED_AT, file.lastModified())
                        owner.getOrNull(0)?.takeIf { it.isNotBlank() }?.let { dataMap.putString(WearProtocol.PITCH_ID, it) }
                        owner.getOrNull(1)?.takeIf(WearProtocol::isId)?.let { dataMap.putString(WearProtocol.MATCH_SESSION_ID, it) }
                        owner.getOrNull(2)?.let { dataMap.putString(WearProtocol.PITCH_GEOMETRY, it) }
                        owner.getOrNull(3)?.let { dataMap.putString(WearProtocol.ATTACK_SECTIONS, it) }
                    }.asPutDataRequest().setUrgent()
                } ?: continue
                client.putDataItem(request).await()
            }
            if (pending && rejected.isEmpty() && sendPending) message.value = "已保存在手表，等待手机"
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            if (sendPending) message.value = "连接暂不可用，记录保存在手表"
        }
    }

    private fun receiveHistory(text: String, stamp: Long) {
        val current = removed()
        val affected = readArray(text) { it }
            .filter { it.optString("field") in current.pitches }
            .map { it.optString("id") }.filter { it.isNotBlank() && it !in current.matches }
        val updated = current.copy(matches = current.matches + affected)
        val saved = preferences.edit()
            .putString("phoneHistory", withoutRemovedHistory(text, updated))
            .putStringSet("removedHistoryIds", updated.matches)
            .putLong("phoneHistory:time", stamp).commit()
        if (saved) {
            affected.forEach(::purgeMatchFiles)
            history.value = readHistory()
        }
    }

    private fun receivePitchCatalog(text: String, stamp: Long) {
        val removed = removed().pitches
        val shared = preferences.getStringSet(SHARED_PITCH_DELETIONS, null).orEmpty()
        val queued = pendingDeletions().mapNotNull(WearDeletion::fromPath)
            .filter { it.kind == WearDeletionKind.PITCH }.mapTo(hashSetOf()) { it.id }
        // Older watches could hide a field locally without asking the phone to delete it.
        val legacyRemovals = removed - shared - queued
        val restored = if (legacyRemovals.isEmpty()) emptySet() else {
            readArray(text, ::readCatalogItem).filter { it.geometry != null && it.id in legacyRemovals }
                .mapTo(hashSetOf()) { it.id }
        }
        val remainingRemovals = removed - restored
        val visible = withoutRemovedPitches(text, remainingRemovals)
        val present = readArray(visible, ::readCatalogItem).mapTo(hashSetOf()) { it.id }
        val local = withoutRemovedPitches(preferences.getString("localFields", null), present)
        if (!preferences.edit().putString("catalog", visible).putString("localFields", local)
                .putStringSet("removedPitchIds", remainingRemovals)
                .putBoolean(PITCH_DELETION_SCOPES_RECONCILED, true)
                .putLong("catalog:time", stamp).commit()) return
        pitches.value = readPitches()
        if (restored.isNotEmpty()) {
            Log.i("PitchPulseSync", "Restored ${restored.size} phone pitches hidden by legacy watch deletions")
        }
        val choice = preferences.getString("selectedId", null)
        if (choice != null) {
            val field = pitches.value.firstOrNull { it.id == choice }
            if (field == null) {
                preferences.edit().remove("selectedId").apply()
                pitch.value = pitches.value.firstOrNull()
            } else selectPitch(field)
        } else if (pitch.value == null) pitch.value = pitches.value.firstOrNull()
    }

    fun createDraft(id: String, selected: PhonePitch?): File {
        selected?.let {
            val geometry = it.geometry?.wearJson()?.toString().orEmpty()
            File(folder, "$id.pitch").writeText("${it.id}\n${it.sessionId.orEmpty()}\n$geometry")
        }
        return File(folder, "$id.part")
    }

    fun sealMatch(draft: File, upload: Boolean, attackSections: List<AttackSection>, pendingPitch: Boolean): File {
        if (upload) {
            val metadata = File(folder, "${draft.nameWithoutExtension}.pitch")
            val timeline = attackSections.encodedAttackSections()
            if (pendingPitch) metadata.writeText("\n\n\n$timeline\npending-pitch")
            else metadata.appendText("\n$timeline")
        }
        val target = if (upload) File(folder, "${draft.nameWithoutExtension}.jsonl") else tracks.fileFor(draft.nameWithoutExtension)
        check(draft.renameTo(target)) { "暂时无法保存记录" }
        if (!upload) File(folder, "${draft.nameWithoutExtension}.pitch").delete()
        return target
    }

    private fun matchTrackPrefix(metadata: List<String>): String =
        if (metadata.getOrNull(4) == "pending-pitch") WearProtocol.TRACK_PENDING_PITCH else WearProtocol.TRACK

    fun discardDraft(draft: File) {
        File(folder, "${draft.nameWithoutExtension}.pitch").delete()
        draft.delete()
    }

    private fun readHistory(): List<WearMatchSummary> {
        val removed = removed()
        val phone = readArray(preferences.getString("phoneHistory", null), WearMatchSummary::read)
        val local = readArray(preferences.getString("localHistory", null), WearMatchSummary::read)
        return (phone + local).filterNot { removed.excludesMatch(it.id, it.pitchId) }.distinctBy { it.id }.sortedByDescending { it.start }
    }

    private fun removed() = Removals(
        preferences.getStringSet("removedHistoryIds", null).orEmpty(),
        preferences.getStringSet("removedPitchIds", null).orEmpty(),
    )

    private fun withoutRemovedHistory(raw: String?, removed: Removals): String =
        JSONArray(readArray(raw) { it }.filterNot { removed.excludesMatch(it.optString("id"), it.optString("field")) }).toString()

    private fun withoutRemovedPitches(raw: String?, ids: Set<String>): String =
        JSONArray(readArray(raw) { it }.filterNot { it.optString("id") in ids }).toString()

    private fun readPitches(): List<PhonePitch> {
        val deleted = removed().pitches
        return (readArray(preferences.getString("catalog", null), ::readCatalogItem) +
            readArray(preferences.getString("localFields", null), ::readCatalogItem))
            .filterNot { it.id in deleted }.distinctBy { it.id }
    }

    private fun readCatalogItem(raw: JSONObject) =
        PhonePitch(raw.getString("id"), raw.getString("name"), null, readWearPitch(raw))

    private fun parsePitch(raw: String): PitchConfig? = runCatching { readWearPitch(JSONObject(raw)) }.getOrNull()

    private fun writeHeat(id: String, write: (java.io.OutputStream) -> Boolean): Boolean {
        val file = AtomicFile(File(heatFolder, "$id.png"))
        val output = file.startWrite()
        return try {
            if (write(output)) {
                file.finishWrite(output)
                true
            } else {
                file.failWrite(output)
                false
            }
        } catch (_: Exception) {
            file.failWrite(output)
            false
        }
    }

    private fun java.io.InputStream.readBounded(limit: Int): ByteArray? {
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = read(buffer)
            if (count == -1) return output.toByteArray()
            if (output.size() + count > limit) return null
            output.write(buffer, 0, count)
        }
    }

    private fun <T> readArray(raw: String?, parse: (JSONObject) -> T): List<T> {
        val values = raw?.let { runCatching { JSONArray(it) }.getOrNull() } ?: return emptyList()
        return (0 until values.length()).mapNotNull { index ->
            runCatching { parse(values.getJSONObject(index)) }.getOrNull()
        }
    }
}

class WatchDataListener : WearableListenerService() {
    override fun onRequest(nodeId: String, path: String, request: ByteArray): Task<ByteArray>? =
        if (path == WearProtocol.HEART_REQUEST && request.isEmpty()) (application as WearApp).let { app ->
            if (app.sync.syncEnabled) app.heartMonitor.respond()
            else com.google.android.gms.tasks.Tasks.forResult(WearHeartResponse(WearHeartStatus.WATCH_OFFLINE).encode())
        }
        else null

    override fun onDataChanged(dataEvents: DataEventBuffer) {
        val policyChanged = dataEvents.any { it.dataItem.uri.path == WearProtocol.SYNC_POLICY }
        if (dataEvents.any { it.dataItem.uri.path?.let { path ->
                path == WearProtocol.PITCH || path == WearProtocol.PITCH_CATALOG || path == WearProtocol.HISTORY || path == WearProtocol.HEATMAP ||
                    path.startsWith(WearProtocol.ACK) || path == WearProtocol.SYNC_POLICY || WearDeletion.fromPath(path) != null
            } == true }) {
            (application as WearApp).sync.refresh(sendPending = policyChanged)
        }
    }
}
