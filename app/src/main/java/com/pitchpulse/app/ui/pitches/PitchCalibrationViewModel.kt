package com.pitchpulse.app.ui.pitches

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pitchpulse.app.data.local.AppDatabase
import com.pitchpulse.app.data.model.PitchConfig
import com.pitchpulse.app.data.model.TrackPoint
import com.pitchpulse.app.data.repository.PitchRepository
import com.pitchpulse.app.data.settings.SettingsRepository
import com.pitchpulse.app.domain.algorithm.CoordTransform
import com.pitchpulse.app.domain.algorithm.GeoMath
import com.pitchpulse.app.domain.algorithm.MatchStatsCalculator
import com.pitchpulse.app.domain.algorithm.PitchCornerSolver
import com.pitchpulse.app.domain.algorithm.PitchProjector
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import kotlin.math.ceil


enum class MapLayer(val id: String, val label: String, val gcj02: Boolean) {
    ESRI("esri", "Esri 卫星", false),
    OSM("osm", "OSM 街道", false),
    AMAP("amap", "高德卫星", true);

    companion object {
        fun of(id: String) = entries.firstOrNull { it.id == id } ?: AMAP
    }
}

data class CalibrationUiState(
    val loaded: Boolean = false,
    val isNew: Boolean = true,
    val id: String = "",
    val name: String = "",
    val pitchType: Int = 7,
    val centerLat: Double = 22.5431,
    val centerLng: Double = 113.9420,
    val lengthMeters: Float = 60f,
    val widthMeters: Float = 40f,
    val bearingDegrees: Float = 0f,
    /** True once the draft rectangle is meaningful (existing pitch or 4 corners solved). */
    val hasGeometry: Boolean = false,
    val layer: MapLayer = MapLayer.AMAP,
    /** Tapped corner flags in WGS-84 (lat, lng). */
    val corners: List<DoubleArray> = emptyList(),
    val maxCornerResidualMeters: Float? = null,
    val skewDegrees: Float? = null,
    val calibrationWarning: Boolean = false,
    val networkAvailable: Boolean = true,
    val tilesFailing: Boolean = false,
    /** Incremented to ask the map to fit the rectangle. */
    val fitRequest: Int = 0,
    val saving: Boolean = false,
    val isRemarking: Boolean = false,
    val fromMatch: Boolean = false,
    val trackPreview: List<CoordTransform.LatLng> = emptyList(),
)

