package com.pitchpulse.app.ui.detail

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.pitchpulse.app.domain.algorithm.PitchMarkings
import com.pitchpulse.app.domain.algorithm.ProjectedPoint
import com.pitchpulse.app.ui.components.GlassIconButton
import com.pitchpulse.app.ui.components.HairlineDivider
import com.pitchpulse.app.ui.components.HeatmapLegendBar
import com.pitchpulse.app.ui.components.HrZoneChart
import com.pitchpulse.app.ui.components.LiquidGlassSurface
import com.pitchpulse.app.ui.components.PitchCanvas
import com.pitchpulse.app.ui.components.PitchPulseLogo
import com.pitchpulse.app.ui.components.Tag
import com.pitchpulse.app.ui.theme.NumberStyle
import com.pitchpulse.app.ui.theme.PP
import com.pitchpulse.app.util.Formatters

/** Proportional time share in the 3 pitch zones bounded by penalty boxes: own box / midfield / opponent box. */
data class PitchThirdShares(val own: Float, val midfield: Float, val attack: Float, val valid: Boolean)

fun computePitchThirdShares(
    points: List<ProjectedPoint>,
    markings: PitchMarkings? = null,
): PitchThirdShares {
    if (points.isEmpty()) return PitchThirdShares(0f, 0f, 0f, valid = false)
    val depthRatio = if (markings != null && markings.length > 0f) {
        (markings.penaltyAreaDepth / markings.length).coerceIn(0.08f, 0.30f)
    } else {
        16.5f / 105f
    }
    val widthRatio = if (markings != null && markings.width > 0f) {
        (markings.penaltyAreaWidth / markings.width).coerceIn(0.30f, 0.85f)
    } else {
        40.32f / 68f
    }
    val yMin = 0.5f - widthRatio / 2f
    val yMax = 0.5f + widthRatio / 2f
    var w0 = 0f
    var w1 = 0f
    var w2 = 0f
    for (p in points) {
        if (p.nx !in 0f..1f || p.ny !in 0f..1f) continue
        val w = p.weight.coerceAtLeast(0.05f)
        val inBoxY = p.ny in yMin..yMax
        when {
            inBoxY && p.nx <= depthRatio -> w0 += w
            inBoxY && p.nx >= 1f - depthRatio -> w2 += w
            else -> w1 += w
        }
    }
    val total = w0 + w1 + w2
    if (total <= 0f) return PitchThirdShares(0f, 0f, 0f, valid = false)
    return PitchThirdShares(w0 / total, w1 / total, w2 / total, valid = true)
}

@Composable
fun ThreeZoneBar(
    points: List<ProjectedPoint>,
    modifier: Modifier = Modifier,
    markings: PitchMarkings? = null,
) {
    val shares = remember(points, markings) { computePitchThirdShares(points, markings) }
    Column(modifier) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("球场三区停留占比", style = MaterialTheme.typography.labelLarge, color = PP.TextSecondary)
            Text(
                if (shares.valid) "按大禁区矩形划分" else "数据不足",
                style = MaterialTheme.typography.labelSmall,
                color = PP.Muted,
            )
        }
        Spacer(Modifier.height(8.dp))
        if (!shares.valid) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(10.dp)
                    .clip(CircleShape)
                    .background(PP.CardHigh),
            )
            return
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(10.dp)
                .clip(CircleShape),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            if (shares.own > 0.01f) {
                Box(Modifier.weight(shares.own).height(10.dp).background(PP.Cyan))
            }
            if (shares.midfield > 0.01f) {
                Box(Modifier.weight(shares.midfield).height(10.dp).background(PP.Grass))
            }
            if (shares.attack > 0.01f) {
                Box(Modifier.weight(shares.attack).height(10.dp).background(PP.Orange))
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            ZoneShareLabel("己方禁区", shares.own, PP.Cyan)
            ZoneShareLabel("禁区外", shares.midfield, PP.Grass)
            ZoneShareLabel("对方禁区", shares.attack, PP.Orange)
        }
    }
}

