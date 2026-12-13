package com.pitchpulse.app.data.repository

import androidx.room.withTransaction
import com.pitchpulse.app.data.file.TrackFileStore
import com.pitchpulse.app.data.local.AppDatabase
import com.pitchpulse.app.data.local.MatchDao
import com.pitchpulse.app.data.local.MatchEntity
import com.pitchpulse.app.data.local.PitchDao
import com.pitchpulse.app.data.local.encodedHrZonesJson
import com.pitchpulse.app.data.model.encodedAttackSections
import com.pitchpulse.app.data.local.encodedSegmentsJson
import com.pitchpulse.app.data.local.toModel
import com.pitchpulse.app.data.local.toRecord
import com.pitchpulse.app.data.local.TRACK_STATS_VERSION
import com.pitchpulse.app.data.local.WearDeletionEntity
import com.pitchpulse.app.data.model.AttackSection
import com.pitchpulse.app.data.model.decodedAttackSections
import com.pitchpulse.app.data.model.MatchRecord
import com.pitchpulse.app.data.model.MatchSource
import com.pitchpulse.app.data.model.MatchStats
import com.pitchpulse.app.data.model.TrackPoint
import com.pitchpulse.app.data.model.UserSettings
import com.pitchpulse.app.data.model.withInitialAttack
import com.pitchpulse.app.domain.algorithm.MatchStatsCalculator
import com.pitchpulse.protocol.WearDeletionKind
import com.pitchpulse.protocol.WearProtocol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