class PitchCalibrationViewModel(
    private val pitchId: String?,
    private val pitchRepository: PitchRepository,
    private val settingsRepository: SettingsRepository,
    private val wearBridge: com.pitchpulse.app.data.repository.WearBridge,
    private val loadMatchTrack: (suspend () -> List<TrackPoint>)? = null,
) : ViewModel() {

    private val _state = MutableStateFlow(CalibrationUiState())
    val state: StateFlow<CalibrationUiState> = _state.asStateFlow()

    private val _events = Channel<String>(Channel.BUFFERED)
    /** "saved" closes the screen; anything else is a message. */
    val events = _events.receiveAsFlow()
    val watchCalibration = wearBridge.calibration

    private var savedBaseline: CalibrationUiState? = null

    init {
        viewModelScope.launch {
            val layer = MapLayer.of(settingsRepository.mapLayer.first())
            val existing = pitchId?.let { pitchRepository.getPitch(it) }
            val s = if (existing != null) {
                CalibrationUiState(
                    loaded = true, isNew = false, id = existing.id, name = existing.name,
                    pitchType = existing.pitchType, centerLat = existing.centerLat, centerLng = existing.centerLng,
                    lengthMeters = existing.lengthMeters, widthMeters = existing.widthMeters,
                    bearingDegrees = existing.bearingDegrees, hasGeometry = true, layer = layer,
                    fitRequest = 1,
                ).also { savedBaseline = it }
            } else {
                // Start the map where the user's most recent pitch is.
                val ref = pitchRepository.getAll().firstOrNull()
                val points = try {
                    loadMatchTrack?.invoke().orEmpty()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    emptyList()
                }
                val route = withContext(Dispatchers.Default) {
                    MatchStatsCalculator().clean(points).map { CoordTransform.LatLng(it.point.lat, it.point.lng) }
                }
                val centerLat = route.map { it.lat }.sorted().let { it.getOrNull(it.size / 2) }
                val centerLng = route.map { it.lng }.sorted().let { it.getOrNull(it.size / 2) }
                val stride = ceil(route.size / 800.0).toInt().coerceAtLeast(1)
                val (l, w) = PitchConfig.defaultSizeFor(7)
                CalibrationUiState(
                    loaded = true, isNew = true, id = UUID.randomUUID().toString(), name = "",
                    pitchType = 7, centerLat = centerLat ?: ref?.centerLat ?: 22.5431,
                    centerLng = centerLng ?: ref?.centerLng ?: 113.9420,
                    lengthMeters = l, widthMeters = w, bearingDegrees = 0f, hasGeometry = false, layer = layer,
                    fromMatch = loadMatchTrack != null,
                    trackPreview = route.filterIndexed { index, _ -> index % stride == 0 || index == route.lastIndex },
                )
            }
            _state.value = s
        }
    }

    // ---- Mode / map plumbing ----

    fun refreshWatchCalibration() = wearBridge.refresh()

    fun applyWatchCalibration(): Boolean {
        val recording = watchCalibration.value ?: return false
        val corners = if (recording.points.size == 4) {
            recording.points.map { doubleArrayOf(it.lat, it.lng) }
        } else {
            fitCornersFromPerimeter(recording.points.map { GpsSample(it.lat, it.lng, it.acc, it.t) })
        }
        if (corners == null) {
            viewModelScope.launch { _events.send("手表路径没有走出闭合球场，请沿边线重测") }
            return false
        }
        val proposed = solved(_state.value.copy(corners = corners, isRemarking = false))
        if (proposed.lengthMeters < 15f || proposed.widthMeters < 10f) {
            viewModelScope.launch { _events.send("手表结果尺寸过小，请在角旗处重测") }
            return false
        }
        _state.value = proposed
        return true
    }

    fun setNetworkAvailable(available: Boolean) = _state.update { it.copy(networkAvailable = available) }

    fun setLayer(layer: MapLayer) {
        _state.update { it.copy(layer = layer, tilesFailing = false) }
        viewModelScope.launch { settingsRepository.setMapLayer(layer.id) }
    }

    fun onTileStatus(ok: Boolean) = _state.update { it.copy(tilesFailing = !ok) }

    /**
     * A tap on the map. Coordinates are in the datum of [layerId]'s imagery: AMap tiles are GCJ-02,
     * so the point is converted back to WGS-84 before being stored.
     */
    fun onMapClick(lat: Double, lng: Double, layerId: String) {
        val wgs = if (MapLayer.of(layerId).gcj02) CoordTransform.gcj02ToWgs84(lat, lng)
        else CoordTransform.LatLng(lat, lng)
        _state.update { s ->
            val corners = (if (s.corners.size >= 4) emptyList() else s.corners) + listOf(doubleArrayOf(wgs.lat, wgs.lng))
            if (corners.size == 4) {
                solved(s.copy(corners = corners, isRemarking = false))
            } else {
                s.copy(corners = corners, hasGeometry = false)
            }
        }
    }

    private fun solved(s: CalibrationUiState): CalibrationUiState {
        val sol = PitchCornerSolver.solve(s.corners)
        return s.copy(
            centerLat = sol.centerLat,
            centerLng = sol.centerLng,
            lengthMeters = sol.lengthMeters,
            widthMeters = sol.widthMeters,
            bearingDegrees = sol.bearingDegrees,
            pitchType = PitchConfig.closestType(sol.lengthMeters, sol.widthMeters),
            hasGeometry = true,
            maxCornerResidualMeters = sol.maxCornerResidualMeters,
            skewDegrees = sol.skewDegrees,
            calibrationWarning = sol.hasWarning,
            fitRequest = s.fitRequest + 1,
        )
    }

    fun beginRemark() = _state.update { s ->
        if (!s.isNew && savedBaseline == null && s.hasGeometry) savedBaseline = s
        s.copy(
            corners = emptyList(),
            hasGeometry = false,
            isRemarking = !s.isNew && savedBaseline != null,
            maxCornerResidualMeters = null,
            skewDegrees = null,
            calibrationWarning = false,
        )
    }

    fun cancelRemark() {
        val base = savedBaseline ?: return
        _state.update { cur ->
            base.copy(
                layer = cur.layer,
                networkAvailable = cur.networkAvailable,
                tilesFailing = cur.tilesFailing,
                isRemarking = false,
                fitRequest = cur.fitRequest + 1,
            )
        }
    }

    fun undoCorner() = _state.update {
        val next = it.corners.dropLast(1)
        it.copy(
            corners = next,
            hasGeometry = next.size >= 4 || (!it.isNew && !it.isRemarking && it.hasGeometry && next.isEmpty()),
            maxCornerResidualMeters = null,
            skewDegrees = null,
            calibrationWarning = false,
        )
    }

    fun clearCorners() = _state.update {
        it.copy(
            corners = emptyList(),
            hasGeometry = false,
            maxCornerResidualMeters = null,
            skewDegrees = null,
            calibrationWarning = false,
        )
    }

    /** JSON for `PP.setOverlay`, converted into the display datum of the active layer. */
    fun overlayJson(s: CalibrationUiState): String {
        fun disp(lat: Double, lng: Double): JSONArray {
            val p = if (s.layer.gcj02) CoordTransform.wgs84ToGcj02(lat, lng) else CoordTransform.LatLng(lat, lng)
            return JSONArray().put(p.lat).put(p.lng)
        }
        val o = JSONObject()
        o.put("corners", JSONArray().apply { s.corners.forEach { put(disp(it[0], it[1])) } })
        if (s.hasGeometry) {
            val rect = PitchProjector(draft(s)).cornersLatLng()
            o.put("rect", JSONArray().apply { rect.forEach { put(disp(it[0], it[1])) } })
            o.put("center", disp(s.centerLat, s.centerLng))
        }
        return o.toString()
    }

    /** Map centre in the display datum, as (lat, lng). */
    fun displayCenter(s: CalibrationUiState): DoubleArray {
        val p = if (s.layer.gcj02) CoordTransform.wgs84ToGcj02(s.centerLat, s.centerLng) else CoordTransform.LatLng(s.centerLat, s.centerLng)
        return doubleArrayOf(p.lat, p.lng)
    }

    // ---- Review and fine adjustment ----

    fun setName(name: String) = _state.update { it.copy(name = name.take(40)) }

    fun setPitchType(type: Int, applyDefaultSize: Boolean) = _state.update {
        if (applyDefaultSize) {
            val (l, w) = PitchConfig.defaultSizeFor(type)
            it.copy(pitchType = type, lengthMeters = l, widthMeters = w)
        } else it.copy(pitchType = type)
    }

    fun setLength(v: Float) = _state.update { it.copy(lengthMeters = v) }
    fun setWidth(v: Float) = _state.update { it.copy(widthMeters = v) }
    fun setBearing(v: Float) = _state.update {
        it.copy(bearingDegrees = GeoMath.normalizeDegrees(v.toDouble()).toFloat())
    }

    private fun draft(s: CalibrationUiState) = PitchConfig(
        id = s.id,
        name = s.name.ifBlank { defaultName(s) },
        pitchType = s.pitchType,
        centerLat = s.centerLat,
        centerLng = s.centerLng,
        lengthMeters = s.lengthMeters,
        widthMeters = s.widthMeters,
        bearingDegrees = s.bearingDegrees,
    )

    private fun defaultName(s: CalibrationUiState) =
        if (s.id == AppDatabase.DEMO_PITCH_ID) "标准 7 人制演示球场" else "${s.pitchType} 人制球场"

    fun save() {
        val s = _state.value
        val error = when {
            s.centerLat !in -90.0..90.0 -> "纬度格式不正确"
            s.centerLng !in -180.0..180.0 -> "经度格式不正确"
            !s.hasGeometry || (s.isNew && s.corners.size < 4) || (s.isRemarking && s.corners.size < 4) ->
                "请先完成 4 个角旗位置标定"
            s.lengthMeters < 15f || s.widthMeters < 10f -> "球场尺寸过小（至少 15 × 10 m）"
            else -> null
        }
        if (error != null) {
            viewModelScope.launch { _events.send(error) }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(saving = true) }
            try {
                val pitch = draft(s)
                pitchRepository.save(pitch)
                wearBridge.publishPitch(pitch)
                _events.send(SAVED)
            } catch (e: Exception) {
                _events.send("保存失败：${e.message}")
            } finally {
                _state.update { it.copy(saving = false) }
            }
        }
    }

    companion object {
        const val SAVED = "saved"
    }
}
