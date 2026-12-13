package com.pitchpulse.app.ui.pitches

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Stadium
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pitchpulse.app.data.model.MatchRecord
import com.pitchpulse.app.domain.algorithm.PitchMarkings
import com.pitchpulse.app.domain.algorithm.PitchProjector
import com.pitchpulse.app.ui.components.AppleSectionHeader
import com.pitchpulse.app.ui.components.HairlineDivider
import com.pitchpulse.app.ui.components.PitchCompass
import com.pitchpulse.app.ui.components.StatTile
import com.pitchpulse.app.ui.components.Tag
import com.pitchpulse.app.ui.components.applePressBounce
import com.pitchpulse.app.ui.theme.NumberStyle
import com.pitchpulse.app.ui.theme.PP
import com.pitchpulse.app.util.Formatters
import java.util.Locale

private data class PitchAggregate(
    val matchCount: Int,
    val totalKm: Float,
    val avgKm: Float,
    val totalDurationMs: Long,
    val avgHr: Int,
    val topSpeedKmh: Float,
    val totalSprints: Int,
    val lastPlayedAt: Long?,
    val recentMatches: List<MatchRecord>,
)

@Composable
fun PitchesScreen(
    viewModel: PitchesViewModel,
    matches: List<MatchRecord> = emptyList(),
    onEdit: (String?) -> Unit,
    onOpenMatch: (String) -> Unit = {},
) {
    val items by viewModel.pitches.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var pendingDelete by remember { mutableStateOf<PitchItem?>(null) }
    var selectedDetail by remember { mutableStateOf<PitchItem?>(null) }

    LaunchedEffect(Unit) { viewModel.messages.collect { snackbar.showSnackbar(it) } }

    Scaffold(
        containerColor = PP.Background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = {
            SnackbarHost(
                snackbar,
                modifier = Modifier.navigationBarsPadding().padding(bottom = 84.dp),
            )
        },
    ) { padding ->
        val list = items
        Column(Modifier.fillMaxSize().padding(padding)) {
            AppleSectionHeader(
                title = "球场",
                subtitle = "经纬度坐标 · 场地累计战绩",
                trailing = {
                    Surface(
                        modifier = Modifier
                            .clip(CircleShape)
                            .applePressBounce(pressedScale = 0.93f) { onEdit(null) },
                        shape = CircleShape,
                        color = PP.Grass,
                    ) {
                        Row(
                            Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Rounded.Add, null, tint = PP.Background, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(
                                "新增",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = PP.Background,
                            )
                        }
                    }
                },
            )
            if (list == null) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = PP.Grass)
                }
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 112.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (list.isEmpty()) {
                        item {
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(22.dp))
                                    .applePressBounce(pressedScale = 0.98f) { onEdit(null) },
                                shape = RoundedCornerShape(22.dp),
                                color = PP.Card,
                                border = BorderStroke(0.5.dp, PP.Hairline),
                            ) {
                                Column(
                                    Modifier.fillMaxWidth().padding(vertical = 44.dp, horizontal = 24.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    Box(
                                        Modifier.size(56.dp).clip(CircleShape).background(PP.GrassDim),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(Icons.Rounded.Stadium, null, tint = PP.Grass, modifier = Modifier.size(28.dp))
                                    }
                                    Spacer(Modifier.height(14.dp))
                                    Text("还没有球场", style = MaterialTheme.typography.titleMedium)
                                    Spacer(Modifier.height(6.dp))
                                    Text(
                                        "支持卫星图准星、实地走四角打卡或绕边线走一圈标定",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = PP.Muted,
                                    )
                                }
                            }
                        }
                    }
                    itemsIndexed(list, key = { _, it -> it.pitch.id }) { _, item ->
                        val agg = remember(item, matches) { aggregatePitchStats(item, matches) }
                        PitchCard(
                            item = item,
                            agg = agg,
                            onOpenDetail = { selectedDetail = item },
                            onEdit = { onEdit(item.pitch.id) },
                            onDelete = { pendingDelete = item },
                        )
                    }
                }
            }
        }
    }

    selectedDetail?.let { item ->
        val agg = remember(item, matches) { aggregatePitchStats(item, matches) }
        PitchDetailDialog(
            item = item,
            agg = agg,
            onDismiss = { selectedDetail = null },
            onEdit = {
                selectedDetail = null
                onEdit(item.pitch.id)
            },
            onOpenMatch = { matchId ->
                selectedDetail = null
                onOpenMatch(matchId)
            },
        )
    }

    pendingDelete?.let { item ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            containerColor = PP.Card,
            shape = RoundedCornerShape(24.dp),
            title = { Text("删除「${item.pitch.name}」？", style = MaterialTheme.typography.titleLarge) },
            text = {
                Text(
                    if (item.matchCount > 0) "球场及关联的 ${item.matchCount} 场比赛将被删除。手表连接并同步后也会移除。"
                    else "球场和手表上属于该球场的记录会在同步后移除。删除后无法恢复。",
                    style = MaterialTheme.typography.bodySmall,
                    color = PP.Muted,
                )
            },
            confirmButton = {
                TextButton(onClick = { viewModel.delete(item); pendingDelete = null }) {
                    Text("删除", color = PP.Red, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text("取消", color = PP.Muted) } },
        )
    }
}

