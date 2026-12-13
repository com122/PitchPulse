package com.pitchpulse.app.ui.detail

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pitchpulse.app.domain.algorithm.PitchMarkings
import com.pitchpulse.app.data.model.MatchSource
import com.pitchpulse.app.domain.algorithm.PitchOccupancy
import com.pitchpulse.app.domain.algorithm.ProjectedPoint
import com.pitchpulse.app.ui.components.AppleSegmentedControl
import com.pitchpulse.app.ui.components.GlassIconButton
import com.pitchpulse.app.ui.components.HairlineDivider
import com.pitchpulse.app.ui.components.HeatmapLegendBar
import com.pitchpulse.app.ui.components.HrZoneChart
import com.pitchpulse.app.ui.components.PitchCanvas
import com.pitchpulse.app.ui.components.SectionCard
import com.pitchpulse.app.ui.components.SegmentDistanceChart
import com.pitchpulse.app.ui.components.StatTile
import com.pitchpulse.app.ui.components.Tag
import com.pitchpulse.app.ui.theme.NumberStyle
import com.pitchpulse.app.ui.theme.PP
import com.pitchpulse.app.util.Formatters

@Composable
fun MatchDetailScreen(
    viewModel: MatchDetailViewModel,
    onBack: () -> Unit,
    onMarkPitchOnMap: () -> Unit,
    calibratedPitchId: String?,
    onCalibrationHandled: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    var showPreview by rememberSaveable { mutableStateOf(false) }
    var showPitchOptions by rememberSaveable { mutableStateOf(false) }
    var selectedPitchId by rememberSaveable { mutableStateOf<String?>(null) }

    LaunchedEffect(calibratedPitchId) {
        calibratedPitchId?.let {
            selectedPitchId = it
            showPitchOptions = false
            onCalibrationHandled()
        }
    }

    val storagePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) viewModel.exportReport()
        else Toast.makeText(context, "需要存储权限才能保存到相册", Toast.LENGTH_SHORT).show()
    }

    fun requestExport() {
        val needsPermission = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        if (needsPermission) storagePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        else viewModel.exportReport()
    }

    LaunchedEffect(Unit) {
        viewModel.events.collect { e ->
            when (e) {
                is DetailEvent.Toast -> Toast.makeText(context, e.text, Toast.LENGTH_LONG).show()
                DetailEvent.Closed -> onBack()
            }
        }
    }

    Scaffold(
        containerColor = PP.Background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            DetailTopBar(
                subtitle = state.match?.let { Formatters.dateTime(it.startTime) },
                exporting = state.exporting,
                canExport = state.heatmap != null && !state.rendering,
                onBack = onBack,
                onPreview = { showPreview = true },
                onExport = ::requestExport,
                onDelete = { confirmDelete = true },
            )
            Crossfade(
                targetState = state.error ?: if (state.loading) "loading" else "ready",
                animationSpec = tween(180),
                modifier = Modifier.fillMaxSize(),
                label = "detailContent",
            ) { screenState ->
                Box(Modifier.fillMaxSize()) {
                    when (screenState) {
                        "loading" -> CircularProgressIndicator(Modifier.align(Alignment.Center), color = PP.Grass)
                        "ready" -> if (state.match?.pitchId == null) {
                            PendingPitchContent(state) { showPitchOptions = true }
                        } else {
                            DetailContent(state, viewModel, onChangePitch = { showPitchOptions = true })
                        }
                        else -> Text(screenState, color = PP.Red, modifier = Modifier.align(Alignment.Center).padding(24.dp))
                    }
                }
            }
        }
    }

    if (showPitchOptions) {
        MatchPitchOptions(
            pitches = state.savedPitches,
            onSelect = { pitch ->
                selectedPitchId = pitch.id
                showPitchOptions = false
            },
            onMarkOnMap = {
                showPitchOptions = false
                onMarkPitchOnMap()
            },
            onDismiss = { showPitchOptions = false },
        )
    }
    state.savedPitches.firstOrNull { it.id == selectedPitchId }?.let { pitch ->
        ConfirmMatchPitch(
            pitch = pitch,
            onConfirm = { ownHalfOnRight ->
                selectedPitchId = null
                viewModel.assignPitch(pitch.id, ownHalfOnRight)
            },
            onDismiss = { selectedPitchId = null },
        )
    }

    if (showPreview && state.match != null && state.pitch != null) {
        val pitch = state.pitch!!
        val markings = remember(pitch) { PitchMarkings.forPitch(pitch.pitchType, pitch.lengthMeters, pitch.widthMeters) }
        val heatmap = remember(state.heatmap) { state.heatmap?.asImageBitmap() }
        ReportPreviewDialog(
            state = state,
            heatmap = heatmap,
            markings = markings,
            onDismiss = { showPreview = false },
            onExport = ::requestExport,
        )
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            containerColor = PP.Card,
            shape = androidx.compose.foundation.shape.RoundedCornerShape(24.dp),
            title = { Text("删除这场比赛？", style = MaterialTheme.typography.titleLarge) },
            text = { Text("比赛摘要和原始轨迹将被删除。手表连接并同步后也会移除这场比赛。", style = MaterialTheme.typography.bodySmall, color = PP.Muted) },
            confirmButton = {
                TextButton(onClick = { confirmDelete = false; viewModel.deleteMatch() }) {
                    Text("删除", color = PP.Red, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("取消", color = PP.Muted) } },
        )
    }
}

