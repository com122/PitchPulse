package com.pitchpulse.app.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

const val TRACK_STATS_VERSION = 2

@Entity(tableName = "pitches")
data class PitchEntity(
    @PrimaryKey val id: String,
    val name: String,
    val pitchType: Int,
    val centerLat: Double,
    val centerLng: Double,
    val lengthMeters: Float,
    val widthMeters: Float,
    val bearingDegrees: Float,
    val createdAt: Long,
    val updatedAt: Long,
)

/**
 * Match summary metadata. Raw samples live in `filesDir/tracks/{id}.jsonl`, not in SQLite.
 * The repository handles pitch and match removal together. Legacy rows can have no pitch.
 */
@Entity(
    tableName = "matches",
    indices = [Index("pitchId"), Index("startTime"), Index("externalSessionId", unique = true)],
)
data class MatchEntity(
    @PrimaryKey val id: String,
    val pitchId: String?,
    val startTime: Long,
    val endTime: Long,
    val source: String,
    val position: String?,
    val trackFileName: String,
    val totalDistanceMeters: Float,
    val effectiveDurationMs: Long,
    val avgHr: Int,
    val maxHr: Int,
    val maxSpeedKmh: Float,
    val sprintCount: Int,
    val sprintDistanceMeters: Float,
    val highIntensityDistanceMeters: Float,
    val firstHalfDistanceMeters: Float,
    val secondHalfDistanceMeters: Float,
    /** JSON of HrZoneDurations. */
    val hrZonesJson: String,
    /** JSON of List<SegmentDistance>. */
    val segmentsJson: String,
    val rawPointCount: Int,
    val validPointCount: Int,
    val createdAt: Long,
    val swapSecondHalf: Boolean = true,
    val invertAttackDirection: Boolean = false,
    /** Persisted calories (-1 = legacy row needing backfill). */
    val caloriesKcal: Int = -1,
    val avgSpo2: Int = 0,
    val minSpo2: Int = 0,
    val externalSessionId: String? = null,
    val dataOrigin: String? = null,
    val liveSessionId: String? = null,
    val trackVersion: Int = 1,
    @ColumnInfo(defaultValue = "'[]'") val attackSectionsJson: String = "[]",
    @ColumnInfo(defaultValue = "0") val statsAlgorithmVersion: Int = TRACK_STATS_VERSION,
)

@Entity(
    tableName = "live_sessions",
    indices = [Index("status"), Index("startedAt")],
)
data class LiveSessionEntity(
    @PrimaryKey val id: String,
    val pitchId: String,
    val pitchName: String,
    val position: String,
    val startedAt: Long,
    val endedAt: Long?,
    val accumulatedMs: Long,
    val lastResumedAt: Long,
    val paused: Boolean,
    val halfPhase: Int,
    val swappedSides: Boolean,
    /** ACTIVE / PENDING_IMPORT / ARCHIVED / DISMISSED */
    val status: String,
    val matchedMatchId: String?,
    @ColumnInfo(defaultValue = "'[]'") val attackSectionsJson: String = "[]",
)

data class PitchMatchCount(
    @ColumnInfo(name = "pitchId") val pitchId: String,
    @ColumnInfo(name = "count") val count: Int,
)

@Entity(tableName = "wear_deletions", primaryKeys = ["kind", "id"])
data class WearDeletionEntity(val kind: String, val id: String, val pending: Boolean)
