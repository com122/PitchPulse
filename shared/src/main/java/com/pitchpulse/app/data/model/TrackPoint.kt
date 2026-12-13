package com.pitchpulse.app.data.model

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable

/**
 * One GPS/HR sample. Serialised as one JSON object per line in `filesDir/tracks/{matchId}.jsonl`.
 * This is the wire contract shared with the future Galaxy Watch 4 (Wear OS) recorder.
 *
 * Example line:
 * `{"t":1732070400000,"lat":22.543101,"lng":113.942011,"acc":3.8,"spd":2.41,"hr":152,"p":1}`
 *
 * Optional fields (omitted when absent, so older files and older readers keep working):
 * - `tu`: GNSS-derived UTC of the fix (ms). Used to align with the phone reference station.
 * - `svs`: ids of the satellites used in the fix, e.g. `["G05","E11"]`.
 * - `spdValid`: explicit measurement flag (`false` when speed was absent in source, e.g. GPX).
 * - `accEstimated`: `true` when `acc` was inferred rather than reported by GNSS/HDOP.
 * - `spo2`: blood oxygen percentage (70..100), typically sampled at halftime / rest by Watch 4.
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class TrackPoint(
    /** Epoch milliseconds (device clock). */
    val t: Long,
    /** WGS-84 latitude. */
    val lat: Double,
    /** WGS-84 longitude. */
    val lng: Double,
    /** Horizontal accuracy in meters. */
    val acc: Float = 5f,
    /** Instantaneous speed in m/s (0 when zero velocity or unknown). */
    val spd: Float = 0f,
    /** Heart rate in bpm (0 when unknown). */
    val hr: Int = 0,
    /** Phase: 1 = first half, 2 = second half, 0 = half-time / paused. */
    val p: Int = 1,
    /** Optional GNSS-derived UTC time of the fix, ms. */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val tu: Long? = null,
    /** Optional satellites used in the fix. */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val svs: List<String>? = null,
    /** Explicit speed measurement validity (null in legacy files means valid). */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val spdValid: Boolean? = null,
    /** True when horizontal accuracy was estimated rather than measured. */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val accEstimated: Boolean? = null,
    /** Optional blood oxygen saturation (%), usually captured at rest / half-time. */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val spo2: Int? = null,
) {
    companion object {
        const val PHASE_PAUSED = 0
        const val PHASE_FIRST_HALF = 1
        const val PHASE_SECOND_HALF = 2
    }
}
