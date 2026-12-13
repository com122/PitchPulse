package com.pitchpulse.protocol

import com.pitchpulse.app.data.model.PitchConfig
import com.pitchpulse.app.domain.algorithm.PitchProjector
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.hypot

object WearProtocol {
    const val TRACK = "/pitchpulse/v1/track/"
    // Older phones ignore this path instead of assigning an estimated pitch and acknowledging it.
    const val TRACK_PENDING_PITCH = "/pitchpulse/v1/track-pending-pitch/"
    const val CALIBRATION = "/pitchpulse/v1/calibration/"
    const val ACK = "/pitchpulse/v1/received/"
    const val PITCH = "/pitchpulse/v1/current-pitch"
    const val PITCH_CATALOG = "/pitchpulse/v1/pitch-catalog"
    const val NEW_PITCH = "/pitchpulse/v1/new-pitch/"
    const val HISTORY = "/pitchpulse/v1/history"
    const val HEAT_REQUEST = "/pitchpulse/v1/heat-request"
    const val HEATMAP = "/pitchpulse/v1/heatmap"
    const val LIVE = "/pitchpulse/v1/live"
    const val SYNC_POLICY = "/pitchpulse/v1/sync-policy"
    const val SYNC_ENABLED = "syncEnabled"
    const val MATCH_EXTERNAL_PREFIX = "pitchpulse-wear:"
    const val HEART_REQUEST = "/pitchpulse/v1/heart-rate"
    const val HEART_CAPABILITY = "pitchpulse_heart_rate"
    const val HEART_FRESH_MS = 20_000L
    const val PAYLOAD = "payload"
    const val PITCH_ID = "pitchId"
    const val PITCH_NAME = "pitchName"
    const val PITCH_GEOMETRY = "pitchGeometry"
    const val RECORD_ID = "recordId"
    const val RECORDED_AT = "recordedAt"
    const val MATCH_SESSION_ID = "matchSessionId"
    const val ATTACK_SECTIONS = "attackSections"
    const val ERROR = "error"
    const val MAX_PAYLOAD_BYTES = 8 * 1024 * 1024
    const val MIN_MATCH_FIXES = 30
    const val MAX_HEAT_BYTES = 512 * 1024
    const val MAX_FIX_ACCURACY_METERS = 15f

    fun isId(value: String) = value.matches(Regex("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}"))

    fun trackPrefix(path: String): String? = when {
        path.startsWith(TRACK) -> TRACK
        path.startsWith(TRACK_PENDING_PITCH) -> TRACK_PENDING_PITCH
        else -> null
    }

    fun matchId(id: String, externalId: String?): String = externalId
        ?.takeIf { it.startsWith(MATCH_EXTERNAL_PREFIX) }
        ?.removePrefix(MATCH_EXTERNAL_PREFIX)?.takeIf(::isId) ?: id
}

enum class WearDeletionKind(val prefix: String) {
    PITCH("/pitchpulse/v1/deleted-pitch/"), MATCH("/pitchpulse/v1/deleted-match/");

    fun accepts(id: String): Boolean = when (this) {
        PITCH -> id.matches(Regex("[a-zA-Z0-9_-]{1,80}"))
        MATCH -> WearProtocol.isId(id)
    }
}

data class WearDeletion(val kind: WearDeletionKind, val id: String) {
    val path: String get() = kind.prefix + id

    companion object {
        fun fromPath(path: String): WearDeletion? {
            val kind = WearDeletionKind.entries.firstOrNull { path.startsWith(it.prefix) } ?: return null
            return path.removePrefix(kind.prefix).takeIf(kind::accepts)?.let { WearDeletion(kind, it) }
        }
    }
}

enum class WearHeartStatus {
    MEASURED, OPEN_WATCH, PERMISSION, WAITING_FOR_SAMPLE, UNAVAILABLE, WATCH_OFFLINE, UPDATE_WATCH, NO_REPLY,
}

data class WearHeartResponse(val status: WearHeartStatus, val bpm: Int? = null, val measuredAt: Long? = null) {
    fun encode(): ByteArray = JSONObject().put("status", status.name).put("bpm", bpm)
        .put("measuredAt", measuredAt)
        .toString().toByteArray(Charsets.UTF_8)

