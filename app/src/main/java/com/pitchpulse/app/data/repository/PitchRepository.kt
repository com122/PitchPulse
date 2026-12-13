package com.pitchpulse.app.data.repository

import androidx.room.withTransaction
import com.pitchpulse.app.data.file.TrackFileStore
import com.pitchpulse.app.data.local.AppDatabase
import com.pitchpulse.app.data.local.MatchDao
import com.pitchpulse.app.data.local.PitchDao
import com.pitchpulse.app.data.local.WearDeletionEntity
import com.pitchpulse.app.data.local.toEntity
import com.pitchpulse.app.data.local.toModel
import com.pitchpulse.app.data.model.PitchConfig
import com.pitchpulse.app.data.model.TrackPoint
import com.pitchpulse.app.domain.algorithm.GeoMath
import com.pitchpulse.app.domain.algorithm.PitchEstimator
import com.pitchpulse.app.service.ActiveMatchController
import com.pitchpulse.protocol.WearDeletionKind
import com.pitchpulse.protocol.WearProtocol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

class PitchRepository(
    private val database: AppDatabase,
    private val pitchDao: PitchDao,
    private val matchDao: MatchDao,
    private val trackStore: TrackFileStore,
    private val thumbnails: ThumbnailRepository,
) {
    data class Resolution(
        val pitch: PitchConfig,
        val autoCreated: Boolean,
        /** Distance from the track centroid to the pitch centre, meters. */
        val distanceMeters: Double,
    )

    fun observePitches(): Flow<List<PitchConfig>> = pitchDao.observeAll().map { list -> list.map { it.toModel() } }

    fun observeMatchCounts(): Flow<Map<String, Int>> =
        matchDao.observeCountsByPitch().map { list -> list.associate { it.pitchId to it.count } }

    suspend fun getPitch(id: String): PitchConfig? = pitchDao.getById(id)?.toModel()

    suspend fun getAll(): List<PitchConfig> = pitchDao.getAll().map { it.toModel() }

    suspend fun save(pitch: PitchConfig) {
        val existing = database.withTransaction {
            check(!isDeleted(pitch.id)) { "球场已删除" }
            val now = System.currentTimeMillis()
            val current = pitchDao.getById(pitch.id)
            pitchDao.upsert(pitch.toEntity(createdAt = current?.createdAt ?: now, updatedAt = now))
            current
        }
        if (existing != null) {
            thumbnails.invalidate(matchDao.getByPitch(pitch.id).map { it.id })
        }
    }

    suspend fun isDeleted(id: String): Boolean = database.wearDeletionDao().contains(WearDeletionKind.PITCH.name, id)

    /** Returns null while the pitch is in use by a live match. */
    suspend fun delete(id: String, publish: Boolean = true): Int? = withContext(Dispatchers.IO + NonCancellable) {
        val affected = database.withTransaction {
            if (isDeleted(id)) return@withTransaction emptyList()
            val sessions = database.liveSessionDao()
            if (ActiveMatchController.state.value.let { it.active && it.pitchId == id } || sessions.hasActivePitch(id)) {
                return@withTransaction null
            }
            val deletions = database.wearDeletionDao()
            deletions.add(WearDeletionEntity(WearDeletionKind.PITCH.name, id, publish && WearDeletionKind.PITCH.accepts(id)))
            val matches = matchDao.getByPitch(id)
            for (match in matches) {
                val matchId = WearProtocol.matchId(match.id, match.externalSessionId)
                deletions.add(WearDeletionEntity(WearDeletionKind.MATCH.name, matchId, publish && WearDeletionKind.MATCH.accepts(matchId)))
            }
            matchDao.deleteByPitch(id)
            sessions.deleteFinishedByPitch(id)
            pitchDao.delete(id)
            matches
        } ?: return@withContext null
        affected.forEach { trackStore.deleteFile(it.trackFileName) }
        thumbnails.invalidate(affected.map { it.id })
        affected.size
    }

    /**
     * Picks the pitch for a track: the preferred pitch if it exists, else the saved pitch nearest to
     * the track centroid (within [MATCH_RADIUS_METERS] or the pitch's own diagonal), else a new
     * pitch estimated from the track's shape.
     */
    suspend fun resolveForTrack(points: List<TrackPoint>, preferredPitchId: String?): Resolution {
        val centroid = PitchEstimator.centroid(points)
        if (preferredPitchId != null) {
            getPitch(preferredPitchId)?.let { p ->
                val d = centroid?.let { GeoMath.distanceMeters(it[0], it[1], p.centerLat, p.centerLng) } ?: 0.0
                return Resolution(p, autoCreated = false, distanceMeters = d)
            }
        }
        val all = getAll()
        if (centroid != null) {
            val nearest = all.minByOrNull { GeoMath.distanceMeters(centroid[0], centroid[1], it.centerLat, it.centerLng) }
            if (nearest != null) {
                val d = GeoMath.distanceMeters(centroid[0], centroid[1], nearest.centerLat, nearest.centerLng)
                val diagonal = Math.hypot(nearest.lengthMeters.toDouble(), nearest.widthMeters.toDouble())
                if (d <= maxOf(MATCH_RADIUS_METERS, diagonal)) {
                    return Resolution(nearest, autoCreated = false, distanceMeters = d)
                }
            }
            val date = SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(Date(points.minOf { it.t }))
            val estimated = PitchEstimator.estimate(points, UUID.randomUUID().toString(), "自动识别球场 $date")
            if (estimated != null) {
                save(estimated)
                return Resolution(estimated, autoCreated = true, distanceMeters = 0.0)
            }
            if (nearest != null) {
                val d = GeoMath.distanceMeters(centroid[0], centroid[1], nearest.centerLat, nearest.centerLng)
                return Resolution(nearest, autoCreated = false, distanceMeters = d)
            }
            // No pitches at all and too few points to estimate: default-size pitch on the centroid.
            val (l, w) = PitchConfig.defaultSizeFor(7)
            val fallback = PitchConfig(UUID.randomUUID().toString(), "自动创建球场 $date", 7, centroid[0], centroid[1], l, w, 0f)
            save(fallback)
            return Resolution(fallback, autoCreated = true, distanceMeters = 0.0)
        }
        throw IllegalStateException("轨迹中没有有效坐标点")
    }

    companion object {
        const val MATCH_RADIUS_METERS = 500.0
    }
}
