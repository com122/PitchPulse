package com.pitchpulse.app.ui.detail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.pitchpulse.app.data.model.AttackSection
import com.pitchpulse.app.data.model.withinRecording
import com.pitchpulse.app.ui.theme.PP
import com.pitchpulse.app.util.Formatters
import kotlin.math.roundToLong

@Composable
internal fun AttackTimelineDialog(
    state: MatchDetailUiState,
    onApply: (List<AttackSection>) -> Unit,
    onDismiss: () -> Unit,
) {
    val match = state.match ?: return
    val start = match.startTime
    val end = match.endTime.coerceAtLeast(start)
    var sections by remember(match.id) {
        val saved = state.attackSections.withinRecording(start, end)
        mutableStateOf(
            if (saved.isNotEmpty()) saved
            else buildList {
                add(AttackSection(start, state.invertAttackDirection))
                state.secondHalfStartMs?.takeIf { it > start && it < end }?.let { second ->
                    add(AttackSection(second, state.invertAttackDirection != state.swapSecondHalf))
                }
            },
        )
    }
    var fraction by remember { mutableFloatStateOf(0.5f) }
    val offset = ((end - start) * fraction.toDouble() / 1000.0).roundToLong() * 1000
    val splitAt = start + offset
    val canSplit = splitAt >= start + 1000 && splitAt <= end - 1000 &&
        sections.none { kotlin.math.abs(it.startTimeMs - splitAt) < 1000 }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = PP.Card,
        title = { Text("分节进攻方向", color = PP.Text) },
        text = {
            Column(
                Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("按球场图为每节选实际进攻方向，合并时统一向右进攻。", color = PP.TextSecondary)
                if (end - start >= 2000) {
                    Text("分节位置  ${Formatters.duration(offset.coerceAtMost(end - start))}", color = PP.Text)
                    Slider(value = fraction, onValueChange = { fraction = it })
                    TextButton(
                        enabled = canSplit,
                        onClick = {
                            val previous = sections.last { it.startTimeMs < splitAt }
                            sections = (sections + AttackSection(splitAt, previous.attackLeft)).sortedBy { it.startTimeMs }
                        },
                    ) { Text("在此分节") }
                }
                sections.forEachIndexed { index, section ->
                    val sectionEnd = sections.getOrNull(index + 1)?.startTimeMs ?: end
                    val range = "${Formatters.duration(section.startTimeMs - start)}–${Formatters.duration(sectionEnd - start)}"
                    Text("第 ${index + 1} 节 · $range", style = MaterialTheme.typography.titleSmall, color = PP.Text)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        val setDirection: (Boolean) -> Unit = { left ->
                            sections = sections.mapIndexed { i, item -> if (i == index) item.copy(attackLeft = left) else item }
                        }
                        FilterChip(selected = section.attackLeft, onClick = { setDirection(true) }, label = { Text("← 左攻") })
                        FilterChip(selected = !section.attackLeft, onClick = { setDirection(false) }, label = { Text("右攻 →") })
                        if (index > 0) {
                            TextButton(onClick = { sections = sections.filterIndexed { i, _ -> i != index } }) { Text("合并上节") }
                        }
                    }
                }
                if (state.attackSections.isNotEmpty()) {
                    TextButton(onClick = { onApply(emptyList()) }) { Text("恢复原换边设置") }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onApply(sections) }) { Text("合并热区", color = PP.Grass) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
