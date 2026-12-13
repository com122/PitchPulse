package com.pitchpulse.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface PitchDao {
    @Query("SELECT * FROM pitches ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<PitchEntity>>

    @Query("SELECT * FROM pitches ORDER BY updatedAt DESC")
    suspend fun getAll(): List<PitchEntity>

    @Query("SELECT * FROM pitches WHERE id = :id")
    suspend fun getById(id: String): PitchEntity?

    @Upsert
    suspend fun upsert(pitch: PitchEntity)

    @Query("DELETE FROM pitches WHERE id = :id")
    suspend fun delete(id: String)
}

@Dao
interface MatchDao {
    @Query("SELECT * FROM matches ORDER BY startTime DESC")
    fun observeAll(): Flow<List<MatchEntity>>

    @Query("SELECT * FROM matches ORDER BY startTime DESC")
    suspend fun getAll(): List<MatchEntity>

    @Query("SELECT * FROM matches WHERE id = :id")
    fun observeById(id: String): Flow<MatchEntity?>

    @Query("SELECT * FROM matches WHERE id = :id")
    suspend fun getById(id: String): MatchEntity?

    @Query("SELECT * FROM matches WHERE pitchId = :pitchId")
    suspend fun getByPitch(pitchId: String): List<MatchEntity>

    @Query("SELECT pitchId, COUNT(*) AS count FROM matches WHERE pitchId IS NOT NULL GROUP BY pitchId")
    fun observeCountsByPitch(): Flow<List<PitchMatchCount>>

    @Query("SELECT * FROM matches WHERE externalSessionId = :externalSessionId LIMIT 1")
    suspend fun findByExternalSessionId(externalSessionId: String): MatchEntity?

    @Insert
    suspend fun insert(match: MatchEntity)

    @Query("UPDATE matches SET pitchId = :pitchId WHERE id = :matchId")
    suspend fun updatePitch(matchId: String, pitchId: String?)

    @Query("""
        UPDATE matches SET pitchId = :pitchId, attackSectionsJson = :sectionsJson,
            swapSecondHalf = :swapSecondHalf, invertAttackDirection = :attackLeft
        WHERE id = :matchId
    """)
    suspend fun assignPitch(
        matchId: String, pitchId: String, sectionsJson: String, swapSecondHalf: Boolean, attackLeft: Boolean,
    ): Int

    @Query("UPDATE matches SET attackSectionsJson = :sectionsJson WHERE id = :matchId")
    suspend fun updateAttackSections(matchId: String, sectionsJson: String): Int

    @Query(
        """
        UPDATE matches SET
            totalDistanceMeters = :totalDistanceMeters,
            effectiveDurationMs = :effectiveDurationMs,
            avgHr = :avgHr,
            maxHr = :maxHr,
            maxSpeedKmh = :maxSpeedKmh,
            sprintCount = :sprintCount,
            sprintDistanceMeters = :sprintDistanceMeters,
            highIntensityDistanceMeters = :highIntensityDistanceMeters,
            firstHalfDistanceMeters = :firstHalfDistanceMeters,
            secondHalfDistanceMeters = :secondHalfDistanceMeters,
            hrZonesJson = :hrZonesJson,
            segmentsJson = :segmentsJson,
            rawPointCount = :rawPointCount,
            validPointCount = :validPointCount,
            caloriesKcal = :caloriesKcal,
            avgSpo2 = :avgSpo2,
            minSpo2 = :minSpo2,
            trackFileName = COALESCE(:trackFileName, trackFileName),
            statsAlgorithmVersion = :statsAlgorithmVersion,
            trackVersion = trackVersion + 1
        WHERE id = :matchId
        """
    )
    suspend fun updateStatsOnly(
        matchId: String,
        totalDistanceMeters: Float,
        effectiveDurationMs: Long,
        avgHr: Int,
        maxHr: Int,
        maxSpeedKmh: Float,
        sprintCount: Int,
        sprintDistanceMeters: Float,
        highIntensityDistanceMeters: Float,
        firstHalfDistanceMeters: Float,
        secondHalfDistanceMeters: Float,
        hrZonesJson: String,
        segmentsJson: String,
        rawPointCount: Int,
        validPointCount: Int,
        caloriesKcal: Int,
        avgSpo2: Int,
        minSpo2: Int,
        trackFileName: String?,
        statsAlgorithmVersion: Int,
    ): Int

    @Query("DELETE FROM matches WHERE id = :id")
    suspend fun delete(id: String)

    @Query("DELETE FROM matches WHERE pitchId = :pitchId")
    suspend fun deleteByPitch(pitchId: String)
}

@Dao
interface LiveSessionDao {
    @Query("SELECT * FROM live_sessions WHERE status = 'ACTIVE' ORDER BY startedAt DESC LIMIT 1")
    suspend fun getActive(): LiveSessionEntity?

    @Query("SELECT * FROM live_sessions WHERE status = 'PENDING_IMPORT' ORDER BY endedAt DESC")
    suspend fun getPendingImport(): List<LiveSessionEntity>

    @Query("SELECT * FROM live_sessions WHERE status = 'PENDING_IMPORT' ORDER BY endedAt DESC")
    fun observePendingImport(): Flow<List<LiveSessionEntity>>

    @Query("SELECT * FROM live_sessions WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): LiveSessionEntity?

    @Upsert
    suspend fun upsert(session: LiveSessionEntity)

    @Query("UPDATE live_sessions SET status = 'ARCHIVED', matchedMatchId = :matchId WHERE id = :id AND status = 'PENDING_IMPORT'")
    suspend fun markArchived(id: String, matchId: String): Int

    @Query("UPDATE live_sessions SET status = 'DISMISSED' WHERE id = :id AND status = 'PENDING_IMPORT' AND matchedMatchId IS NULL")
    suspend fun dismissPending(id: String): Int

    @Query("SELECT EXISTS(SELECT 1 FROM live_sessions WHERE pitchId = :pitchId AND status = 'ACTIVE')")
    suspend fun hasActivePitch(pitchId: String): Boolean

    @Query("DELETE FROM live_sessions WHERE pitchId = :pitchId AND status != 'ACTIVE'")
    suspend fun deleteFinishedByPitch(pitchId: String)
}

@Dao
interface WearDeletionDao {
    @Query("SELECT EXISTS(SELECT 1 FROM wear_deletions WHERE kind = :kind AND id = :id)")
    suspend fun contains(kind: String, id: String): Boolean

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun add(deletion: WearDeletionEntity)

    @Query("SELECT * FROM wear_deletions WHERE pending = 1")
    fun observePending(): Flow<List<WearDeletionEntity>>

    @Query("SELECT * FROM wear_deletions WHERE pending = 1")
    suspend fun pending(): List<WearDeletionEntity>

    @Query("UPDATE wear_deletions SET pending = 0 WHERE kind = :kind AND id = :id")
    suspend fun markSent(kind: String, id: String)
}
