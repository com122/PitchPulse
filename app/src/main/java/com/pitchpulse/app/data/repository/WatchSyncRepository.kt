package com.pitchpulse.app.data.repository

import androidx.health.connect.client.records.ExerciseRoute
import com.pitchpulse.app.data.model.AttackSection
import com.pitchpulse.app.data.model.MatchSource
import com.pitchpulse.app.data.model.MatchStats
import com.pitchpulse.app.data.model.PitchConfig
import com.pitchpulse.app.data.model.PlayerPosition
import kotlinx.coroutines.flow.StateFlow
import java.io.File

sealed interface WatchConnectionState {
    data class AwaitingWatch(
        val message: String = "未检测到已连接的 Wear OS 手表",
        val needsBluetoothPermission: Boolean = false,
    ) : WatchConnectionState

    data class Connected(
        val deviceName: String,
        val channelLabel: String = "Wear OS",
        val activeLink: Boolean = true,
        val lastSyncAt: Long? = null,
    ) : WatchConnectionState
}

data class PendingRouteSession(
    val sessionId: String,
    val title: String,
    val exerciseTypeLabel: String,
    val startTimeMs: Long,
    val endTimeMs: Long,
    val dataOrigin: String,
    val isFootball: Boolean,
    val consentDenied: Boolean = false,
)

data class WatchHealthSnapshot(
    val healthConnectAvailable: Boolean = false,
    val permissionsGranted: Boolean = false,
    val hrPermissionGranted: Boolean = false,
    val exercisePermissionGranted: Boolean = false,
    val latestHrBpm: Int? = null,
    val peakHr30dBpm: Int? = null,
    val restingHrBpm: Int? = null,
    val latestSpo2Pct: Int? = null,
    val exerciseCount30d: Int = 0,
    val skippedNonFootballCount: Int = 0,
    val pendingRouteSessions: List<PendingRouteSession> = emptyList(),
    val readErrors: List<String> = emptyList(),
    val enrichedMatchesCount: Int = 0,
    val importedRoutesCount: Int = 0,
    val lastSyncedAt: Long? = null,
    val statusMessage: String = "Health Connect 可同步历史心率、血氧和运动记录",
)

data class ImportOptions(
    /** Use this pitch instead of auto-matching (e.g. simulated matches). */
    val preferredPitchId: String? = null,
    val source: MatchSource = MatchSource.WATCH,
    val position: PlayerPosition? = null,
    val externalSessionId: String? = null,
    val dataOrigin: String? = null,
    val liveSessionId: String? = null,
    val swapSecondHalf: Boolean? = null,
    val attackSections: List<AttackSection> = emptyList(),
    val deferPitch: Boolean = false,
)

data class ImportResult(
    val matchId: String,
    val pitch: PitchConfig?,
    val pitchAutoCreated: Boolean,
    val pitchDistanceMeters: Double,
    val stats: MatchStats,
    val skippedLines: Int,
    val calibratedMaxHr: Int? = null,
)

/**
 * Entry point for Wear OS (e.g. Galaxy Watch 5) connection discovery, Health Connect biometric
 * syncing, and track JSONL transfers via Wearable Data Layer or local file import.
 */
interface WatchSyncRepository {
    val connectionState: StateFlow<WatchConnectionState>
    val healthSnapshot: StateFlow<WatchHealthSnapshot>
    val requiredHealthPermissions: Set<String>

    suspend fun importTrackJsonl(file: File, options: ImportOptions = ImportOptions()): ImportResult
    suspend fun refreshConnection()
    suspend fun syncWatchHealthData(): String
    suspend fun importConsentedRoute(sessionId: String, route: ExerciseRoute?): String
}
