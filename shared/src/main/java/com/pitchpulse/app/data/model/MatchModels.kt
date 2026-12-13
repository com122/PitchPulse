package com.pitchpulse.app.data.model

import kotlinx.serialization.Serializable
import kotlin.math.roundToInt

enum class PlayerPosition(val label: String) {
    WINGER("边锋"),
    MIDFIELDER("中场"),
    DEFENDER("后卫"),
    FORWARD("前锋"),
}

enum class MatchSource(val label: String) {
    SIMULATION("仿真"),
    JSONL("JSONL 导入"),
    GPX("GPX 导入"),
    WATCH("Watch 同步"),
}

/** Distance covered in one 5-minute block of match time. */
@Serializable
data class SegmentDistance(
    val index: Int,
    val phase: Int,
    val startMinute: Int,
    val distanceMeters: Float,
    val durationMs: Long = 0L,
)

/** Time spent in each heart-rate zone, Z1..Z5 based on % of max HR. */
@Serializable
data class HrZoneDurations(
    val belowZ1Ms: Long = 0,
    val zonesMs: List<Long> = List(5) { 0L },
) {
    val totalInZonesMs: Long get() = zonesMs.sum()
    val totalMs: Long get() = totalInZonesMs + belowZ1Ms

    /** Share of each zone (0..1) relative to all HR-recorded time. */
    fun share(zoneIndex: Int): Float =
        if (totalMs == 0L) 0f else zonesMs[zoneIndex].toFloat() / totalMs
}

/** Direction of play from this timestamp up to the next section. */
@Serializable
data class AttackSection(val startTimeMs: Long, val attackLeft: Boolean)

/** Stored match summary (mapped from Room's MatchEntity). */
data class MatchRecord(
    val id: String,
    val pitchId: String?,
    val pitchName: String,
    val pitchType: Int,
    val startTime: Long,
    val endTime: Long,
    val source: MatchSource,
    val position: PlayerPosition?,
    val stats: MatchStats,
    val createdAt: Long,
    val swapSecondHalf: Boolean = true,
    val invertAttackDirection: Boolean = false,
    val externalSessionId: String? = null,
    val dataOrigin: String? = null,
    val liveSessionId: String? = null,
    val trackVersion: Int = 1,
    val attackSections: List<AttackSection> = emptyList(),
)

/** Output of MatchStatsCalculator; also what is persisted per match. */
@Serializable
data class MatchStats(
    val totalDistanceMeters: Float = 0f,
    val effectiveDurationMs: Long = 0,
    val avgHr: Int = 0,
    val maxHr: Int = 0,
    val maxSpeedKmh: Float = 0f,
    val sprintCount: Int = 0,
    val sprintDistanceMeters: Float = 0f,
    val highIntensityDistanceMeters: Float = 0f,
    val firstHalfDistanceMeters: Float = 0f,
    val secondHalfDistanceMeters: Float = 0f,
    val hrZones: HrZoneDurations = HrZoneDurations(),
    val segments: List<SegmentDistance> = emptyList(),
    val rawPointCount: Int = 0,
    val validPointCount: Int = 0,
    val caloriesKcal: Int = 0,
    val avgSpo2: Int = 0,
    val minSpo2: Int = 0,
) {
    val totalDistanceKm: Float get() = totalDistanceMeters / 1000f
}

enum class ThemeMode(val label: String) {
    SYSTEM("跟随系统"),
    DARK("深色"),
    LIGHT("浅色"),
}

enum class HrCalibrationSource(val label: String) {
    ESTIMATED("年龄估算"),
    OBSERVED("比赛实测"),
    MANUAL("手动校准"),
}

/** User fitness parameters persisted with DataStore. */
data class UserSettings(
    val maxHr: Int = DEFAULT_MAX_HR,
    val restingHr: Int = DEFAULT_RESTING_HR,
    val sprintSpeedMs: Float = DEFAULT_SPRINT_SPEED,
    val sprintMinDurationSec: Float = DEFAULT_SPRINT_MIN_DURATION,
    /** Gaussian sigma of the heatmap kernel, in grid cells (grid is 120 x 80). */
    val heatmapSigma: Float = DEFAULT_HEATMAP_SIGMA,
    val age: Int = DEFAULT_AGE,
    val weightKg: Float = DEFAULT_WEIGHT_KG,
    val isMale: Boolean = true,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val onboardingCompleted: Boolean = false,
    val maxHrSource: HrCalibrationSource = HrCalibrationSource.ESTIMATED,
    val useKarvonenHrr: Boolean = false,
) {
    fun zoneLowerBoundBpm(zoneIndex: Int): Int =
        zoneLowerBoundBpm(maxHr, restingHr, useKarvonenHrr, zoneIndex)

    fun hrZoneSummaryLabel(): String = if (useKarvonenHrr) {
        "最大 $maxHr（${maxHrSource.label}）/ 静息 $restingHr bpm · 储备心率法 (HRR)"
    } else {
        "最大心率 $maxHr bpm（${maxHrSource.label}）· %最大心率法"
    }

    /**
     * Raises [maxHr] when a real match exhibits a higher sustained peak heart rate.
     * Ignored when [maxHrSource] is [HrCalibrationSource.MANUAL].
     */
    fun autoCalibratedMaxHr(sustainedPeakHr: Int?): UserSettings? {
        if (maxHrSource == HrCalibrationSource.MANUAL || sustainedPeakHr == null) return null
        val upperCap = (autoMaxHrForAge(age) + 30).coerceAtMost(220)
        val candidate = sustainedPeakHr.coerceAtMost(upperCap)
        if (candidate < 150 || candidate <= maxHr) return null
        return copy(
            maxHr = candidate,
            maxHrSource = HrCalibrationSource.OBSERVED,
            restingHr = restingHr.coerceAtMost(candidate - 20),
        )
    }

    companion object {
        const val DEFAULT_MAX_HR = 188
        const val DEFAULT_RESTING_HR = 60
        const val DEFAULT_SPRINT_SPEED = 5.5f
        const val DEFAULT_SPRINT_MIN_DURATION = 2f
        const val DEFAULT_HEATMAP_SIGMA = 2.5f
        const val DEFAULT_AGE = 28
        const val DEFAULT_WEIGHT_KG = 70f

        /** Tanaka (2001) formula for initial age-predicted maximum heart rate estimate. */
        fun autoMaxHrForAge(age: Int): Int = (208f - 0.7f * age).toInt().coerceIn(150, 215)

        /** Lower BPM threshold for HR zones 0..4 (Z1..Z5). */
        fun zoneLowerBoundBpm(
            maxHr: Int,
            restingHr: Int,
            useKarvonenHrr: Boolean,
            zoneIndex: Int,
        ): Int {
            val ratio = 0.5f + zoneIndex.coerceIn(0, 4) * 0.1f
            return if (useKarvonenHrr) {
                (restingHr + (maxHr - restingHr).coerceAtLeast(20) * ratio).roundToInt()
            } else {
                (maxHr * ratio).roundToInt()
            }
        }
    }
}