@Composable
private fun ZoneShareLabel(name: String, share: Float, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(5.dp))
        Text(
            "$name ${Formatters.percent(share)}",
            style = NumberStyle.Small.copy(fontSize = 11.sp),
            color = PP.TextSecondary,
        )
    }
}

/**
 * Full-screen Apple Fitness dark poster preview reflecting the exact flow:
 * 核心数据 → 球场热区与三区占比 → 心率 → 跑动分布与速度曲线.
 */
@Composable
fun ReportPreviewDialog(
    state: MatchDetailUiState,
    heatmap: ImageBitmap?,
    markings: PitchMarkings,
    onDismiss: () -> Unit,
    onExport: () -> Unit,
) {
    val match = state.match ?: return
    val pitch = state.pitch ?: return
    val s = state.stats
    val readyToExport = state.heatmap != null && !state.rendering && !state.exporting

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(PP.Background),
        ) {
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(start = 16.dp, end = 16.dp, top = 70.dp, bottom = 100.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                // Poster frame header
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = PP.Card,
                    border = BorderStroke(0.5.dp, PP.Hairline),
                ) {
                    Column(Modifier.padding(20.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            PitchPulseLogo(size = 28.dp)
                            Text("PITCHPULSE · 赛后战报", style = MaterialTheme.typography.labelMedium, color = PP.Grass, fontWeight = FontWeight.Bold)
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(pitch.name, style = MaterialTheme.typography.headlineLarge.copy(fontSize = 26.sp), color = PP.Text)
                        Spacer(Modifier.height(4.dp))
                        Text(Formatters.dateTime(match.startTime), style = MaterialTheme.typography.bodySmall, color = PP.Muted)
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Tag("${pitch.pitchType}人制", PP.Grass)
                            match.position?.let { Tag(it.label, PP.Sky) }
                            Tag(state.segment.label, PP.Muted)
                            if (state.directionsAligned) Tag("换边已对齐", PP.Grass)
                        }
                        Spacer(Modifier.height(18.dp))
                        HairlineDivider()
                        Spacer(Modifier.height(16.dp))

                        // 1. 核心数据
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            PosterMetric("有效时长", Formatters.duration(s.effectiveDurationMs), "", PP.Text, Modifier.weight(1f))
                            PosterMetric("总里程", Formatters.km(s.totalDistanceMeters), "km", PP.Grass, Modifier.weight(1f))
                            PosterMetric("消耗热量", "${s.caloriesKcal}", "kcal", PP.Orange, Modifier.weight(1f))
                        }
                        Spacer(Modifier.height(12.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            PosterMetric("均/最高心率", if (s.avgHr > 0) "${s.avgHr}/${s.maxHr}" else "无数据", if (s.avgHr > 0) "bpm" else "", PP.Heart, Modifier.weight(1f))
                            PosterMetric("血氧 SpO2", if (s.avgSpo2 > 0) "${s.avgSpo2}" else "--", if (s.avgSpo2 > 0) "%" else "静息测", PP.Cyan, Modifier.weight(1f))
                            PosterMetric("最高时速", Formatters.oneDecimal(s.maxSpeedKmh), "km/h", PP.Sky, Modifier.weight(1f))
                        }
                        Spacer(Modifier.height(12.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            PosterMetric("冲刺次数", "${s.sprintCount}", "次", PP.Orange, Modifier.weight(1f))
                            PosterMetric("高强度跑", Formatters.meters(s.highIntensityDistanceMeters), "m", PP.Grass, Modifier.weight(1f))
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }

                // 2. 球场热区与三区占比
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = PP.Card,
                    border = BorderStroke(0.5.dp, PP.Hairline),
                ) {
                    Column(Modifier.padding(18.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("球场热区与三区占比", style = MaterialTheme.typography.titleMedium, color = PP.Text)
                            Text("进攻方向 ${state.attackArrow}", style = MaterialTheme.typography.labelSmall, color = PP.Grass)
                        }
                        Spacer(Modifier.height(12.dp))
                        PitchCanvas(markings = markings, heatmap = heatmap)
                        Spacer(Modifier.height(8.dp))
                        HeatmapLegendBar(showLabels = true)
                        Spacer(Modifier.height(14.dp))
                        ThreeZoneBar(points = state.projected, markings = markings)
                    }
                }

                // 3. 心率
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = PP.Card,
                    border = BorderStroke(0.5.dp, PP.Hairline),
                ) {
                    Column(Modifier.padding(18.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("心率区间", style = MaterialTheme.typography.titleMedium, color = PP.Text)
                            Text(
                                if (s.avgHr > 0) "均 ${s.avgHr} · 峰 ${s.maxHr} bpm" else "无数据",
                                style = NumberStyle.Small,
                                color = PP.Heart,
                            )
                        }
                        Spacer(Modifier.height(12.dp))
                        if (s.hrZones.totalMs == 0L) {
                            Text("该时段没有心率数据", style = MaterialTheme.typography.bodySmall, color = PP.Muted)
                        } else {
                            HrZoneChart(
                                zones = s.hrZones,
                                maxHr = state.settings.maxHr,
                                restingHr = state.settings.restingHr,
                                useKarvonenHrr = state.settings.useKarvonenHrr,
                            )
                        }
                    }
                }

                // 4. 跑动分布和速度曲线
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = PP.Card,
                    border = BorderStroke(0.5.dp, PP.Hairline),
                ) {
                    Column(Modifier.padding(18.dp)) {
                        Text("跑动强度分布与每 5 分钟分段", style = MaterialTheme.typography.titleMedium, color = PP.Text)
                        Spacer(Modifier.height(12.dp))
                        SpeedIntensityBreakdown(state.projected, state.settings.sprintSpeedMs)
                        Spacer(Modifier.height(16.dp))
                        HairlineDivider()
                        Spacer(Modifier.height(14.dp))
                        Text(
                            if (state.segment == MatchSegment.FULL) "分段跑动与均值速度曲线" else "全场分段跑动与均值速度曲线",
                            style = MaterialTheme.typography.labelLarge,
                            color = PP.Sky,
                        )
                        Spacer(Modifier.height(8.dp))
                        SpeedSegmentCurve(state.fullStats.segments)
                    }
                }
            }

            // Floating top bar
            Row(
                Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GlassIconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, "关闭预览", tint = PP.Text)
                }
                LiquidGlassSurface(shape = CircleShape) {
                    Text(
                        "战报预览",
                        style = MaterialTheme.typography.labelLarge,
                        color = PP.Text,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    )
                }
                Spacer(Modifier.size(42.dp))
            }

            // Bottom floating export bar
            LiquidGlassSurface(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 14.dp)
                    .fillMaxWidth(),
                shape = RoundedCornerShape(22.dp),
            ) {
                Row(
                    Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("保存 1080px 战报长图", style = MaterialTheme.typography.titleSmall, color = PP.Text)
                        Text("存入相册 Pictures/PitchPulse", style = MaterialTheme.typography.labelSmall, color = PP.Muted)
                    }
                    Button(
                        onClick = onExport,
                        enabled = readyToExport,
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = PP.Grass,
                            contentColor = PP.OnGrass,
                            disabledContainerColor = PP.CardHigh,
                            disabledContentColor = PP.Muted,
                        ),
                    ) {
                        if (state.exporting) {
                            CircularProgressIndicator(Modifier.size(16.dp), color = PP.Background, strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Rounded.IosShare, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("保存到相册", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PosterMetric(label: String, value: String, unit: String, accent: Color, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = PP.Muted)
        Spacer(Modifier.height(3.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, style = NumberStyle.Large.copy(fontSize = 20.sp), color = accent, maxLines = 1)
            if (unit.isNotEmpty()) {
                Text(" $unit", style = NumberStyle.Small.copy(fontSize = 10.sp), color = PP.Muted, modifier = Modifier.padding(bottom = 2.dp))
            }
        }
    }
}

@Composable
private fun SpeedIntensityBreakdown(points: List<ProjectedPoint>, sprintSpeedMs: Float) {
    if (points.isEmpty()) {
        Text("速度分布：无数据", style = MaterialTheme.typography.bodySmall, color = PP.Muted)
        return
    }
    var low = 0f
    var mid = 0f
    var sprint = 0f
    for (p in points) {
        val w = p.weight.coerceAtLeast(0.05f)
        when {
            p.speedMs >= sprintSpeedMs -> sprint += w
            p.speedMs >= 4.0f -> mid += w
            else -> low += w
        }
    }
    val total = (low + mid + sprint).coerceAtLeast(1f)
    val pLow = low / total
    val pMid = mid / total
    val pSprint = sprint / total

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(10.dp)
                .clip(CircleShape),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            if (pLow > 0.01f) Box(Modifier.weight(pLow).height(10.dp).background(PP.Sky))
            if (pMid > 0.01f) Box(Modifier.weight(pMid).height(10.dp).background(PP.Amber))
            if (pSprint > 0.01f) Box(Modifier.weight(pSprint).height(10.dp).background(PP.Heart))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            ZoneShareLabel("慢跑/走动", pLow, PP.Sky)
            ZoneShareLabel("中高速跑", pMid, PP.Amber)
            ZoneShareLabel("冲刺", pSprint, PP.Heart)
        }
    }
}

