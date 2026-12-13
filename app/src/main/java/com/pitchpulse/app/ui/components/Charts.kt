package com.pitchpulse.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pitchpulse.app.data.model.HrZoneDurations
import com.pitchpulse.app.data.model.SegmentDistance
import com.pitchpulse.app.data.model.UserSettings
import com.pitchpulse.app.ui.theme.NumberStyle
import com.pitchpulse.app.ui.theme.PP
import com.pitchpulse.app.util.Formatters
import kotlin.math.ceil

private val ZONE_LABELS = listOf("Z1", "Z2", "Z3", "Z4", "Z5")
private val ZONE_NAMES = listOf("恢复", "有氧", "节奏", "阈值", "极限")
private val ZONE_RANGES = listOf("50–60%", "60–70%", "70–80%", "80–90%", "90–100%")

/** Apple Fitness-styled horizontal bars for the 5 HR zones with minutes and percentage. */
@Composable
fun HrZoneChart(
    zones: HrZoneDurations,
    maxHr: Int,
    modifier: Modifier = Modifier,
    restingHr: Int = UserSettings.DEFAULT_RESTING_HR,
    useKarvonenHrr: Boolean = false,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        for (i in 4 downTo 0) {
            val share = zones.share(i)
            val zoneColor = PP.ZoneColors[i]
            val lowerBpm = UserSettings.zoneLowerBoundBpm(maxHr, restingHr, useKarvonenHrr, i)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.width(68.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(ZONE_LABELS[i], style = NumberStyle.Medium.copy(fontSize = 15.sp), color = zoneColor)
                        Text(ZONE_NAMES[i], style = NumberStyle.Small.copy(fontSize = 11.sp), color = PP.Muted)
                    }
                    Text(
                        "${lowerBpm}+ bpm",
                        style = NumberStyle.Small.copy(fontSize = 10.sp),
                        color = PP.Muted,
                    )
                }
                BoxWithConstraints(
                    modifier = Modifier.weight(1f).height(20.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    val pctText = Formatters.percent(share)
                    val barHeightDp = maxHeight
                    val fillWidthDp = if (share > 0f) (maxWidth * share).coerceAtLeast(barHeightDp) else 0.dp
                    Canvas(Modifier.fillMaxSize()) {
                        val r = CornerRadius(size.height / 2, size.height / 2)
                        drawRoundRect(PP.CardHigh, cornerRadius = r)
                        if (share > 0f) {
                            drawRoundRect(
                                zoneColor,
                                size = Size((size.width * share).coerceAtLeast(size.height), size.height),
                                cornerRadius = r,
                            )
                        }
                    }
                    val fitsInside = share > 0f && fillWidthDp >= 36.dp
                    if (fitsInside) {
                        val onBarColor = if (i == 1 || i == 2) Color(0xFF0A0D0B) else Color.White
                        Text(
                            pctText,
                            modifier = Modifier.width(fillWidthDp).padding(end = 7.dp),
                            textAlign = TextAlign.End,
                            style = NumberStyle.Small.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                            color = onBarColor,
                            maxLines = 1,
                            softWrap = false,
                        )
                    } else {
                        Text(
                            pctText,
                            modifier = Modifier.padding(start = if (share > 0f) fillWidthDp + 6.dp else 8.dp),
                            style = NumberStyle.Small.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                            color = PP.TextSecondary,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
                Column(Modifier.width(92.dp).padding(start = 10.dp), horizontalAlignment = Alignment.End) {
                    Text("${Formatters.minutes(zones.zonesMs[i])} 分钟", style = NumberStyle.Small, color = PP.Text)
                    Text(
                        ZONE_RANGES[i],
                        style = NumberStyle.Small.copy(fontSize = 10.sp),
                        color = PP.Muted,
                    )
                }
            }
        }
        if (zones.belowZ1Ms > 0) {
            val belowLabel = if (useKarvonenHrr) {
                "低于 Z1（<50% 储备心率 · <${UserSettings.zoneLowerBoundBpm(maxHr, restingHr, true, 0)} bpm）"
            } else {
                "低于 Z1（<50% 最大心率）"
            }
            Text(
                "$belowLabel：${Formatters.minutes(zones.belowZ1Ms)} 分钟 · ${Formatters.percent(zones.belowZ1Ms.toFloat() / zones.totalMs)}",
                style = NumberStyle.Small.copy(fontSize = 11.sp),
                color = PP.Muted,
            )
        }
    }
}

/**
 * Apple Fitness bar chart of distance per 5-minute block with a trend line.
 * First half in grass green, second half in Apple Blue; [highlightPhase] dims the other half.
 */
@Composable
fun SegmentDistanceChart(
    segments: List<SegmentDistance>,
    modifier: Modifier = Modifier,
    highlightPhase: Int? = null,
) {
    val measurer = rememberTextMeasurer()
    val labelStyle = TextStyle(
        color = PP.Muted,
        fontSize = 10.sp,
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontFeatureSettings = "tnum",
    )
    Column(modifier) {
        Canvas(Modifier.fillMaxWidth().height(196.dp).padding(top = 4.dp)) {
            if (segments.isEmpty()) return@Canvas
            val leftPad = 56f
            val bottomPad = 30f
            val chartW = size.width - leftPad
            val chartH = size.height - bottomPad
            val maxV = (segments.maxOf { it.distanceMeters }.coerceAtLeast(50f) / 100f).let { ceil(it) * 100f }

            // Subtle hairline grid + tabular distance labels
            for (k in 0..4) {
                val v = maxV * k / 4
                val y = chartH - chartH * k / 4
                drawLine(
                    PP.Hairline,
                    Offset(leftPad, y),
                    Offset(size.width, y),
                    1f,
                    pathEffect = if (k == 0) null else PathEffect.dashPathEffect(floatArrayOf(5f, 5f)),
                )
                val t = measurer.measure("${v.toInt()}m", labelStyle)
                drawText(t, topLeft = Offset(leftPad - t.size.width - 8f, y - t.size.height / 2))
            }

            val slot = chartW / segments.size
            val barW = (slot * 0.58f).coerceAtLeast(4f)
            segments.forEachIndexed { i, seg ->
                val h = chartH * seg.distanceMeters / maxV
                val left = leftPad + i * slot + (slot - barW) / 2
                val base = PP.Grass
                val dim = highlightPhase != null && highlightPhase != seg.phase
                drawRoundRect(
                    color = if (dim) base.copy(alpha = 0.22f) else base,
                    topLeft = Offset(left, chartH - h),
                    size = Size(barW, h),
                    cornerRadius = CornerRadius(6f, 6f),
                )
                val cx = left + barW / 2
                val step = if (segments.size > 12) 2 else 1
                if (i % step == 0) {
                    val t = measurer.measure("${seg.startMinute}'", labelStyle)
                    drawText(t, topLeft = Offset(cx - t.size.width / 2, chartH + 8f))
                }
            }
        }
    }
}