class MatchRepository(
    private val database: AppDatabase,
    private val matchDao: MatchDao,
    private val pitchDao: PitchDao,
    private val trackStore: TrackFileStore,
    private val thumbnails: ThumbnailRepository,
) {
    private val matchLocks = ConcurrentHashMap<String, Mutex>()

    private fun lockFor(id: String): Mutex = matchLocks.computeIfAbsent(id) { Mutex() }

    fun observeMatches(): Flow<List<MatchRecord>> =
        combine(matchDao.observeAll(), pitchDao.observeAll()) { matches, pitches ->
            val byId = pitches.associate { it.id to it.toModel() }
            matches.map { it.toRecord(it.pitchId?.let(byId::get)) }
        }

    fun observeMatch(id: String): Flow<MatchRecord?> =
        combine(matchDao.observeById(id), pitchDao.observeAll()) { m, pitches ->
            m?.toRecord(pitches.firstOrNull { it.id == m.pitchId }?.toModel())
        }

    suspend fun getEntity(id: String): MatchEntity? = matchDao.getById(id)

    suspend fun getAllEntities(): List<MatchEntity> = matchDao.getAll()

    suspend fun findByExternalSessionId(externalSessionId: String): MatchEntity? =
        matchDao.findByExternalSessionId(externalSessionId)

    suspend fun isWearDeleted(id: String): Boolean = database.wearDeletionDao().contains(WearDeletionKind.MATCH.name, id)

    suspend fun loadTrack(id: String): List<TrackPoint> = lockFor(id).withLock {
        matchDao.getById(id)?.let { trackStore.readFile(it.trackFileName) }.orEmpty()
    }

    suspend fun insert(entity: MatchEntity) = database.withTransaction {
        check(!isWearDeleted(WearProtocol.matchId(entity.id, entity.externalSessionId))) { "比赛已删除" }
        val pitchId = entity.pitchId
        check(pitchId == null || pitchDao.getById(pitchId) != null) { "球场已删除，请重试导入" }
        entity.liveSessionId?.let {
            check(database.liveSessionDao().markArchived(it, entity.id) == 1) { "比赛会话已归档，请重试导入" }
        }
        matchDao.insert(entity)
    }

    suspend fun updateAttackSections(matchId: String, sections: List<AttackSection>): Boolean {
        val updated = lockFor(matchId).withLock {
            matchDao.updateAttackSections(matchId, sections.encodedAttackSections())
        }
        if (updated > 0) {
            thumbnails.invalidate(listOf(matchId))
        }
        return updated > 0
    }

    suspend fun assignPitch(matchId: String, pitchId: String, ownHalfOnRight: Boolean, settings: UserSettings) {
        lockFor(matchId).withLock {
            val match = matchDao.getById(matchId) ?: error("比赛已删除")
            val pitch = pitchDao.getById(pitchId)?.toModel() ?: error("球场已删除，请重新选择")
            val points = trackStore.readFile(match.trackFileName)
            check(points.isNotEmpty()) { "没有可用于定场的 GPS 轨迹" }
            val analysis = withContext(Dispatchers.Default) {
                MatchStatsCalculator(MatchStatsCalculator.Config.from(settings)).analyze(points, pitch = pitch)
            }
            check(analysis.clean.isNotEmpty()) { "轨迹与该球场不重合，请检查位置或选择其他球场" }
            val halfStart = points.firstOrNull { it.p == TrackPoint.PHASE_SECOND_HALF }?.t
            val sections = match.attackSectionsJson.decodedAttackSections().withInitialAttack(
                ownHalfOnRight, match.startTime, halfStart, match.swapSecondHalf,
            )
            val secondAttack = halfStart?.let { at -> sections.lastOrNull { it.startTimeMs <= at }?.attackLeft }
            database.withTransaction {
                check(pitchDao.getById(pitchId)?.toModel() == pitch) { "球场已变更，请重新选择" }
                check(matchDao.assignPitch(matchId, pitchId, sections.encodedAttackSections(),
                    secondAttack != null && secondAttack != ownHalfOnRight, ownHalfOnRight) == 1) { "比赛已删除" }
                check(updateStatsRow(matchId, analysis.stats) == 1) { "无法重新计算比赛统计" }
            }
            thumbnails.invalidate(listOf(matchId))
        }
    }

    suspend fun updateMatchPointsAndStats(entity: MatchEntity, points: List<TrackPoint>, stats: MatchStats): Boolean {
        val updatedRows = lockFor(entity.id).withLock {
            val current = matchDao.getById(entity.id) ?: return@withLock 0
            if (current.trackFileName != entity.trackFileName) return@withLock 0
            val next = trackStore.newRevision(current.id)
            withContext(Dispatchers.IO + NonCancellable) {
                val rows = try {
                    trackStore.write(next, points)
                    updateStatsRow(current.id, stats, next.name)
                } catch (e: Exception) {
                    next.delete()
                    throw e
                }
                if (rows > 0) trackStore.deleteFile(current.trackFileName) else next.delete()
                rows
            }
        }
        if (updatedRows > 0) {
            thumbnails.invalidate(listOf(entity.id))
            return true
        }
        return false
    }

    suspend fun delete(id: String) {
        val current = matchDao.getById(id) ?: return
        deleteWearMatch(WearProtocol.matchId(id, current.externalSessionId), publish = true)
    }

    suspend fun deleteWearMatch(id: String, publish: Boolean = false) = withContext(Dispatchers.IO + NonCancellable) {
        val deleted = database.withTransaction {
            if (isWearDeleted(id)) return@withTransaction null
            val current = matchDao.findByExternalSessionId(WearProtocol.MATCH_EXTERNAL_PREFIX + id) ?: matchDao.getById(id)
            database.wearDeletionDao().add(WearDeletionEntity(WearDeletionKind.MATCH.name, id, publish && WearDeletionKind.MATCH.accepts(id)))
            current?.also { matchDao.delete(it.id) }
        }
        if (deleted != null) {
            trackStore.deleteFile(deleted.trackFileName)
            thumbnails.invalidate(listOf(deleted.id))
        }
    }

    /** Re-runs the stats engine on every stored track with the current settings. Returns the match count. */
    suspend fun recomputeAll(settings: UserSettings, onProgress: (Int, Int) -> Unit = { _, _ -> }): Int {
        val all = matchDao.getAll()
        val calculator = MatchStatsCalculator(MatchStatsCalculator.Config.from(settings))
        val updatedIds = ArrayList<String>(all.size)
        all.forEachIndexed { i, m ->
            val updated = lockFor(m.id).withLock {
                val current = matchDao.getById(m.id) ?: return@withLock false
                val points = trackStore.readFile(current.trackFileName)
                if (points.isEmpty()) return@withLock false
                val pitch = current.pitchId?.let { pitchDao.getById(it)?.toModel() }
                val stats = withContext(Dispatchers.Default) { calculator.analyze(points, pitch = pitch).stats }
                updateStatsRow(m.id, stats) > 0
            }
            if (updated) updatedIds += m.id
            onProgress(i + 1, all.size)
        }
        if (updatedIds.isNotEmpty()) {
            thumbnails.invalidate(updatedIds)
        }
        return updatedIds.size
    }

    /** Refreshes summaries kept by older versions without modifying the saved tracks. */
    suspend fun backfillLegacyStats(settings: UserSettings) {
        val legacy = matchDao.getAll().filter { it.caloriesKcal < 0 || it.statsAlgorithmVersion < TRACK_STATS_VERSION }
        if (legacy.isEmpty()) return
        val calculator = MatchStatsCalculator(MatchStatsCalculator.Config.from(settings))
        for (m in legacy) {
            lockFor(m.id).withLock {
                val current = matchDao.getById(m.id) ?: return@withLock
                if (current.caloriesKcal >= 0 && current.statsAlgorithmVersion >= TRACK_STATS_VERSION) return@withLock
                val points = trackStore.readFile(current.trackFileName)
                if (points.isEmpty()) return@withLock
                val pitch = current.pitchId?.let { pitchDao.getById(it)?.toModel() }
                val stats = withContext(Dispatchers.Default) { calculator.analyze(points, pitch = pitch).stats }
                updateStatsRow(current.id, stats)
            }
        }
    }

    private suspend fun updateStatsRow(matchId: String, stats: MatchStats, trackFileName: String? = null): Int =
        matchDao.updateStatsOnly(
            matchId = matchId,
            totalDistanceMeters = stats.totalDistanceMeters,
            effectiveDurationMs = stats.effectiveDurationMs,
            avgHr = stats.avgHr,
            maxHr = stats.maxHr,
            maxSpeedKmh = stats.maxSpeedKmh,
            sprintCount = stats.sprintCount,
            sprintDistanceMeters = stats.sprintDistanceMeters,
            highIntensityDistanceMeters = stats.highIntensityDistanceMeters,
            firstHalfDistanceMeters = stats.firstHalfDistanceMeters,
            secondHalfDistanceMeters = stats.secondHalfDistanceMeters,
            hrZonesJson = stats.encodedHrZonesJson(),
            segmentsJson = stats.encodedSegmentsJson(),
            rawPointCount = stats.rawPointCount,
            validPointCount = stats.validPointCount,
            caloriesKcal = stats.caloriesKcal.coerceAtLeast(0),
            avgSpo2 = stats.avgSpo2,
            minSpo2 = stats.minSpo2,
            trackFileName = trackFileName,
            statsAlgorithmVersion = TRACK_STATS_VERSION,
        )

    /** Scans all non-simulated stored matches for a higher sustained peak HR to calibrate [settings]. */
    suspend fun calibrateMaxHrFromStoredMatches(settings: UserSettings): UserSettings? {
        val realMatches = matchDao.getAll().filter { it.source != MatchSource.SIMULATION.name }
        if (realMatches.isEmpty()) return null
        var bestPeak = 0
        for (m in realMatches) {
            val points = loadTrack(m.id)
            if (points.isEmpty()) continue
            val peak = withContext(Dispatchers.Default) {
                MatchStatsCalculator.detectSustainedPeakHr(points)
            }
            if (peak != null && peak > bestPeak) bestPeak = peak
        }
        return settings.autoCalibratedMaxHr(if (bestPeak > 0) bestPeak else null)
    }
}
