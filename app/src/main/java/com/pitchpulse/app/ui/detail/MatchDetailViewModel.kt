package com.pitchpulse.app.ui.detail

import android.content.Context
import android.graphics.Bitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pitchpulse.app.data.export.ReportExporter
import com.pitchpulse.app.data.model.AttackSection
import com.pitchpulse.app.data.model.EnhancementSettings
import com.pitchpulse.app.data.model.MatchRecord
import com.pitchpulse.app.data.model.MatchSource
import com.pitchpulse.app.data.model.MatchStats
import com.pitchpulse.app.data.model.PitchConfig
import com.pitchpulse.app.data.model.RefPlacement
import com.pitchpulse.app.data.model.TrackPoint
import com.pitchpulse.app.data.model.UserSettings
import com.pitchpulse.app.data.repository.MatchRepository
import com.pitchpulse.app.data.repository.PitchRepository
import com.pitchpulse.app.data.repository.ReferenceRepository
import com.pitchpulse.app.data.settings.SettingsRepository
import com.pitchpulse.app.domain.algorithm.AccuracyEnhancer
import com.pitchpulse.app.domain.algorithm.AccuracyReport
import com.pitchpulse.app.domain.algorithm.HeatmapGenerator
import com.pitchpulse.app.domain.algorithm.MatchAnalysis
import com.pitchpulse.app.domain.algorithm.MatchStatsCalculator
import com.pitchpulse.app.domain.algorithm.PitchFrame
import com.pitchpulse.app.domain.algorithm.PitchProjector
import com.pitchpulse.app.domain.algorithm.ProjectedPoint
import com.pitchpulse.app.domain.algorithm.ReferenceStation
import com.pitchpulse.app.util.Formatters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.hypot

enum class MatchSegment(val label: String, val phase: Int?) {
    FULL("全场", null), FIRST("上半场", TrackPoint.PHASE_FIRST_HALF), SECOND("下半场", TrackPoint.PHASE_SECOND_HALF)
}

enum class PitchLayer(val label: String) { HEATMAP("热区"), OCCUPANCY("停留"), TRACK("轨迹"), SPRINTS("冲刺") }

enum class TrackMode(val label: String) { RAW("原始"), ENHANCED("增强") }

data class MatchDetailUiState(
    val loading: Boolean = true,
    val error: String? = null,
    val match: MatchRecord? = null,
    val pitch: PitchConfig? = null,
    val savedPitches: List<PitchConfig> = emptyList(),
    val assigningPitch: Boolean = false,
    val settings: UserSettings = UserSettings(),
    val segment: MatchSegment = MatchSegment.FULL,
    val swapSecondHalf: Boolean = true,
    val invertAttackDirection: Boolean = false,
    val attackSections: List<AttackSection> = emptyList(),
    val secondHalfStartMs: Long? = null,
    val savingAttackSections: Boolean = false,
    val layer: PitchLayer = PitchLayer.HEATMAP,
    val rendering: Boolean = false,
    val heatmap: Bitmap? = null,
    val projected: List<ProjectedPoint> = emptyList(),
    val sprintPaths: List<List<ProjectedPoint>> = emptyList(),
    /** Stats of the selected segment. */
    val stats: MatchStats = MatchStats(),
    /** Full-match stats (for the 5-minute chart). */
    val fullStats: MatchStats = MatchStats(),
    val exporting: Boolean = false,
    val mode: TrackMode = TrackMode.ENHANCED,
    /** Accuracy-enhancement result; null while computing or when it failed. */
    val report: AccuracyReport? = null,
    val enhancementError: String? = null,
    /** Raw full-match stats, to show the difference in the report card. */
    val rawFullStats: MatchStats = MatchStats(),
    val enhancedFullStats: MatchStats? = null,
    /** Reference-station coverage of this match (0..1), null when none overlaps. */
    val referenceOverlap: Double? = null,
    /** Candidate reference sessions overlapping this match (real/sim separated). */
    val availableReferences: List<ReferenceRepository.Candidate> = emptyList(),
    /** Null means auto-select best valid candidate; otherwise explicit reference session ID. */
    val selectedReferenceId: String? = null,
    /** True when the user explicitly disabled reference-station correction for this match. */
    val referenceDisabled: Boolean = false,
) {
    val directionsAligned: Boolean get() = attackSections.isNotEmpty() || swapSecondHalf
    val attackingLeft: Boolean get() = attackSections.isEmpty() && invertAttackDirection
    val attackArrow: String get() = if (attackingLeft) "←" else "→"
}

