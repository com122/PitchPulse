package com.pitchpulse.app.ui.matches

import android.graphics.Bitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pitchpulse.app.data.local.LiveSessionEntity
import com.pitchpulse.app.data.model.MatchRecord
import com.pitchpulse.app.data.model.PitchConfig
import com.pitchpulse.app.data.model.PlayerPosition
import com.pitchpulse.app.data.repository.ImportRepository
import com.pitchpulse.app.data.repository.ImportResult
import com.pitchpulse.app.data.repository.LiveSessionRepository
import com.pitchpulse.app.data.repository.WearBridge
import com.pitchpulse.app.data.repository.MatchRepository
import com.pitchpulse.app.data.repository.PitchRepository
import com.pitchpulse.app.data.repository.ThumbnailRepository
import com.pitchpulse.app.data.settings.SettingsRepository
import com.pitchpulse.app.util.Formatters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class SeasonOverview(
    val matchCount: Int = 0,
    val totalKm: Float = 0f,
    val avgHr: Int = 0,
    val topSpeedKmh: Float = 0f,
)

data class MatchesUiState(
    val loading: Boolean = true,
    val matches: List<MatchRecord> = emptyList(),
    val pendingMatches: List<LiveSessionEntity> = emptyList(),
    val pitches: List<PitchConfig> = emptyList(),
    val overview: SeasonOverview = SeasonOverview(),
    val busyMessage: String? = null,
)

sealed interface MatchesEvent {
    data class Message(val text: String) : MatchesEvent
    data class OpenMatch(val matchId: String) : MatchesEvent
}

class MatchesViewModel(
    private val matchRepository: MatchRepository,
    private val pitchRepository: PitchRepository,
    private val importRepository: ImportRepository,
    private val thumbnails: ThumbnailRepository,
    private val settingsRepository: SettingsRepository,
    private val liveSessionRepository: LiveSessionRepository,
    private val wearBridge: WearBridge,
) : ViewModel() {

    private val busy = MutableStateFlow<String?>(null)
    private val _events = Channel<MatchesEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    val thumbnailVersion: StateFlow<Int> = thumbnails.version
    val watchLive = wearBridge.live

    val state: StateFlow<MatchesUiState> = combine(
        matchRepository.observeMatches(),
        pitchRepository.observePitches(),
        liveSessionRepository.observePendingImport(),
        busy,
    ) { matches, pitches, pendingMatches, busyMsg ->
        MatchesUiState(
            loading = false,
            matches = matches,
            pendingMatches = pendingMatches,
            pitches = pitches,
            overview = overviewOf(matches),
            busyMessage = busyMsg,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MatchesUiState())

    private fun overviewOf(matches: List<MatchRecord>): SeasonOverview {
        val withHr = matches.filter { it.stats.avgHr > 0 }
        return SeasonOverview(
            matchCount = matches.size,
            totalKm = matches.sumOf { it.stats.totalDistanceMeters.toDouble() }.toFloat() / 1000f,
            avgHr = if (withHr.isEmpty()) 0 else withHr.sumOf { it.stats.avgHr } / withHr.size,
            topSpeedKmh = matches.maxOfOrNull { it.stats.maxSpeedKmh } ?: 0f,
        )
    }

    fun peekThumbnail(match: MatchRecord): Bitmap? =
        thumbnails.peek(match.id, match.swapSecondHalf, match.invertAttackDirection, match.attackSections)

    suspend fun thumbnail(match: MatchRecord, pitch: PitchConfig? = null): Bitmap? {
        val resolvedPitch = pitch ?: match.pitchId?.let { pitchRepository.getPitch(it) }
        return runCatching {
            thumbnails.get(
                matchId = match.id,
                pitch = resolvedPitch,
                settings = settingsRepository.current(),
                swapSecondHalf = match.swapSecondHalf,
                invertAttackDirection = match.invertAttackDirection,
                attackSections = match.attackSections,
            )
        }.getOrNull()
    }

    fun simulate(pitchId: String, position: PlayerPosition, kind: ImportRepository.SimulationKind) =
        runImport(if (kind == ImportRepository.SimulationKind.ACCURACY_TEST) "正在生成精度测试数据…" else "正在生成 90 分钟仿真比赛…") {
            importRepository.simulate(pitchId, position, kind)
        }

    fun publishPitch(pitch: PitchConfig, sessionId: String?) = wearBridge.publishPitch(pitch, sessionId)

    fun dismissPendingMatch(id: String) {
        viewModelScope.launch {
            try {
                liveSessionRepository.dismissPending(id)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _events.send(MatchesEvent.Message("暂时无法删除这条计时记录，请重试"))
            }
        }
    }

    private fun runImport(message: String, block: suspend () -> ImportResult) {
        if (busy.value != null) return
        viewModelScope.launch {
            busy.value = message
            try {
                val r = block()
                val extra = buildString {
                    r.pitch?.let { pitch ->
                        if (r.pitchAutoCreated) append("，已根据轨迹自动创建球场「${pitch.name}」")
                        else append("，匹配球场「${pitch.name}」")
                    }
                    if (r.calibratedMaxHr != null) append("，已按实测峰值自动校准最大心率至 ${r.calibratedMaxHr} bpm")
                    if (r.skippedLines > 0) append("，跳过 ${r.skippedLines} 行无效数据")
                }
                _events.send(MatchesEvent.Message("入库成功：${Formatters.km(r.stats.totalDistanceMeters)} km$extra"))
                _events.send(MatchesEvent.OpenMatch(r.matchId))
            } catch (e: Exception) {
                _events.send(MatchesEvent.Message("导入失败：${e.message ?: e.javaClass.simpleName}"))
            } finally {
                busy.value = null
            }
        }
    }
}