private fun aggregatePitchStats(item: PitchItem, matches: List<MatchRecord>): PitchAggregate {
    val scoped = matches.filter { it.pitchId == item.pitch.id }.sortedByDescending { it.startTime }
    val matchCount = scoped.size.coerceAtLeast(item.matchCount)
    val totalKm = scoped.sumOf { it.stats.totalDistanceMeters.toDouble() }.toFloat() / 1000f
    val withHr = scoped.filter { it.stats.avgHr > 0 }
    val totalDurMs = scoped.sumOf { m ->
        if (m.stats.effectiveDurationMs > 0L) m.stats.effectiveDurationMs else (m.endTime - m.startTime).coerceAtLeast(0L)
    }
    return PitchAggregate(
        matchCount = matchCount,
        totalKm = totalKm,
        avgKm = if (scoped.isEmpty()) 0f else totalKm / scoped.size,
        totalDurationMs = totalDurMs,
        avgHr = if (withHr.isEmpty()) 0 else withHr.sumOf { it.stats.avgHr } / withHr.size,
        topSpeedKmh = scoped.maxOfOrNull { it.stats.maxSpeedKmh } ?: 0f,
        totalSprints = scoped.sumOf { it.stats.sprintCount },
        lastPlayedAt = scoped.firstOrNull()?.startTime,
        recentMatches = scoped,
    )
}

@Composable
private fun PitchCard(
    item: PitchItem,
    agg: PitchAggregate,
    onOpenDetail: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val p = item.pitch
    val markings = remember(p) { PitchMarkings.forPitch(p.pitchType, p.lengthMeters, p.widthMeters) }
    val durText = remember(agg.totalDurationMs) { formatVenueDuration(agg.totalDurationMs) }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .applePressBounce(pressedScale = 0.985f, onClick = onOpenDetail),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = PP.Card),
        border = BorderStroke(0.5.dp, PP.Hairline),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PitchCompass(markings, p.bearingDegrees, Modifier.width(84.dp), showLabels = false)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        p.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = PP.Text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Tag("${p.pitchType}人制", PP.Grass)
                        Tag("${agg.matchCount} 场", PP.Sky)
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "${Formatters.oneDecimal(p.lengthMeters)} × ${Formatters.oneDecimal(p.widthMeters)} m · 朝向 ${Formatters.oneDecimal(p.bearingDegrees)}°",
                        style = NumberStyle.Small,
                        color = PP.TextSecondary,
                    )
                    Text(
                        String.format(Locale.US, "中心 %.6f, %.6f (WGS-84)", p.centerLat, p.centerLng),
                        style = NumberStyle.Small.copy(fontSize = 11.sp),
                        color = PP.Muted,
                    )
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    IconButton(onClick = onEdit) { Icon(Icons.Rounded.Edit, "重新标定", tint = PP.Grass) }
                    IconButton(onClick = onDelete) { Icon(Icons.Rounded.DeleteOutline, "删除", tint = PP.Muted) }
                }
            }

            Spacer(Modifier.height(12.dp))
            HairlineDivider()
            Spacer(Modifier.height(10.dp))

            Row(Modifier.fillMaxWidth()) {
                CardMiniMetric("累计里程", Formatters.oneDecimal(agg.totalKm), "km", PP.Grass, Modifier.weight(1f))
                CardMiniMetric("累计时长", durText.first, durText.second, PP.Cyan, Modifier.weight(1f))
                CardMiniMetric("场均心率", if (agg.avgHr > 0) "${agg.avgHr}" else "--", "bpm", PP.Heart, Modifier.weight(1f))
                CardMiniMetric("最高时速", Formatters.oneDecimal(agg.topSpeedKmh), "km/h", PP.Sky, Modifier.weight(1f))
            }

            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(
                    agg.lastPlayedAt?.let { "最近踢球 · ${Formatters.date(it)}" } ?: "尚无已同步比赛记录",
                    style = MaterialTheme.typography.labelSmall,
                    color = PP.Muted,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("四角坐标与详情", style = MaterialTheme.typography.labelSmall, color = PP.Grass, fontWeight = FontWeight.Medium)
                    Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = PP.Grass, modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}