sealed interface DetailEvent {
    data class Toast(val text: String) : DetailEvent
    data object Closed : DetailEvent
}

class MatchDetailViewModel(
    private val matchId: String,
    private val appContext: Context,
    private val matchRepository: MatchRepository,
    private val pitchRepository: PitchRepository,
    private val settingsRepository: SettingsRepository,
    private val referenceRepository: ReferenceRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(MatchDetailUiState())
    val state: StateFlow<MatchDetailUiState> = _state.asStateFlow()

    private val _events = Channel<DetailEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    private var points: List<TrackPoint>? = null
    private var rawAnalyses: Map<MatchSegment, MatchAnalysis> = emptyMap()
    private var enhancedAnalyses: Map<MatchSegment, MatchAnalysis>? = null
    private var rawKey: Any? = null
    private var enhancedKey: Any? = null
    private var lastEnhancement: EnhancementSettings? = null
    private var lastSessionsVersion: Int = 0
    private var renderJob: Job? = null
    private var modeChosen = false
    private var lastDirection: Triple<Boolean, Boolean, List<AttackSection>>? = null
    private var lastTrackVersion: Int? = null
    private var initialLoadDone = false
    private val createdAtMs = System.currentTimeMillis()

    private data class Inputs(
        val match: MatchRecord?,
        val pitch: PitchConfig?,
        val savedPitches: List<PitchConfig>,
        val settings: UserSettings,
        val enhancement: EnhancementSettings,
        val sessionsVersion: Int,
    )

    init {
        viewModelScope.launch { referenceRepository.refresh() }
        viewModelScope.launch {
            combine(
                matchRepository.observeMatch(matchId),
                pitchRepository.observePitches(),
                settingsRepository.settings,
                settingsRepository.enhancement,
                referenceRepository.sessions,
            ) { m, pitches, s, e, sessions ->
                Inputs(m, pitches.firstOrNull { it.id == m?.pitchId }, pitches, s, e, sessions.hashCode())
            }.collect { inputs ->
                val match = inputs.match
                if (match == null) {
                    renderJob?.cancel()
                    points = null
                    rawAnalyses = emptyMap()
                    enhancedAnalyses = null
                    rawKey = null
                    enhancedKey = null
                    if (initialLoadDone || _state.value.match != null) {
                        _state.update { it.copy(loading = false, match = null, rendering = false, error = "该比赛已被删除") }
                        _events.send(DetailEvent.Closed)
                    } else {
                        _state.update { it.copy(loading = false, error = "比赛不存在或已被删除") }
                    }
                    return@collect
                }
                if (lastTrackVersion != null && match.trackVersion != lastTrackVersion) {
                    renderJob?.cancel()
                    points = null
                    rawKey = null
                    enhancedKey = null
                    enhancedAnalyses = null
                }
                lastTrackVersion = match.trackVersion
                if (!modeChosen) {
                    modeChosen = true
                    _state.update { it.copy(mode = if (inputs.enhancement.defaultEnhanced) TrackMode.ENHANCED else TrackMode.RAW) }
                }
                val direction = Triple(match.swapSecondHalf, match.invertAttackDirection, match.attackSections)
                if (lastDirection != direction) {
                    lastDirection = direction
                    _state.update { it.copy(
                        swapSecondHalf = direction.first,
                        invertAttackDirection = direction.second,
                        attackSections = direction.third,
                    ) }
                }
                lastEnhancement = inputs.enhancement
                lastSessionsVersion = inputs.sessionsVersion
                _state.update { it.copy(match = match, pitch = inputs.pitch, savedPitches = inputs.savedPitches, settings = inputs.settings) }
                try {
                    if (!initialLoadDone) {
                        ensureRaw(inputs.settings, inputs.pitch)
                        if (inputs.pitch != null && inputs.enhancement.defaultEnhanced) {
                            ensureEnhanced(match, inputs.pitch, inputs.settings, inputs.enhancement, inputs.sessionsVersion)
                        }
                        val remaining = 220L - (System.currentTimeMillis() - createdAtMs)
                        if (remaining > 0L) delay(remaining)
                        rerender()
                        initialLoadDone = true
                        if (inputs.pitch != null && !inputs.enhancement.defaultEnhanced) {
                            ensureEnhanced(match, inputs.pitch, inputs.settings, inputs.enhancement, inputs.sessionsVersion)
                            rerender()
                        }
                    } else {
                        ensureRaw(inputs.settings, inputs.pitch)
                        rerender()
                        if (inputs.pitch != null) {
                            ensureEnhanced(match, inputs.pitch, inputs.settings, inputs.enhancement, inputs.sessionsVersion)
                        }
                        rerender()
                    }
                } catch (e: Exception) {
                    _state.update { it.copy(loading = false, error = "轨迹读取失败：${e.message}") }
                }
            }
        }
    }

    private suspend fun ensureRaw(settings: UserSettings, pitch: PitchConfig?) {
        val pts = points ?: matchRepository.loadTrack(matchId).also { points = it }
        if (pts.isEmpty()) throw IllegalStateException("轨迹文件为空")
        val config = MatchStatsCalculator.Config.from(settings)
        val key = config to pitch
        if (key == rawKey) return
        rawAnalyses = withContext(Dispatchers.Default) {
            val calc = MatchStatsCalculator(config)
            val clean = calc.clean(pts, pitch)
            MatchSegment.entries.associateWith { calc.analyzeFromClean(pts, clean, it.phase) }
        }
        rawKey = key
        val secondHalfStart = pts.asSequence().filter { it.p == TrackPoint.PHASE_SECOND_HALF }.minOfOrNull { it.t }
        _state.update { it.copy(rawFullStats = rawAnalyses.getValue(MatchSegment.FULL).stats, secondHalfStartMs = secondHalfStart) }
    }

    /** Runs the accuracy layers on Dispatchers.Default; raw data is untouched. */
    private suspend fun ensureEnhanced(
        match: MatchRecord,
        pitch: PitchConfig,
        settings: UserSettings,
        enh: EnhancementSettings,
        sessionsVersion: Int,
    ) {
        val pts = points ?: return
        val s = _state.value
        val key = listOf(
            MatchStatsCalculator.Config.from(settings), enh, pitch, sessionsVersion,
            s.selectedReferenceId, s.referenceDisabled,
        )
        if (key == enhancedKey) return
        enhancedKey = key
        try {
            val isSimulatedMatch = match.source == MatchSource.SIMULATION
            val candidates = referenceRepository.candidatesFor(match.startTime, match.endTime, pitch.id, isSimulatedMatch)

            var chosenCandidate: ReferenceRepository.Candidate? = null
            var reference: AccuracyEnhancer.Reference? = null

            when {
                s.referenceDisabled -> {
                    chosenCandidate = null
                    reference = null
                }
                s.selectedReferenceId != null -> {
                    chosenCandidate = candidates.firstOrNull { it.meta.id == s.selectedReferenceId }
                    reference = referenceRepository.load(s.selectedReferenceId, includeRaw = enh.tierB)
                }
                else -> {
                    var firstCand: ReferenceRepository.Candidate? = null
                    var firstRef: AccuracyEnhancer.Reference? = null
                    val frame = PitchFrame(pitch)
                    val maxDist = hypot(frame.halfLength, frame.halfWidth) + 150
                    for (cand in candidates) {
                        val loaded = referenceRepository.load(cand.meta.id, includeRaw = enh.tierB) ?: continue
                        if (firstCand == null) {
                            firstCand = cand
                            firstRef = loaded
                        }
                        val kp = loaded.meta.knownPoint
                        val knownEn = if (loaded.meta.placement == RefPlacement.KNOWN_POINT && kp != null) {
                            frame.normalizedToEn(kp.nx, kp.ny)
                        } else null
                        val st = ReferenceStation.build(
                            loaded.meta, loaded.fixes, frame, knownEn, enh.lowPassPeriodSec.toDouble(),
                        )
                        if (st != null &&
                            st.distanceToPitchCenter <= maxDist &&
                            st.rawWander95 <= AccuracyEnhancer.MAX_STATIC_WANDER_M &&
                            cand.overlap >= 0.05
                        ) {
                            chosenCandidate = cand
                            reference = loaded
                            break
                        }
                    }
                    if (chosenCandidate == null) {
                        chosenCandidate = firstCand
                        reference = firstRef
                    }
                }
            }

            val calc = MatchStatsCalculator(MatchStatsCalculator.Config.from(settings))
            val out = withContext(Dispatchers.Default) { AccuracyEnhancer(enh, calc).run(pts, pitch, reference) }
            enhancedAnalyses = withContext(Dispatchers.Default) {
                val clean = calc.keepOnPitch(out.clean, pitch)
                MatchSegment.entries.associateWith { calc.analyzeFromClean(pts, clean, it.phase) }
            }
            _state.update {
                it.copy(
                    report = out.report,
                    enhancementError = null,
                    enhancedFullStats = enhancedAnalyses!!.getValue(MatchSegment.FULL).stats,
                    referenceOverlap = chosenCandidate?.overlap,
                    availableReferences = candidates,
                )
            }
        } catch (e: Exception) {
            enhancedAnalyses = null
            _state.update { it.copy(report = null, enhancementError = "精度增强失败：${e.message ?: e.javaClass.simpleName}", enhancedFullStats = null) }
        }
    }

    fun selectReference(sessionId: String?) {
        _state.update { it.copy(selectedReferenceId = sessionId, referenceDisabled = false, report = null) }
        recomputeEnhanced()
    }

    fun disableReference() {
        _state.update { it.copy(selectedReferenceId = null, referenceDisabled = true, report = null) }
        recomputeEnhanced()
    }

    private fun recomputeEnhanced() {
        val s = _state.value
        val match = s.match ?: return
        val pitch = s.pitch ?: return
        val enh = lastEnhancement ?: return
        enhancedKey = null
        viewModelScope.launch {
            ensureEnhanced(match, pitch, s.settings, enh, lastSessionsVersion)
            rerender()
        }
    }

    fun selectSegment(segment: MatchSegment) {
        _state.update { it.copy(segment = segment) }
        rerender()
    }

    fun saveAttackSections(sections: List<AttackSection>) {
        if (_state.value.savingAttackSections) return
        _state.update { it.copy(savingAttackSections = true) }
        viewModelScope.launch {
            try {
                check(matchRepository.updateAttackSections(matchId, sections))
                _state.update {
                    it.copy(attackSections = sections, segment = MatchSegment.FULL, layer = PitchLayer.HEATMAP)
                }
                rerender()
                _events.send(DetailEvent.Toast(if (sections.isEmpty()) "已恢复原换边设置" else "已按每节进攻方向合并热区"))
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _events.send(DetailEvent.Toast("保存进攻方向失败，请重试"))
            } finally {
                _state.update { it.copy(savingAttackSections = false) }
            }
        }
    }

    fun selectLayer(layer: PitchLayer) {
        _state.update { it.copy(layer = layer) }
    }

    fun assignPitch(pitchId: String, ownHalfOnRight: Boolean) {
        if (_state.value.assigningPitch) return
        _state.update { it.copy(assigningPitch = true) }
        viewModelScope.launch {
            try {
                matchRepository.assignPitch(matchId, pitchId, ownHalfOnRight, settingsRepository.current())
                _events.send(DetailEvent.Toast("球场已确认"))
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _events.send(DetailEvent.Toast(error.message ?: "定场失败，请重试"))
            } finally {
                _state.update { it.copy(assigningPitch = false) }
            }
        }
    }

    fun selectMode(mode: TrackMode) {
        _state.update { it.copy(mode = mode) }
        rerender()
    }

    /** Re-projects the selected segment and regenerates the heatmap on Dispatchers.Default. */
    private fun rerender() {
        val s = _state.value
        val pitch = s.pitch ?: run {
            _state.update { it.copy(
                loading = false,
                rendering = false,
                error = if (s.match?.pitchId == null) null else "该比赛关联的球场不存在，请在「球场」页重新标定",
                stats = rawAnalyses[MatchSegment.FULL]?.stats ?: s.stats,
                heatmap = null,
                projected = emptyList(),
                sprintPaths = emptyList(),
            ) }
            return
        }
        val source = if (s.mode == TrackMode.ENHANCED) enhancedAnalyses ?: rawAnalyses else rawAnalyses
        val analysis = source[s.segment] ?: return
        val full = source[MatchSegment.FULL] ?: return
        renderJob?.cancel()
        renderJob = viewModelScope.launch {
            _state.update { it.copy(rendering = true) }
            val (projected, sprintPaths) = withContext(Dispatchers.Default) {
                val proj = PitchProjector(pitch).project(analysis.clean, s.swapSecondHalf, s.invertAttackDirection, s.attackSections)
                val byIndex = proj.associateBy { it.cleanIndex }
                val sprints = analysis.sprints.map { run -> (run.startIndex..run.endIndex).mapNotNull { byIndex[it] } }
                    .filter { it.isNotEmpty() }
                proj to sprints
            }
            val bmp = HeatmapGenerator.generate(projected, s.settings.heatmapSigma)
            _state.update {
                it.copy(
                    loading = false,
                    error = null,
                    rendering = false,
                    heatmap = bmp,
                    projected = projected,
                    sprintPaths = sprintPaths,
                    stats = analysis.stats,
                    fullStats = full.stats,
                )
            }
        }
    }

    fun exportReport() {
        val s = _state.value
        val match = s.match ?: return
        val pitch = s.pitch ?: return
        if (s.exporting || s.rendering || s.heatmap == null) return
        viewModelScope.launch {
            _state.update { it.copy(exporting = true) }
            try {
                val modeLabel = if (s.mode == TrackMode.ENHANCED && enhancedAnalyses != null) "增强轨迹" else "原始轨迹"
                val bmp = ReportExporter.render(
                    ReportExporter.Input(
                        match = match,
                        pitch = pitch,
                        stats = s.stats.copy(segments = s.fullStats.segments),
                        segmentLabel = "${s.segment.label} · $modeLabel",
                        swapEnabled = s.directionsAligned,
                        heatmap = s.heatmap,
                        sprintThresholdKmh = s.settings.sprintSpeedMs * 3.6f,
                        projected = s.projected,
                    ),
                )
                ReportExporter.saveToGallery(appContext, bmp, "PitchPulse_${Formatters.fileStamp(match.startTime)}")
                _events.send(DetailEvent.Toast("战报已保存到相册 Pictures/PitchPulse"))
            } catch (e: Exception) {
                _events.send(DetailEvent.Toast("导出失败：${e.message ?: e.javaClass.simpleName}"))
            } finally {
                _state.update { it.copy(exporting = false) }
            }
        }
    }

    fun deleteMatch() {
        viewModelScope.launch {
            matchRepository.delete(matchId)
            _events.send(DetailEvent.Closed)
        }
    }
}
