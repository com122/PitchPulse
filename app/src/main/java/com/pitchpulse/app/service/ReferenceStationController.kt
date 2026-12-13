package com.pitchpulse.app.service

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.pitchpulse.app.data.local.LiveSessionEntity
import com.pitchpulse.app.data.model.AttackSection
import com.pitchpulse.app.data.model.KnownPoint
import com.pitchpulse.app.data.model.decodedAttackSections
import com.pitchpulse.app.data.model.encodedAttackSections
import com.pitchpulse.app.data.model.resumeAttackSection
import com.pitchpulse.app.data.model.PlayerPosition
import com.pitchpulse.app.data.model.RefPlacement
import com.pitchpulse.app.data.model.ReferenceFix
import com.pitchpulse.app.data.repository.LiveSessionRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

enum class ReferenceSaveState { IDLE, SAVING, SAVED, FAILED }

/** Live state of the reference-station recorder, shared between the service and the UI. */
data class RecorderState(
    val recording: Boolean = false,
    val paused: Boolean = false,
    val sessionId: String? = null,
    val pitchName: String = "",
    val placement: RefPlacement = RefPlacement.UNKNOWN_POINT,
    val knownPoint: KnownPoint? = null,
    val startedAt: Long = 0,
    val accumulatedMs: Long = 0L,
    val lastResumedAt: Long = 0L,
    val fixCount: Int = 0,
    val lastFix: ReferenceFix? = null,
    val satsUsed: Int = 0,
    val satsVisible: Int = 0,
    val meanCn0: Float = 0f,
    /** null = not determined yet. */
    val measurementsSupported: Boolean? = null,
    val navMessagesSupported: Boolean? = null,
    val rawEpochs: Int = 0,
    val navMessages: Int = 0,
    val protocol: Boolean = false,
    val routeStart: Long? = null,
    val routeEnd: Long? = null,
    val writeErrors: Int = 0,
    val error: String? = null,
    val saveState: ReferenceSaveState = ReferenceSaveState.IDLE,
    val lastSavedSessionId: String? = null,
) {
    fun elapsedMs(now: Long): Long =
        if (!recording) 0L
        else accumulatedMs + if (paused || lastResumedAt <= 0L) 0L else (now - lastResumedAt).coerceAtLeast(0L)
}

/** Shared live match preparation/timer state persisted to Room across restarts. */
data class ActiveMatchState(
    val active: Boolean = false,
    val sessionId: String? = null,
    val pitchId: String? = null,
    val pitchName: String = "",
    val position: PlayerPosition? = null,
    val startedAt: Long = 0L,
    val paused: Boolean = false,
    val accumulatedMs: Long = 0L,
    val lastResumedAt: Long = 0L,
    val swappedSides: Boolean = false,
    val halfPhase: Int = 1,
    val attackSections: List<AttackSection> = emptyList(),
    val finishing: Boolean = false,
) {
    fun elapsedMs(now: Long): Long =
        if (!active) 0L
        else accumulatedMs + if (paused || lastResumedAt <= 0L) 0L else (now - lastResumedAt).coerceAtLeast(0L)
}

object ActiveMatchController {
    private val _state = MutableStateFlow(ActiveMatchState())
    val state: StateFlow<ActiveMatchState> = _state.asStateFlow()
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val messages = _messages.asSharedFlow()

    private var repo: LiveSessionRepository? = null
    private var appScope: CoroutineScope? = null
    private var pendingWrite: Job? = null
    private var restoring = false

    @Synchronized
    fun attachRepository(repository: LiveSessionRepository, scope: CoroutineScope) {
        repo = repository
        appScope = scope
        restoring = true
        enqueue {
            try {
                val existing = repository.getActive()
                if (existing != null) {
                    _state.value = ActiveMatchState(
                        active = true,
                        sessionId = existing.id,
                        pitchId = existing.pitchId,
                        pitchName = existing.pitchName,
                        position = runCatching { PlayerPosition.valueOf(existing.position) }.getOrNull(),
                        startedAt = existing.startedAt,
                        paused = existing.paused,
                        accumulatedMs = existing.accumulatedMs,
                        lastResumedAt = existing.lastResumedAt,
                        swappedSides = existing.swappedSides,
                        halfPhase = existing.halfPhase,
                        attackSections = existing.attackSectionsJson.decodedAttackSections(),
                    )
                }
            } finally {
                synchronized(this) { restoring = false }
            }
        }
    }

    /** Starts a new live match. Returns false (without overwriting) if a match is already active. */
    @Synchronized
    fun start(
        pitchId: String,
        pitchName: String,
        position: PlayerPosition,
        now: Long = System.currentTimeMillis(),
        ownHalfOnRight: Boolean? = null,
    ): Boolean {
        if (restoring) {
            _messages.tryEmit("正在恢复进行中的比赛，请稍后再开始")
            return false
        }
        if (_state.value.active) return false
        val sid = UUID.randomUUID().toString()
        val next = ActiveMatchState(
            active = true,
            sessionId = sid,
            pitchId = pitchId,
            pitchName = pitchName,
            position = position,
            startedAt = now,
            paused = false,
            accumulatedMs = 0L,
            lastResumedAt = now,
            swappedSides = false,
            halfPhase = 1,
            attackSections = ownHalfOnRight?.let { listOf(AttackSection(now, attackLeft = it)) }.orEmpty(),
        )
        _state.value = next
        persistActive(next)
        return true
    }