@Composable
private fun DetailTopBar(
    subtitle: String?,
    exporting: Boolean,
    canExport: Boolean,
    onBack: () -> Unit,
    onPreview: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlassIconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Rounded.ArrowBack, "返回", tint = PP.Text, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text("赛后复盘", style = MaterialTheme.typography.titleLarge, color = PP.Text)
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.labelSmall, color = PP.Muted)
            }
        }
        if (exporting) {
            CircularProgressIndicator(Modifier.size(22.dp), color = PP.Grass, strokeWidth = 2.dp)
            Spacer(Modifier.width(8.dp))
        } else {
            Surface(
                modifier = Modifier.clip(CircleShape).clickable(enabled = canExport, onClick = onPreview),
                shape = CircleShape,
                color = PP.Card,
            ) {
                Row(Modifier.padding(horizontal = 11.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Image, null, tint = if (canExport) PP.Text else PP.Muted, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("战报", style = MaterialTheme.typography.labelMedium, color = if (canExport) PP.Text else PP.Muted)
                }
            }
            Spacer(Modifier.width(6.dp))
            Surface(
                modifier = Modifier.clip(CircleShape).clickable(enabled = canExport, onClick = onExport),
                shape = CircleShape,
                color = if (canExport) PP.Grass.copy(alpha = 0.18f) else PP.Card,
            ) {
                Row(Modifier.padding(horizontal = 11.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.IosShare, null, tint = if (canExport) PP.Grass else PP.Muted, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("导出", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = if (canExport) PP.Grass else PP.Muted)
                }
            }
        }
        IconButton(onClick = onDelete) {
            Icon(Icons.Rounded.DeleteOutline, "删除比赛", tint = PP.Muted)
        }
    }
}

