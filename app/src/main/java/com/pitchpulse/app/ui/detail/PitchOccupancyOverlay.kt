package com.pitchpulse.app.ui.detail

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pitchpulse.app.domain.algorithm.PitchOccupancy
import com.pitchpulse.app.ui.theme.NumberStyle
import com.pitchpulse.app.ui.theme.PP
import com.pitchpulse.app.util.Formatters
import kotlin.math.sqrt

internal fun PitchOccupancy.gridDescription(): String = rows.joinToString(
    prefix = "场内停留比例。从图上方到下方，每行从左到右。",
    separator = "。 ",
) { row -> row.joinToString("，", transform = ::occupancyPercent) }

internal fun DrawScope.drawOccupancy(rect: Rect, occupancy: PitchOccupancy) {
    val cellWidth = rect.width / PitchOccupancy.COLUMNS
    val cellHeight = rect.height / PitchOccupancy.ROWS
    val maxShare = occupancy.rows.maxOf { it.max() }
    val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        textAlign = Paint.Align.CENTER
        textSize = minOf(12.sp.toPx(), cellWidth * 0.29f, cellHeight * 0.32f)
    }
    val emphasis = PP.Grass
    val size = Size(cellWidth, cellHeight)
    occupancy.rows.forEachIndexed { row, shares ->
        shares.forEachIndexed { column, share ->
            val left = rect.left + column * cellWidth
            val top = rect.top + row * cellHeight
            val alpha = 0.42f * sqrt(share / maxShare)
            drawRect(emphasis.copy(alpha = alpha), Offset(left, top), size)
            labelPaint.color = if (share > 0f) android.graphics.Color.WHITE else 0xBAFFFFFF.toInt()
            val baseline = top + (cellHeight - labelPaint.ascent() - labelPaint.descent()) / 2f
            drawIntoCanvas {
                it.nativeCanvas.drawText(occupancyPercent(share), left + cellWidth / 2f, baseline, labelPaint)
            }
        }
    }
    val line = Color.White.copy(alpha = 0.29f)
    val width = 0.6.dp.toPx()
    for (column in 1 until PitchOccupancy.COLUMNS) {
        val x = rect.left + column * cellWidth
        drawLine(line, Offset(x, rect.top), Offset(x, rect.bottom), width)
    }
    for (row in 1 until PitchOccupancy.ROWS) {
        val y = rect.top + row * cellHeight
        drawLine(line, Offset(rect.left, y), Offset(rect.right, y), width)
    }
}

@Composable
internal fun PitchOccupancySummary(occupancy: PitchOccupancy, attackingLeft: Boolean) {
    val thirds = if (attackingLeft) occupancy.thirds.asReversed() else occupancy.thirds
    val lanes = if (attackingLeft) occupancy.lanes.asReversed() else occupancy.lanes
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OccupancyRow(listOf("后场", "中场", "前场"), thirds)
        OccupancyRow(listOf("左路", "中路", "右路"), lanes)
    }
}

@Composable
private fun OccupancyRow(labels: List<String>, shares: List<Float>) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        labels.forEachIndexed { i, label ->
            Column(Modifier.weight(1f)) {
                Text(label, color = PP.Muted, style = MaterialTheme.typography.labelMedium)
                Text(occupancyPercent(shares[i]), color = PP.Text, style = NumberStyle.Medium)
            }
        }
    }
}

private fun occupancyPercent(share: Float): String =
    if (share > 0f && share < 0.01f) "<1%" else Formatters.percent(share)