    @Synchronized
    fun pause(now: Long = System.currentTimeMillis()) {
        val current = _state.value
        if (!current.active || current.paused || current.finishing) return
        val next = current.copy(paused = true, accumulatedMs = current.elapsedMs(now))
        _state.value = next
        persistActive(next)
    }

    @Synchronized
    fun resume(
        enterSecondHalf: Boolean = false,
        swappedSides: Boolean? = null,
        now: Long = System.currentTimeMillis(),
    ) {
        val current = _state.value
        if (!current.active || !current.paused || current.finishing) return
        val next = current.copy(
            paused = false,
            lastResumedAt = now,
            halfPhase = if (enterSecondHalf) 2 else current.halfPhase,
            swappedSides = swappedSides ?: current.swappedSides,
            attackSections = current.attackSections.resumeAttackSection(
                now, switchedEnds = swappedSides != null && swappedSides != current.swappedSides,
            ),
        )
        _state.value = next
        persistActive(next)
    }

    @Synchronized
    fun finish(now: Long = System.currentTimeMillis(), watchDataArrived: Boolean = false) {
        val current = _state.value
        if (current.sessionId == null || current.finishing) return
        val finished = current.copy(paused = true, accumulatedMs = current.elapsedMs(now))
        _state.value = finished.copy(finishing = true)
        enqueue {
            try {
                save(finished, endedAt = now)
                _state.value = ActiveMatchState()
                _messages.tryEmit(if (watchDataArrived) "已收到手表数据，正在整理比赛" else "未收到手表数据。手机计时已保存")
            } catch (e: Exception) {
                _state.value = finished
                throw e
            }
        }
    }

    private fun persistActive(s: ActiveMatchState) = enqueue { save(s) }

    private fun enqueue(operation: suspend () -> Unit) {
        val previous = pendingWrite
        pendingWrite = appScope?.launch {
            previous?.join()
            try {
                operation()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _messages.tryEmit("保存比赛状态失败，请重试")
            }
        }
    }

    private suspend fun save(s: ActiveMatchState, endedAt: Long? = null) {
        val sid = s.sessionId ?: return
        val pid = s.pitchId ?: return
        val pos = s.position?.name ?: PlayerPosition.MIDFIELDER.name
        val r = repo ?: return
        r.save(
            LiveSessionEntity(
                id = sid,
                pitchId = pid,
                pitchName = s.pitchName,
                position = pos,
                startedAt = s.startedAt,
                endedAt = endedAt,
                accumulatedMs = s.accumulatedMs,
                lastResumedAt = s.lastResumedAt,
                paused = s.paused,
                halfPhase = s.halfPhase,
                swappedSides = s.swappedSides,
                status = if (endedAt == null) LiveSessionRepository.STATUS_ACTIVE else LiveSessionRepository.STATUS_PENDING_IMPORT,
                matchedMatchId = null,
                attackSectionsJson = s.attackSections.encodedAttackSections(),
            ),
        )
    }
}

object ReferenceStationController {
    private val _state = MutableStateFlow(RecorderState())
    val state: StateFlow<RecorderState> = _state.asStateFlow()

    /** Atomic (CAS) update: called from the GNSS thread and the main thread. */
    internal fun update(f: (RecorderState) -> RecorderState) {
        _state.update(f)
    }

    fun clearError() = _state.update { it.copy(error = null) }

    fun resetSaveState() = _state.update {
        it.copy(saveState = ReferenceSaveState.IDLE, lastSavedSessionId = null, error = null)
    }

    fun start(
        context: Context,
        pitchId: String,
        placement: RefPlacement,
        knownPoint: KnownPoint?,
        protocol: Boolean,
    ) {
        val intent = Intent(context, ReferenceStationService::class.java).apply {
            action = ReferenceStationService.ACTION_START
            putExtra(ReferenceStationService.EXTRA_PITCH_ID, pitchId)
            putExtra(ReferenceStationService.EXTRA_PLACEMENT, placement.name)
            putExtra(ReferenceStationService.EXTRA_KNOWN_POINT, knownPoint?.name)
            putExtra(ReferenceStationService.EXTRA_PROTOCOL, protocol)
        }
        ContextCompat.startForegroundService(context, intent)
    }

    fun pause(context: Context) = send(context, ReferenceStationService.ACTION_PAUSE)

    fun resume(context: Context) = send(context, ReferenceStationService.ACTION_RESUME)

    fun stop(context: Context) = send(context, ReferenceStationService.ACTION_STOP)

    /** Accuracy-test markers: "我出发了" / "我回来了". */
    fun markRouteStart(context: Context) = send(context, ReferenceStationService.ACTION_MARK_START)

    fun markRouteEnd(context: Context) = send(context, ReferenceStationService.ACTION_MARK_END)

    private fun send(context: Context, action: String) {
        if (!_state.value.recording) return
        context.startService(Intent(context, ReferenceStationService::class.java).setAction(action))
    }
}
