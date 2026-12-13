package com.pitchpulse.app.ui.detail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.pitchpulse.app.data.model.PitchConfig
import com.pitchpulse.app.ui.components.SectionCard
import com.pitchpulse.app.ui.components.StatTile
import com.pitchpulse.app.ui.matches.OwnHalfPicker
import com.pitchpulse.app.ui.theme.PP
import com.pitchpulse.app.util.Formatters

@Composable
internal fun PendingPitchContent(state: MatchDetailUiState, onChoosePitch: () -> Unit) {
    val stats = state.stats
    val switches = state.attackSections.zipWithNext().count { (first, next) -> first.attackLeft != next.attackLeft }
    LazyColumn(Modifier.fillMaxSize().navigationBarsPadding().padding(horizontal = 16.dp)) {
        item {
            SectionCard(title = "待定球场", subtitle = "选好球场后，就能查看热区和停留占比。") {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatTile("有效时长", Formatters.duration(stats.effectiveDurationMs), "", Modifier.weight(1f), PP.Grass)
                        StatTile("平均心率", stats.avgHr.takeIf { it > 0 }?.toString() ?: "—", "bpm", Modifier.weight(1f), PP.Heart)
                    }
                    Text("已记录 ${stats.rawPointCount} 个 GPS 点 · 换边 $switches 次",
                        style = MaterialTheme.typography.bodySmall, color = PP.Muted)
                    Button(
                        onClick = onChoosePitch,
                        enabled = !state.assigningPitch,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = PP.Grass, contentColor = PP.OnGrass),
                    ) {
                        Text(if (state.assigningPitch) "正在计算" else "赛后定球场")
                    }
                }
            }
        }
    }
}

@Composable
internal fun MatchPitchOptions(
    pitches: List<PitchConfig>,
    onSelect: (PitchConfig) -> Unit,
    onMarkOnMap: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = PP.Card,
        title = { Text("选择本场球场", color = PP.Text) },
        text = {
            if (pitches.isEmpty()) {
                Text("还没有已保存的球场。可以在地图上点四个角。", color = PP.Muted)
            } else {
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 280.dp)) {
                    items(pitches, key = { it.id }) { pitch ->
                        TextButton(onClick = { onSelect(pitch) }, modifier = Modifier.fillMaxWidth()) {
                            Text(pitch.name, color = PP.Text, modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onMarkOnMap) { Text("地图点四角", color = PP.Grass) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消", color = PP.Muted) } },
    )
}

@Composable
internal fun ConfirmMatchPitch(pitch: PitchConfig, onConfirm: (Boolean) -> Unit, onDismiss: () -> Unit) {
    var ownHalfOnRight by rememberSaveable(pitch.id) { mutableStateOf<Boolean?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = PP.Card,
        title = { Text(pitch.name, color = PP.Text) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("选择开局时的我方半场，之后各节会按已记录的换边时间对齐。",
                    style = MaterialTheme.typography.bodySmall, color = PP.Muted)
                OwnHalfPicker(pitch, ownHalfOnRight) { ownHalfOnRight = it }
            }
        },
        confirmButton = {
            TextButton(onClick = { ownHalfOnRight?.let(onConfirm) }, enabled = ownHalfOnRight != null) {
                Text("确认并生成", color = if (ownHalfOnRight != null) PP.Grass else PP.Muted)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消", color = PP.Muted) } },
    )
}