@Composable
private fun SpeedSegmentCurve(segments: List<com.pitchpulse.app.data.model.SegmentDistance>) {
    if (segments.isEmpty()) {
        Text("分段速度：无数据", style = MaterialTheme.typography.bodySmall, color = PP.Muted)
        return
    }
    val measurer = rememberTextMeasurer()
    val labelStyle = TextStyle(color = PP.Muted, fontSize = 10.sp, fontFamily = FontFamily.SansSerif, fontFeatureSettings = "tnum")
    // Average speed per 5-min block in km/h (using actual segment duration when recorded).
    val speeds = remember(segments) {
        segments.map { seg ->
            val durSec = if (seg.durationMs > 0L) seg.durationMs / 1000f else 300f
            if (durSec < 1f) 0f else (seg.distanceMeters / durSec) * 3.6f
        }
    }
    val maxSpd = remember(speeds) { (speeds.maxOrNull() ?: 6f).coerceAtLeast(6f) * 1.15f }

    Canvas(Modifier.fillMaxWidth().height(120.dp)) {
        val leftPad = 38f
        val bottomPad = 24f
        val w = size.width - leftPad
        val h = size.height - bottomPad
        for (k in 0..2) {
            val y = h - h * k / 2f
            drawLine(PP.Hairline, Offset(leftPad, y), Offset(size.width, y), 1f)
            val txt = measurer.measure("${(maxSpd * k / 2f).toInt()}", labelStyle)
            drawText(txt, topLeft = Offset(leftPad - txt.size.width - 6f, y - txt.size.height / 2))
        }
        val slot = w / speeds.size
        val path = Path()
        val pts = ArrayList<Offset>(speeds.size)
        speeds.forEachIndexed { i, v ->
            val cx = leftPad + i * slot + slot / 2f
            val cy = h - (h * (v / maxSpd))
            val pt = Offset(cx, cy)
            pts += pt
            if (i == 0) path.moveTo(cx, cy) else path.lineTo(cx, cy)
            drawRoundRect(
                color = PP.Sky.copy(alpha = 0.25f),
                topLeft = Offset(cx - slot * 0.28f, cy),
                size = Size(slot * 0.56f, (h - cy).coerceAtLeast(2f)),
                cornerRadius = CornerRadius(4f, 4f),
            )
            if (i % 2 == 0) {
                val t = measurer.measure("${segments[i].startMinute}'", labelStyle)
                drawText(t, topLeft = Offset(cx - t.size.width / 2, h + 6f))
            }
        }
        drawPath(path, PP.Sky, style = Stroke(width = 3f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        pts.forEach { drawCircle(PP.Sky, 3.5f, it) }
    }
}