@Composable
private fun CardMiniMetric(label: String, value: String, unit: String, color: Color, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp), color = PP.Muted)
        Spacer(Modifier.height(2.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, style = NumberStyle.Medium.copy(fontSize = 16.sp), color = color, maxLines = 1)
            Text(" $unit", style = NumberStyle.Small.copy(fontSize = 10.sp), color = PP.Muted, modifier = Modifier.padding(bottom = 1.dp), maxLines = 1)
        }
    }
}

@Composable
private fun PitchDetailDialog(
    item: PitchItem,
    agg: PitchAggregate,
    onDismiss: () -> Unit,
    onEdit: () -> Unit,
    onOpenMatch: (String) -> Unit,
) {
    val p = item.pitch
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val corners = remember(p) { PitchProjector(p).cornersLatLng() }
    val markings = remember(p) { PitchMarkings.forPitch(p.pitchType, p.lengthMeters, p.widthMeters) }
    val (durVal, durUnit) = remember(agg.totalDurationMs) { formatVenueDuration(agg.totalDurationMs) }
    val centerCoord = remember(p) { String.format(Locale.US, "%.6f, %.6f", p.centerLat, p.centerLng) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 20.dp),
            shape = RoundedCornerShape(28.dp),
            color = PP.Card,
            border = BorderStroke(0.6.dp, PP.Hairline),
        ) {
            Column(Modifier.fillMaxWidth().padding(18.dp)) {
                // Header
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(p.name, style = MaterialTheme.typography.titleLarge, color = PP.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Tag("${p.pitchType}人制", PP.Grass)
                            Tag("累计 ${agg.matchCount} 场", PP.Sky)
                        }
                    }
                    Surface(
                        modifier = Modifier.size(36.dp).clip(CircleShape).clickable(onClick = onDismiss),
                        shape = CircleShape,
                        color = PP.CardHigh,
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(Icons.Rounded.Close, "关闭", tint = PP.TextSecondary, modifier = Modifier.size(18.dp))
                        }
                    }
                }

                Spacer(Modifier.height(14.dp))

                Column(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = 520.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    // Coordinates Card (Center + 4 Corners)
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = PP.CardHigh,
                        border = BorderStroke(0.5.dp, PP.Hairline),
                    ) {
                        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                PitchCompass(markings, p.bearingDegrees, Modifier.width(68.dp), showLabels = false)
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text("WGS-84 经纬度与空间参数", style = MaterialTheme.typography.titleSmall, color = PP.Text)
                                    Text(
                                        "尺寸 ${Formatters.oneDecimal(p.lengthMeters)} × ${Formatters.oneDecimal(p.widthMeters)} m · 朝向 ${Formatters.oneDecimal(p.bearingDegrees)}°",
                                        style = NumberStyle.Small,
                                        color = PP.Grass,
                                    )
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        modifier = Modifier.clickable {
                                            clipboard.setText(AnnotatedString(centerCoord))
                                            Toast.makeText(context, "已复制球场中心经纬度", Toast.LENGTH_SHORT).show()
                                        },
                                    ) {
                                        Text("中心 $centerCoord", style = NumberStyle.Small.copy(fontSize = 11.sp), color = PP.TextSecondary)
                                        Icon(Icons.Rounded.ContentCopy, "复制", tint = PP.Grass, modifier = Modifier.size(13.dp))
                                    }
                                }
                            }

                            HairlineDivider()

                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text("四个角旗精确坐标 (WGS-84)", style = MaterialTheme.typography.labelLarge, color = PP.TextSecondary)
                                Text(
                                    "复制全部",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = PP.Grass,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.clickable {
                                        val allText = buildString {
                                            appendLine("${p.name} (WGS-84)")
                                            appendLine("中心: $centerCoord")
                                            corners.forEachIndexed { i, c ->
                                                appendLine(String.format(Locale.US, "角旗%d: %.6f, %.6f", i + 1, c[0], c[1]))
                                            }
                                        }.trim()
                                        clipboard.setText(AnnotatedString(allText))
                                        Toast.makeText(context, "已复制中心及四角经纬度", Toast.LENGTH_SHORT).show()
                                    },
                                )
                            }

                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                CornerCoordChip(1, corners[0][0], corners[0][1], Modifier.weight(1f))
                                CornerCoordChip(2, corners[1][0], corners[1][1], Modifier.weight(1f))
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                CornerCoordChip(4, corners[3][0], corners[3][1], Modifier.weight(1f))
                                CornerCoordChip(3, corners[2][0], corners[2][1], Modifier.weight(1f))
                            }
                        }
                    }

                    // Cumulative Stats Grid
                    Text("球场累计战绩汇总", style = MaterialTheme.typography.titleSmall, color = PP.Text)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatTile("累计场次", "${agg.matchCount}", "场", Modifier.weight(1f), PP.Text, PP.CardHigh)
                        StatTile("累计里程", Formatters.oneDecimal(agg.totalKm), "km", Modifier.weight(1f), PP.Grass, PP.CardHigh)
                        StatTile("累计时长", durVal, durUnit, Modifier.weight(1f), PP.Cyan, PP.CardHigh)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatTile("场均里程", Formatters.oneDecimal(agg.avgKm), "km", Modifier.weight(1f), PP.Grass, PP.CardHigh)
                        StatTile("场均心率", if (agg.avgHr > 0) "${agg.avgHr}" else "--", "bpm", Modifier.weight(1f), PP.Heart, PP.CardHigh)
                        StatTile("最高时速", Formatters.oneDecimal(agg.topSpeedKmh), "km/h", Modifier.weight(1f), PP.Sky, PP.CardHigh)
                    }
                    Text(
                        "累计冲刺 ${agg.totalSprints} 次 · ${agg.lastPlayedAt?.let { "最近踢球于 ${Formatters.dateTime(it)}" } ?: "尚无最近记录"}",
                        style = MaterialTheme.typography.labelSmall,
                        color = PP.Muted,
                    )

                    // Recent matches on this pitch
                    if (agg.recentMatches.isNotEmpty()) {
                        Text("在该球场的历史比赛", style = MaterialTheme.typography.titleSmall, color = PP.Text)
                        agg.recentMatches.take(5).forEach { m ->
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .clickable { onOpenMatch(m.id) },
                                shape = RoundedCornerShape(14.dp),
                                color = PP.CardHigh,
                                border = BorderStroke(0.5.dp, PP.Hairline),
                            ) {
                                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text("${Formatters.date(m.startTime)} · ${Formatters.time(m.startTime)}", style = MaterialTheme.typography.labelLarge, color = PP.Text)
                                        Text(
                                            "${Formatters.km(m.stats.totalDistanceMeters)} km · 均心率 ${if (m.stats.avgHr > 0) "${m.stats.avgHr} bpm" else "--"} · 冲刺 ${m.stats.sprintCount} 次",
                                            style = NumberStyle.Small.copy(fontSize = 11.sp),
                                            color = PP.Muted,
                                        )
                                    }
                                    Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = PP.Muted)
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .clip(CircleShape)
                            .applePressBounce(pressedScale = 0.96f, onClick = onEdit),
                        shape = CircleShape,
                        color = PP.CardHigh,
                        border = BorderStroke(0.5.dp, PP.Hairline),
                    ) {
                        Box(Modifier.padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
                            Text("重新标定球场", style = MaterialTheme.typography.titleSmall, color = PP.Sky)
                        }
                    }
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .clip(CircleShape)
                            .applePressBounce(pressedScale = 0.96f, onClick = onDismiss),
                        shape = CircleShape,
                        color = PP.Grass,
                    ) {
                        Box(Modifier.padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
                            Text("完成", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = PP.Background)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CornerCoordChip(cornerNumber: Int, lat: Double, lng: Double, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = PP.Card,
        border = BorderStroke(0.5.dp, PP.Hairline),
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Text("角旗 $cornerNumber", style = MaterialTheme.typography.labelSmall, color = PP.Grass, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(2.dp))
            Text(String.format(Locale.US, "纬度 %.6f", lat), style = NumberStyle.Small.copy(fontSize = 11.sp), color = PP.TextSecondary)
            Text(String.format(Locale.US, "经度 %.6f", lng), style = NumberStyle.Small.copy(fontSize = 11.sp), color = PP.TextSecondary)
        }
    }
}

private fun formatVenueDuration(totalMs: Long): Pair<String, String> {
    val totalMin = (totalMs / 60_000L).coerceAtLeast(0L)
    return if (totalMin < 60L) "$totalMin" to "分钟" else Formatters.oneDecimal(totalMin / 60f) to "小时"
}
