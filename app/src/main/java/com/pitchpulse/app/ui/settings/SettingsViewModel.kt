package com.pitchpulse.app.ui.settings

import androidx.health.connect.client.records.ExerciseRoute
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pitchpulse.app.data.model.EnhancementSettings
import com.pitchpulse.app.data.model.HrCalibrationSource
import com.pitchpulse.app.data.model.ThemeMode
import com.pitchpulse.app.data.model.UserSettings
import com.pitchpulse.app.data.repository.MatchRepository
import com.pitchpulse.app.data.repository.WatchConnectionState
import com.pitchpulse.app.data.repository.WatchHealthSnapshot
import com.pitchpulse.app.data.repository.WatchSyncRepository
import com.pitchpulse.app.data.repository.WearBridge
import com.pitchpulse.app.data.settings.SettingsRepository
import com.pitchpulse.protocol.WearHeartResponse
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class WatchHeartCheck(val response: WearHeartResponse, val receivedAt: Long)

class SettingsViewModel(
    private val settingsRepository: SettingsRepository,
    private val matchRepository: MatchRepository,
    private val watchSync: WatchSyncRepository,
    private val wearBridge: WearBridge,
) : ViewModel() {

    val settings: StateFlow<UserSettings?> = settingsRepository.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val watchState: StateFlow<WatchConnectionState> = watchSync.connectionState
    val healthSnapshot: StateFlow<WatchHealthSnapshot> = watchSync.healthSnapshot
    val requiredHealthPermissions: Set<String> = watchSync.requiredHealthPermissions
    val watchLive = wearBridge.live
    val wearSyncEnabled = wearBridge.syncEnabled
    private val _heartCheck = MutableStateFlow<WatchHeartCheck?>(null)
    val heartCheck = _heartCheck.asStateFlow()
    private val _measuringHeart = MutableStateFlow(false)
    val measuringHeart = _measuringHeart.asStateFlow()

    private val _syncingWatch = MutableStateFlow(false)
    val syncingWatch: StateFlow<Boolean> = _syncingWatch.asStateFlow()

    fun refreshWatch() {
        viewModelScope.launch { watchSync.refreshConnection() }
    }

    fun measureWatchHeart() {
        if (_measuringHeart.value || !wearSyncEnabled.value) return
        _measuringHeart.value = true
        _heartCheck.value = null
        refreshWatch()
        viewModelScope.launch {
            try {
                _heartCheck.value = WatchHeartCheck(wearBridge.requestHeartRate(), System.currentTimeMillis())
            } finally {
                _measuringHeart.value = false
            }
        }
    }

    fun setWearSyncEnabled(enabled: Boolean) {
        viewModelScope.launch {
            try {
                wearBridge.setSyncEnabled(enabled)
                if (!enabled) _heartCheck.value = null
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _messages.send("未能保存手表同步设置，请重试")
            }
        }
    }

    fun syncWatchHealth() {
        if (_syncingWatch.value) return
        viewModelScope.launch {
            _syncingWatch.value = true
            try {
                val msg = watchSync.syncWatchHealthData()
                _messages.send(msg)
            } catch (e: Exception) {
                _messages.send("同步失败：${e.message}")
            } finally {
                _syncingWatch.value = false
            }
        }
    }

    fun handleRouteConsentResult(sessionId: String, route: ExerciseRoute?) {
        if (_syncingWatch.value) return
        viewModelScope.launch {
            _syncingWatch.value = true
            try {
                val msg = watchSync.importConsentedRoute(sessionId, route)
                _messages.send(msg)
            } catch (e: Exception) {
                _messages.send("导入授权轨迹失败：${e.message ?: e.javaClass.simpleName}")
            } finally {
                _syncingWatch.value = false
            }
        }
    }

    val enhancement: StateFlow<EnhancementSettings?> = settingsRepository.enhancement
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun updateEnhancement(transform: (EnhancementSettings) -> EnhancementSettings) {
        val current = enhancement.value ?: return
        viewModelScope.launch { settingsRepository.updateEnhancement(transform(current)) }
    }

    fun resetEnhancement() {
        viewModelScope.launch { settingsRepository.updateEnhancement(EnhancementSettings()) }
    }

    private val _recompute = MutableStateFlow<Pair<Int, Int>?>(null)
    /** (done, total) while recomputing, null otherwise. */
    val recompute: StateFlow<Pair<Int, Int>?> = _recompute.asStateFlow()

    private val _messages = Channel<String>(Channel.BUFFERED)
    val messages = _messages.receiveAsFlow()

    fun update(transform: (UserSettings) -> UserSettings) {
        val current = settings.value ?: return
        val next = transform(current).let {
            it.copy(restingHr = it.restingHr.coerceAtMost(it.maxHr - 20))
        }
        viewModelScope.launch { settingsRepository.update(next) }
    }

    fun reset() {
        val keepTheme = settings.value?.themeMode ?: ThemeMode.SYSTEM
        viewModelScope.launch {
            settingsRepository.update(
                UserSettings(themeMode = keepTheme, onboardingCompleted = true),
            )
        }
    }

    fun calibrateFromHistory() {
        viewModelScope.launch {
            try {
                val s = settingsRepository.current()
                val base = if (s.maxHrSource == HrCalibrationSource.MANUAL) {
                    s.copy(
                        maxHr = UserSettings.autoMaxHrForAge(s.age),
                        maxHrSource = HrCalibrationSource.ESTIMATED,
                    )
                } else {
                    s
                }
                val updated = matchRepository.calibrateMaxHrFromStoredMatches(base)
                if (updated != null) {
                    settingsRepository.update(updated)
                    _messages.send("已按历史比赛实测峰值校准最大心率至 ${updated.maxHr} bpm")
                } else {
                    _messages.send("暂无高于当前上限的真实比赛峰值心率")
                }
            } catch (e: Exception) {
                _messages.send("校准失败：${e.message}")
            }
        }
    }

    fun recomputeAll() {
        if (_recompute.value != null) return
        viewModelScope.launch {
            _recompute.value = 0 to 0
            try {
                val s = settingsRepository.current()
                val n = matchRepository.recomputeAll(s) { done, total -> _recompute.value = done to total }
                _messages.send("已按当前参数重算 $n 场比赛")
            } catch (e: Exception) {
                _messages.send("重算失败：${e.message}")
            } finally {
                _recompute.value = null
            }
        }
    }
}