    companion object {
        fun decode(bytes: ByteArray): WearHeartResponse? {
            if (bytes.size !in 1..128) return null
            return runCatching {
                val json = JSONObject(bytes.toString(Charsets.UTF_8))
                val status = WearHeartStatus.valueOf(json.getString("status"))
                val bpm = if (status == WearHeartStatus.MEASURED) {
                    json.getInt("bpm").takeIf { it in 30..240 } ?: return null
                } else null
                WearHeartResponse(status, bpm, json.optLong("measuredAt").takeIf { bpm != null && it > 0L })
            }.getOrNull()
        }
    }
}

fun PitchConfig.wearJson(): JSONObject = JSONObject().put("id", id).put("name", name)
    .put("type", pitchType).put("lat", centerLat).put("lng", centerLng)
    .put("length", lengthMeters).put("width", widthMeters).put("bearing", bearingDegrees)

fun readWearPitch(raw: JSONObject): PitchConfig? = with(raw) {
    val id = optString("id")
    val name = optString("name").trim().take(80)
    val type = optInt("type")
    val lat = optDouble("lat")
    val lng = optDouble("lng")
    val length = optDouble("length").toFloat()
    val width = optDouble("width").toFloat()
    val bearing = optDouble("bearing").toFloat()
    if (id.isBlank() || id.length > 80 || name.isBlank() || type !in PitchConfig.SUPPORTED_TYPES ||
        lat !in -89.99..89.99 || lng !in -180.0..180.0 || length !in 10f..250f ||
        width !in 5f..250f || bearing !in 0f..360f) return null
    PitchConfig(id, name, type, lat, lng, length, width, bearing)
}

enum class PitchFixResult { INSIDE, OUTSIDE, UNCERTAIN }

fun verifyPitchFix(pitch: PitchConfig, lat: Double, lng: Double, accuracyMeters: Float): PitchFixResult {
    if (accuracyMeters !in 0.1f..WearProtocol.MAX_FIX_ACCURACY_METERS ||
        lat !in -90.0..90.0 || lng !in -180.0..180.0) return PitchFixResult.UNCERTAIN
    val (x, y) = PitchProjector(pitch).normalize(lat, lng)
    val outsideLength = (abs(x - 0.5f) - 0.5f) * pitch.lengthMeters
    val outsideWidth = (abs(y - 0.5f) - 0.5f) * pitch.widthMeters
    return when {
        outsideLength <= 0f && outsideWidth <= 0f -> PitchFixResult.INSIDE
        hypot(outsideLength.coerceAtLeast(0f), outsideWidth.coerceAtLeast(0f)) > accuracyMeters -> PitchFixResult.OUTSIDE
        else -> PitchFixResult.UNCERTAIN
    }
}

data class WearMatchSummary(
    val id: String,
    val start: Long,
    val pitch: String,
    val duration: Long,
    val heart: Int,
    val maxHeart: Int,
    val meters: Double? = null,
    val sprints: Int? = null,
    val speedKmh: Double? = null,
    val pitchId: String? = null,
    val heatAvailable: Boolean = false,
    val needsMoreFixes: Boolean = false,
    val directionsAligned: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("start", start).put("pitch", pitch)
        .put("duration", duration).put("heart", heart).put("maxHeart", maxHeart)
        .put("meters", meters).put("sprints", sprints).put("speedKmh", speedKmh)
        .put("field", pitchId).put("heat", heatAvailable).put("moreFixes", needsMoreFixes)
        .put("directionsAligned", directionsAligned)

    companion object {
        fun read(raw: JSONObject) = WearMatchSummary(
            raw.getString("id"), raw.getLong("start"), raw.getString("pitch"), raw.getLong("duration"),
            raw.optInt("heart"), raw.optInt("maxHeart"),
            raw.optDouble("meters").takeIf { it.isFinite() },
            raw.optInt("sprints", -1).takeIf { it >= 0 },
            raw.optDouble("speedKmh").takeIf { it.isFinite() },
            raw.optString("field").takeIf { it.isNotBlank() },
            raw.optBoolean("heat"),
            raw.optBoolean("moreFixes"),
            raw.optBoolean("directionsAligned"),
        )
    }
}
