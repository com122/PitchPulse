package com.pitchpulse.app.ui.pitches

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pitchpulse.app.data.model.PitchConfig
import com.pitchpulse.app.data.repository.PitchRepository
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class PitchItem(val pitch: PitchConfig, val matchCount: Int)

class PitchesViewModel(private val pitchRepository: PitchRepository) : ViewModel() {

    val pitches: StateFlow<List<PitchItem>?> = combine(
        pitchRepository.observePitches(),
        pitchRepository.observeMatchCounts(),
    ) { pitches, counts -> pitches.map { PitchItem(it, counts[it.id] ?: 0) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _messages = Channel<String>(Channel.BUFFERED)
    val messages = _messages.receiveAsFlow()

    fun delete(item: PitchItem) {
        viewModelScope.launch {
            try {
                val count = pitchRepository.delete(item.pitch.id)
                _messages.send(when {
                    count == null -> "请先结束该球场正在计时的比赛"
                    count > 0 -> "已删除「${item.pitch.name}」及 $count 场比赛"
                    else -> "已删除「${item.pitch.name}」"
                })
            } catch (e: Exception) {
                _messages.send("删除失败：${e.message}")
            }
        }
    }
}