@Composable
private fun DetailContent(state: MatchDetailUiState, viewModel: MatchDetailViewModel, onChangePitch: () -> Unit) {
    var showAttackTimeline by rememberSaveable { mutableStateOf(false) }
    if (showAttackTimeline) {
        AttackTimelineDialog(
            state = state,
            onApply = { sections ->
                showAttackTimeline = false
                viewModel.saveAttackSections(sections)
            },
            onDismiss = { showAttackTimeline = false },
        )
    }
    val match = state.match ?: return
    val pitch = state.pitch ?: return
    val markings = remember(pitch) { PitchMarkings.forPitch(pitch.pitchType, pitch.lengthMeters, pitch.widthMeters) }
    val heatmap = remember(state.heatmap) { state.heatmap?.asImageBitmap() }
    val occupancy = remember(state.projected) { PitchOccupancy.from(state.projected) }
    val s = state.stats

    LazyColumn(
        Modifier
            .fillMaxSize()
            .navigationBarsPadding(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item(key = "headerBadges") {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 4.dp),
            ) {
                Text(
                    pitch.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = PP.Text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Tag("${pitch.pitchType}人制", PP.Grass)
                match.position?.let { Tag(it.label, PP.Sky) }
                Tag(match.source.label, PP.Muted)
            }
        }

        // Pitch + Layer card
        item(key = "pitchCard") {
            SectionCard {
                AppleSegmentedControl(
                    items = PitchLayer.entries.map { it.label },
                    selectedIndex = PitchLayer.entries.indexOf(state.layer),
                    onSelect = { viewModel.selectLayer(PitchLayer.entries[it]) },
                    accentColor = PP.Grass,
                )
                Spacer(Modifier.height(12.dp))
                Box {
                    PitchCanvas(
                        markings = markings,
                        modifier = if (state.layer == PitchLayer.OCCUPANCY && occupancy != null) {
                            Modifier.semantics { contentDescription = occupancy.gridDescription() }
                        } else Modifier,
                        heatmap = if (state.layer == PitchLayer.HEATMAP) heatmap else null,
                        transitionKey = Triple(
                            state.segment,
                            state.layer,
                            Triple(state.swapSecondHalf, state.invertAttackDirection, state.attackSections),
                        ),
                        overlay = when (state.layer) {
                            PitchLayer.HEATMAP -> null
                            PitchLayer.OCCUPANCY -> occupancy?.let { data -> { rect -> drawOccupancy(rect, data) } }
                            PitchLayer.TRACK -> { rect -> drawTrack(rect, state.projected, state.settings.sprintSpeedMs) }
                            PitchLayer.SPRINTS -> { rect -> drawSprints(rect, state.sprintPaths) }
                        },
                    )
                    if (state.rendering) {
                        Box(
                            Modifier
                                .matchParentSize()
                                .background(Color.Black.copy(alpha = 0.28f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(Modifier.size(28.dp), color = PP.Grass, strokeWidth = 3.dp)
                        }
                    }
                }
                if (state.layer == PitchLayer.HEATMAP) {
                    Spacer(Modifier.height(8.dp))
                    HeatmapLegendBar(showLabels = false)
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        if (state.attackSections.isNotEmpty()) "左端我方球门 · 进攻 →" else "进攻 ${state.attackArrow}",
                        style = MaterialTheme.typography.labelSmall,
                        color = PP.Muted,
                    )
                    LayerLegend(state.layer)
                }
                Spacer(Modifier.height(12.dp))
                when (state.layer) {
                    PitchLayer.OCCUPANCY -> {
                        if (occupancy != null) {
                            PitchOccupancySummary(occupancy, state.attackingLeft)
                        } else if (!state.rendering) {
                            Text("该时段暂无有效场内定位", style = MaterialTheme.typography.bodySmall, color = PP.Muted)
                        }
                    }
                    PitchLayer.TRACK -> {
                        Text("线条越亮、越粗，跑动越快", style = MaterialTheme.typography.bodySmall, color = PP.Muted)
                        Spacer(Modifier.height(12.dp))
                        ThreeZoneBar(points = state.projected, markings = markings)
                    }
                    else -> ThreeZoneBar(points = state.projected, markings = markings)
                }
                Spacer(Modifier.height(14.dp))
                HairlineDivider()
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppleSegmentedControl(
                        items = MatchSegment.entries.map { it.label },
                        selectedIndex = MatchSegment.entries.indexOf(state.segment),
                        onSelect = { viewModel.selectSegment(MatchSegment.entries[it]) },
                        modifier = Modifier.weight(1.3f),
                    )
                    AppleSegmentedControl(
                        items = TrackMode.entries.map { mode ->
                            if (mode == TrackMode.ENHANCED && state.report == null && state.enhancementError == null) "增强中"
                            else mode.label
                        },
                        selectedIndex = TrackMode.entries.indexOf(state.mode),
                        onSelect = { viewModel.selectMode(TrackMode.entries[it]) },
                        modifier = Modifier.weight(1f),
                        accentColor = PP.Sky,
                    )
                }
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("分节进攻方向", style = MaterialTheme.typography.bodyMedium, color = PP.Text)
                        if (state.attackSections.isNotEmpty()) {
                            Text("已对齐 ${state.attackSections.size} 节", style = MaterialTheme.typography.labelSmall, color = PP.Muted)
                        }
                    }
                    TextButton(
                        enabled = !state.savingAttackSections,
                        onClick = { showAttackTimeline = true },
                    ) { Text("编辑方向", color = PP.Grass) }
                }
                if (match.source == MatchSource.WATCH) {
                    TextButton(onClick = onChangePitch, enabled = !state.assigningPitch) {
                        Text(if (state.assigningPitch) "正在重新计算" else "更换球场", color = PP.Muted)
                    }
                }
                if (state.layer == PitchLayer.SPRINTS) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "共 ${state.sprintPaths.size} 段冲刺（≥ ${Formatters.oneDecimal(state.settings.sprintSpeedMs * 3.6f)} km/h 且 ≥ ${Formatters.oneDecimal(state.settings.sprintMinDurationSec)} 秒）· ● 起点 ◆ 终点",
                        style = MaterialTheme.typography.labelSmall,
                        color = PP.Muted,
                    )
                }
            }
        }

        // Core Metrics 8 tiles (Calories + SpO2 included)
        item(key = "coreMetrics") {
            SectionCard(
                title = "核心指标",
                subtitle = "${state.segment.label} · ${if (state.mode == TrackMode.ENHANCED && state.enhancedFullStats != null) "增强轨迹" else "原始轨迹"}",
                trailing = { Tag(Formatters.duration(s.effectiveDurationMs), PP.Grass) },
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StatTile("总里程", Formatters.km(s.totalDistanceMeters), "km", Modifier.weight(1f), PP.Grass)
                    StatTile("消耗热量", "${s.caloriesKcal}", "kcal", Modifier.weight(1f), PP.Orange)
                    StatTile("最高时速", Formatters.oneDecimal(s.maxSpeedKmh), "km/h", Modifier.weight(1f), PP.Sky)
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StatTile("均心率", if (s.avgHr > 0) s.avgHr.toString() else "--", "bpm", Modifier.weight(1f), PP.Heart)
                    StatTile("最高心率", if (s.maxHr > 0) s.maxHr.toString() else "--", "bpm", Modifier.weight(1f), PP.Red)
                    StatTile("血氧 SpO2", if (s.avgSpo2 > 0) "${s.avgSpo2}" else "--", "%", Modifier.weight(1f), PP.Cyan)
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StatTile("冲刺次数", s.sprintCount.toString(), "次", Modifier.weight(1f), PP.Amber)
                    StatTile("高强度跑", Formatters.meters(s.highIntensityDistanceMeters), "m", Modifier.weight(1f), PP.Grass)
                }
                Spacer(Modifier.height(12.dp))
                val spo2Note = if (s.minSpo2 > 0) "最低血氧 ${s.minSpo2}% · " else "血氧由手表静息/中场自动采集 · "
                Text(
                    "${spo2Note}冲刺距离 ${Formatters.meters(s.sprintDistanceMeters)} m · 有效点 ${s.validPointCount}/${s.rawPointCount}",
                    style = MaterialTheme.typography.labelSmall,
                    color = PP.Muted,
                )
            }
        }

        item(key = "accuracyCard") {
            AccuracyReportCard(
                report = state.report,
                error = state.enhancementError,
                rawStats = state.rawFullStats,
                enhancedStats = state.enhancedFullStats,
                overlap = state.referenceOverlap,
                availableReferences = state.availableReferences,
                selectedReferenceId = state.selectedReferenceId,
                referenceDisabled = state.referenceDisabled,
                onSelectReference = viewModel::selectReference,
                onDisableReference = viewModel::disableReference,
            )
        }

        item(key = "hrZones") {
            SectionCard(
                title = "心率区间分布",
                subtitle = state.settings.hrZoneSummaryLabel(),
            ) {
                if (s.hrZones.totalMs == 0L) {
                    Text("该时段没有心率数据", color = PP.Muted, style = MaterialTheme.typography.bodySmall)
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

        item(key = "segmentsCard") {
            SectionCard(title = if (state.segment == MatchSegment.FULL) "每 5 分钟跑动距离" else "全场每 5 分钟跑动距离") {
                val full = state.fullStats
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("上半场 ${Formatters.km(full.firstHalfDistanceMeters)} km", style = NumberStyle.Small, color = PP.Grass)
                    Text("下半场 ${Formatters.km(full.secondHalfDistanceMeters)} km", style = NumberStyle.Small, color = PP.TextSecondary)
                    if (full.firstHalfDistanceMeters > 0f && full.secondHalfDistanceMeters > 0f) {
                        val change = (full.secondHalfDistanceMeters / full.firstHalfDistanceMeters - 1f) * 100f
                        Tag(
                            "${if (change >= 0) "+" else ""}${Formatters.oneDecimal(change)}%",
                            if (change < 0) PP.Orange else PP.Grass,
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                SegmentDistanceChart(full.segments, highlightPhase = state.segment.phase)
            }
        }
    }
}

@Composable
private fun LayerLegend(layer: PitchLayer) {
    when (layer) {
        PitchLayer.HEATMAP -> {
            Text("低 · 活跃密度 · 高", style = MaterialTheme.typography.labelSmall, color = PP.Muted)
        }
        PitchLayer.OCCUPANCY -> {
            Text("各格占有效场内时间", style = MaterialTheme.typography.labelSmall, color = PP.Muted)
        }
        PitchLayer.TRACK -> {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TrackLegendMarker("起点", start = true)
                TrackLegendMarker("终点", start = false)
            }
        }
        PitchLayer.SPRINTS -> {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LegendDot(Color.White, "起点")
                LegendDot(PP.Amber, "终点")
            }
        }
    }
}

@Composable
private fun TrackLegendMarker(label: String, start: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Canvas(Modifier.size(10.dp)) {
            drawTrackMarker(center, start, 3.dp.toPx())
        }
        Text(label, style = MaterialTheme.typography.labelSmall, color = PP.Muted)
    }
}

@Composable
private fun LegendDot(color: Color, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(3.dp))
        Text(text, style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp), color = PP.Muted)
    }
}

private fun toScreen(rect: Rect, p: ProjectedPoint) =
    Offset(rect.left + p.nx * rect.width, rect.top + p.ny * rect.height)

private fun speedColor(speed: Float, sprint: Float): Color = when {
    speed >= sprint -> PP.Red
    speed >= 4.0f -> PP.Orange
    speed >= 2.0f -> PP.Amber
    else -> PP.Sky.copy(alpha = 0.7f)
}

/** Draw continuous strokes within each speed band, skipping every known break. */
private fun DrawScope.drawTrack(rect: Rect, points: List<ProjectedPoint>, sprintSpeed: Float) {
    if (points.size < 2) return
    val paths = List(4) { Path() }
    var previousBand = -1
    for (i in 1 until points.size) {
        val point = points[i]
        if (point.breakBefore) {
            previousBand = -1
            continue
        }
        val band = when {
            point.speedMs >= sprintSpeed -> 3
            point.speedMs >= 4f -> 2
            point.speedMs >= 2f -> 1
            else -> 0
        }
        val path = paths[band]
        if (band != previousBand) {
            val start = toScreen(rect, points[i - 1])
            path.moveTo(start.x, start.y)
        }
        val end = toScreen(rect, point)
        path.lineTo(end.x, end.y)
        previousBand = band
    }
    val alphas = listOf(0.34f, 0.52f, 0.72f, 0.94f)
    val widths = listOf(0.7.dp, 0.95.dp, 1.2.dp, 1.5.dp)
    clipRect(rect.left, rect.top, rect.right, rect.bottom) {
        paths.forEachIndexed { band, path ->
            drawPath(
                path,
                PP.Cyan.copy(alpha = alphas[band]),
                style = Stroke(width = widths[band].toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
        }
    }
    val firstOnPitch = points.indexOfFirst { it.nx in 0f..1f && it.ny in 0f..1f }
    if (firstOnPitch < 0) return
    val lastOnPitch = points.indexOfLast { it.nx in 0f..1f && it.ny in 0f..1f }
    drawTrackMarker(toScreen(rect, points[firstOnPitch]), start = true, radius = 5.dp.toPx())
    if (lastOnPitch > firstOnPitch) {
        drawTrackMarker(toScreen(rect, points[lastOnPitch]), start = false, radius = 3.5.dp.toPx())
    }
}

private fun DrawScope.drawTrackMarker(center: Offset, start: Boolean, radius: Float) {
    if (start) {
        drawCircle(PP.PitchDark, radius, center)
        drawCircle(Color.White, radius, center, style = Stroke(width = 1.25.dp.toPx()))
    } else {
        val diamond = Path().apply {
            moveTo(center.x, center.y - radius)
            lineTo(center.x + radius, center.y)
            lineTo(center.x, center.y + radius)
            lineTo(center.x - radius, center.y)
            close()
        }
        drawPath(diamond, PP.PitchDark, style = Stroke(width = 1.5.dp.toPx()))
        drawPath(diamond, PP.Amber)
    }
}

/** Each sprint as a red path with start dot and end diamond; per-sample dots coloured by speed. */
private fun DrawScope.drawSprints(rect: Rect, sprints: List<List<ProjectedPoint>>) {
    for (run in sprints) {
        val path = Path()
        run.forEachIndexed { i, p ->
            val o = toScreen(rect, p)
            if (i == 0 || p.breakBefore) path.moveTo(o.x, o.y) else path.lineTo(o.x, o.y)
        }
        drawPath(path, PP.Red.copy(alpha = 0.85f), style = Stroke(width = 3f, cap = StrokeCap.Round))
        run.forEach { p -> drawCircle(speedColor(p.speedMs, 0f).copy(alpha = 0.9f), 3.5f, toScreen(rect, p)) }
        val start = toScreen(rect, run.first())
        drawCircle(Color.White, 5.5f, start)
        val end = toScreen(rect, run.last())
        val d = 7f
        val diamond = Path().apply {
            moveTo(end.x, end.y - d); lineTo(end.x + d, end.y); lineTo(end.x, end.y + d); lineTo(end.x - d, end.y); close()
        }
        drawPath(diamond, PP.Amber)
    }
}
