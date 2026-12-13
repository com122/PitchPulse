package com.pitchpulse.app.ui.matches

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SatelliteAlt
import androidx.compose.material.icons.rounded.Watch
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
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
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pitchpulse.app.data.local.LiveSessionEntity
import com.pitchpulse.app.data.model.MatchRecord
import com.pitchpulse.app.data.model.PitchConfig
import com.pitchpulse.app.data.model.goalCompassLabel
import com.pitchpulse.app.data.model.PlayerPosition
import com.pitchpulse.app.data.repository.WearLiveReading
import com.pitchpulse.app.domain.algorithm.PitchMarkings
import com.pitchpulse.app.service.ActiveMatchController
import com.pitchpulse.app.service.ActiveMatchState
import com.pitchpulse.app.service.RecorderState
import com.pitchpulse.app.service.ReferenceStationController
import com.pitchpulse.app.ui.components.ApplePillChip
import com.pitchpulse.app.ui.components.AppleSectionHeader
import com.pitchpulse.app.ui.components.AppleSegmentedControl
import com.pitchpulse.app.ui.components.PitchPulseLogo
import com.pitchpulse.app.ui.components.HairlineDivider
import com.pitchpulse.app.ui.components.LiquidGlassSurface
import com.pitchpulse.app.ui.components.PitchCanvas
import com.pitchpulse.app.ui.components.RadarPulseDot
import com.pitchpulse.app.ui.components.RollingNumberText
import com.pitchpulse.app.ui.components.Tag
import com.pitchpulse.app.ui.components.applePressBounce
import com.pitchpulse.app.ui.theme.NumberStyle
import com.pitchpulse.app.ui.theme.PP
import com.pitchpulse.app.util.Formatters
import kotlinx.coroutines.delay
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

private enum class SummaryPeriod(
    val tabLabel: String,
    val summaryTitle: String,
    val listTitle: String,
    val emptyTitle: String,
) {
    WEEK("本周", "本周汇总", "本周比赛", "本周还没有比赛记录"),
    MONTH("本月", "本月汇总", "本月比赛", "本月还没有比赛记录"),
    YEAR("本年", "本年汇总", "本年比赛", "今年还没有比赛记录"),
    ALL("全部", "全部汇总", "全部比赛", "还没有比赛记录"),
}

private data class SummaryBar(
    val label: String,
    val km: Float,
    val isCurrent: Boolean = false,
)

private data class PeriodSummary(
    val period: SummaryPeriod,
    val dateRangeLabel: String,
    val matchCount: Int,
    val totalKm: Float,
    val avgKmPerMatch: Float,
    val totalDurationMs: Long,
    val avgHr: Int,
    val topSpeedKmh: Float,
    val totalSprints: Int,
    val totalCaloriesKcal: Int,
    val bars: List<SummaryBar>,
)

@Composable
fun MatchesScreen(
    viewModel: MatchesViewModel,
    onOpenMatch: (String) -> Unit,
    onOpenReference: () -> Unit = {},
    onAddPitch: () -> Unit = {},
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val liveReading by viewModel.watchLive.collectAsStateWithLifecycle()
    val thumbVersion by viewModel.thumbnailVersion.collectAsStateWithLifecycle()
    val activeMatch by ActiveMatchController.state.collectAsStateWithLifecycle()
    val recState by ReferenceStationController.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }

    var period by rememberSaveable { mutableStateOf(SummaryPeriod.MONTH) }
    var showCreateMatch by rememberSaveable { mutableStateOf(false) }
    var showActiveConflictDialog by rememberSaveable { mutableStateOf(false) }
    var showResumeSwapDialog by rememberSaveable { mutableStateOf(false) }
    var pendingDeleteId by rememberSaveable { mutableStateOf<String?>(null) }

    val openCreateMatch = {
        if (activeMatch.active) showActiveConflictDialog = true else showCreateMatch = true
    }

    val (filteredMatches, summary) = remember(state.matches, period) {
        buildPeriodSummary(state.matches, period)
    }

    LaunchedEffect(Unit) {
        ActiveMatchController.messages.collect { snackbar.showSnackbar(it) }
    }

    LaunchedEffect(Unit) {
        viewModel.events.collect { e ->
            when (e) {
                is MatchesEvent.Message -> snackbar.showSnackbar(e.text)
                is MatchesEvent.OpenMatch -> onOpenMatch(e.matchId)
            }
        }
    }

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
        Box(Modifier.fillMaxSize().padding(padding)) {
            LazyColumn(
                contentPadding = PaddingValues(bottom = 112.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                item {
                    AppleSectionHeader(
                        title = "比赛",
                        subtitle = "PitchPulse · 体能与热区",
                        leading = { PitchPulseLogo(size = 40.dp) },
                        trailing = {
                            Surface(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .applePressBounce(pressedScale = 0.94f) { openCreateMatch() },
                                shape = CircleShape,
                                color = PP.Grass,
                            ) {
                                Row(
                                    Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(Icons.Rounded.Add, null, tint = PP.OnGrass, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        "创建比赛",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        color = PP.OnGrass,
                                    )
                                }
                            }
                        },
                    )
                }

                liveReading?.let { sample ->
                    item(key = "wear-live") {
                        WearLiveCard(sample, Modifier.padding(horizontal = 16.dp))
                    }
                }

                if (activeMatch.active) {
                    item {
                        Box(Modifier.padding(horizontal = 16.dp)) {
                            ActiveMatchCard(
                                activeMatch = activeMatch,
                                recState = recState,
                                onTogglePause = {
                                    if (activeMatch.paused) {
                                        showResumeSwapDialog = true
                                    } else {
                                        ActiveMatchController.pause()
                                    }
                                },
                                onOpenReference = onOpenReference,
                                onFinish = {
                                    ActiveMatchController.finish()
                                },
                            )
                        }
                    }
                }

                items(state.pendingMatches, key = { "pending-${it.id}" }) { match ->
                    Box(Modifier.padding(horizontal = 16.dp)) {
                        PendingMatchCard(match, onDelete = { pendingDeleteId = match.id })
                    }
                }

                item {
                    Box(Modifier.padding(horizontal = 16.dp)) {
                        AppleSegmentedControl(
                            items = SummaryPeriod.entries.map { it.tabLabel },
                            selectedIndex = period.ordinal,
                            onSelect = { period = SummaryPeriod.entries[it] },
                            accentColor = PP.Grass,
                        )
                    }
                }

                item {
                    Box(Modifier.padding(horizontal = 16.dp)) {
                        OverviewCard(summary)
                    }
                }

                if (filteredMatches.isNotEmpty()) {
                    item {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(start = 20.dp, end = 20.dp, top = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                period.listTitle,
                                style = MaterialTheme.typography.titleMedium,
                                color = PP.Text,
                            )
                            Text(
                                "${filteredMatches.size} 场",
                                style = NumberStyle.Small,
                                color = PP.Muted,
                            )
                        }
                    }
                }

                if (!state.loading && filteredMatches.isEmpty()) {
                    item {
                        Box(Modifier.padding(horizontal = 16.dp)) {
                            EmptyHint(
                                period = period,
                                hasAnyMatches = state.matches.isNotEmpty(),
                                onCreateMatch = openCreateMatch,
                                onShowAll = { period = SummaryPeriod.ALL },
                            )
                        }
                    }
                }

                itemsIndexed(filteredMatches, key = { _, m -> m.id }) { _, match ->
                    val pitch = state.pitches.firstOrNull { it.id == match.pitchId }
                    Box(Modifier.padding(horizontal = 16.dp)) {
                        MatchCard(
                            match = match,
                            pitch = pitch,
                            thumbKey = "${thumbVersion}_${match.trackVersion}_${match.swapSecondHalf}_${match.invertAttackDirection}_${match.attackSections.hashCode()}",
                            peekThumb = { viewModel.peekThumbnail(match) },
                            loadThumb = { viewModel.thumbnail(match, pitch) },
                            onClick = { onOpenMatch(match.id) },
                        )
                    }
                }
            }
            state.busyMessage?.let { BusyOverlay(it) }
        }
    }

    if (showCreateMatch) {
        CreateMatchDialog(
            pitches = state.pitches,
            onDismiss = { showCreateMatch = false },
            onAddPitch = {
                showCreateMatch = false
                onAddPitch()
            },
            onConfirm = { pitch, position, openRef, ownHalfOnRight ->
                showCreateMatch = false
                if (ActiveMatchController.start(pitch.id, pitch.name, position, ownHalfOnRight = ownHalfOnRight)) {
                    viewModel.publishPitch(pitch, ActiveMatchController.state.value.sessionId)
                    if (openRef) onOpenReference()
                }
            },
        )
    }

    state.pendingMatches.firstOrNull { it.id == pendingDeleteId }?.let { pending ->
        AlertDialog(
            onDismissRequest = { pendingDeleteId = null },
            containerColor = PP.Card,
            titleContentColor = PP.Text,
            textContentColor = PP.TextSecondary,
            title = { Text("删除这条计时记录？", fontWeight = FontWeight.SemiBold) },
            text = {
                Text("${pending.pitchName} · ${Formatters.dateTime(pending.startedAt)}\n这条未同步的计时将从比赛页移除。")
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteId = null }) { Text("取消", color = PP.TextSecondary) }
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingDeleteId = null
                    viewModel.dismissPendingMatch(pending.id)
                }) { Text("确认删除", color = PP.Red, fontWeight = FontWeight.SemiBold) }
            },
        )
    }

    if (showActiveConflictDialog) {
        AlertDialog(
            onDismissRequest = { showActiveConflictDialog = false },
            containerColor = PP.Card,
            titleContentColor = PP.Text,
            textContentColor = PP.TextSecondary,
            title = { Text("当前已有进行中的比赛", fontWeight = FontWeight.SemiBold) },
            text = {
                Text(
                    "「${activeMatch.pitchName}」正在进行中。为避免覆盖当前实时会话，请先点击顶部比赛卡片中的「结束本场」，再创建新的比赛。",
                    style = MaterialTheme.typography.bodySmall,
                )
            },
            confirmButton = {
                Button(
                    onClick = { showActiveConflictDialog = false },
                    colors = ButtonDefaults.buttonColors(containerColor = PP.Grass, contentColor = PP.Background),
                ) {
                    Text("知道了", fontWeight = FontWeight.SemiBold)
                }
            },
        )
    }

    if (showResumeSwapDialog && activeMatch.paused) {
        var enterSecondHalf by rememberSaveable(activeMatch.sessionId) { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { showResumeSwapDialog = false },
            containerColor = PP.Card,
            titleContentColor = PP.Text,
            textContentColor = PP.TextSecondary,
            title = { Text("继续比赛", fontWeight = FontWeight.SemiBold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("选择恢复比赛后的攻守方向。", style = MaterialTheme.typography.bodySmall)
                    if (activeMatch.halfPhase <= 1) {
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { enterSecondHalf = !enterSecondHalf },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked = enterSecondHalf, onCheckedChange = null)
                            Spacer(Modifier.width(10.dp))
                            Text("进入下半场")
                        }
                    }
                    Button(
                        onClick = {
                            showResumeSwapDialog = false
                            ActiveMatchController.resume(enterSecondHalf = enterSecondHalf)
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = PP.Grass, contentColor = PP.Background),
                    ) { Text("保持原样", fontWeight = FontWeight.SemiBold) }
                    Button(
                        onClick = {
                            showResumeSwapDialog = false
                            ActiveMatchController.resume(
                                enterSecondHalf = enterSecondHalf,
                                swappedSides = !activeMatch.swappedSides,
                            )
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = PP.CardHigh, contentColor = PP.Text),
                    ) { Text("已换边") }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { showResumeSwapDialog = false }) {
                    Text("取消", color = PP.Muted)
                }
            },
        )
    }
}

private fun buildPeriodSummary(matches: List<MatchRecord>, period: SummaryPeriod): Pair<List<MatchRecord>, PeriodSummary> {
    val zone = ZoneId.systemDefault()
    val today = LocalDate.now(zone)
    fun matchDate(m: MatchRecord): LocalDate = Instant.ofEpochMilli(m.startTime).atZone(zone).toLocalDate()

    val weekStart = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    val weekEnd = weekStart.plusDays(6)

    val filtered = when (period) {
        SummaryPeriod.WEEK -> matches.filter {
            val d = matchDate(it)
            !d.isBefore(weekStart) && !d.isAfter(weekEnd)
        }
        SummaryPeriod.MONTH -> matches.filter {
            val d = matchDate(it)
            d.year == today.year && d.monthValue == today.monthValue
        }
        SummaryPeriod.YEAR -> matches.filter {
            matchDate(it).year == today.year
        }
        SummaryPeriod.ALL -> matches
    }

    val bars = when (period) {
        SummaryPeriod.WEEK -> {
            val labels = listOf("一", "二", "三", "四", "五", "六", "日")
            val totals = FloatArray(7)
            filtered.forEach { m ->
                val idx = matchDate(m).dayOfWeek.value - 1
                if (idx in 0..6) totals[idx] += m.stats.totalDistanceMeters / 1000f
            }
            val currentIdx = today.dayOfWeek.value - 1
            labels.mapIndexed { i, lbl -> SummaryBar(lbl, totals[i], isCurrent = i == currentIdx) }
        }
        SummaryPeriod.MONTH -> {
            val weekCount = ((today.lengthOfMonth() - 1) / 7) + 1
            val totals = FloatArray(weekCount)
            filtered.forEach { m ->
                val idx = ((matchDate(m).dayOfMonth - 1) / 7).coerceIn(0, weekCount - 1)
                totals[idx] += m.stats.totalDistanceMeters / 1000f
            }
            val currentIdx = ((today.dayOfMonth - 1) / 7).coerceIn(0, weekCount - 1)
            (0 until weekCount).map { i -> SummaryBar("第${i + 1}周", totals[i], isCurrent = i == currentIdx) }
        }
        SummaryPeriod.YEAR -> {
            val totals = FloatArray(12)
            filtered.forEach { m ->
                val idx = matchDate(m).monthValue - 1
                if (idx in 0..11) totals[idx] += m.stats.totalDistanceMeters / 1000f
            }
            val currentIdx = today.monthValue - 1
            (1..12).map { month ->
                SummaryBar("$month", totals[month - 1], isCurrent = month - 1 == currentIdx)
            }
        }
        SummaryPeriod.ALL -> {
            val ymNow = YearMonth.from(today)
            val buckets = (5 downTo 0).map { ymNow.minusMonths(it.toLong()) }
            val totals = FloatArray(buckets.size)
            filtered.forEach { m ->
                val ym = YearMonth.from(matchDate(m))
                val idx = buckets.indexOf(ym)
                if (idx >= 0) totals[idx] += m.stats.totalDistanceMeters / 1000f
            }
            buckets.mapIndexed { i, ym ->
                SummaryBar("${ym.monthValue}月", totals[i], isCurrent = i == buckets.lastIndex)
            }
        }
    }

    val rangeLabel = when (period) {
        SummaryPeriod.WEEK -> "${weekStart.monthValue}月${weekStart.dayOfMonth}日 - ${weekEnd.monthValue}月${weekEnd.dayOfMonth}日"
        SummaryPeriod.MONTH -> "${today.year}年${today.monthValue}月"
        SummaryPeriod.YEAR -> "${today.year}年（1-12月）"
        SummaryPeriod.ALL -> "全部已同步记录"
    }

    val totalKm = filtered.sumOf { it.stats.totalDistanceMeters.toDouble() }.toFloat() / 1000f
    val withHr = filtered.filter { it.stats.avgHr > 0 }
    val avgHr = if (withHr.isEmpty()) 0 else withHr.sumOf { it.stats.avgHr } / withHr.size
    val totalDurationMs = filtered.sumOf { m ->
        if (m.stats.effectiveDurationMs > 0L) m.stats.effectiveDurationMs else (m.endTime - m.startTime).coerceAtLeast(0L)
    }

    val summary = PeriodSummary(
        period = period,
        dateRangeLabel = rangeLabel,
        matchCount = filtered.size,
        totalKm = totalKm,
        avgKmPerMatch = if (filtered.isEmpty()) 0f else totalKm / filtered.size,
        totalDurationMs = totalDurationMs,
        avgHr = avgHr,
        topSpeedKmh = filtered.maxOfOrNull { it.stats.maxSpeedKmh } ?: 0f,
        totalSprints = filtered.sumOf { it.stats.sprintCount },
        totalCaloriesKcal = filtered.sumOf { it.stats.caloriesKcal },
        bars = bars,
    )
    return filtered to summary
}

@Composable
private fun WearLiveCard(reading: WearLiveReading, modifier: Modifier) {
    val now by produceState(SystemClock.elapsedRealtime(), reading) {
        while (value - reading.receivedAt < 120_000L) {
            delay(1000L)
            value = SystemClock.elapsedRealtime()
        }
    }
    val age = (now - reading.receivedAt).coerceAtLeast(0L)
    if (age >= 120_000L || (reading.ended && age >= 25_000L)) return
    val connected = age <= 15_000L
    val elapsed = reading.elapsed + if (connected && !reading.paused && !reading.ended) age else 0L
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = PP.Card,
        border = BorderStroke(0.5.dp, PP.Hairline),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(when {
                reading.ended -> "手表比赛结束 · 正在同步"
                !connected -> "手表更新暂缓"
                reading.paused -> "手表已暂停"
                else -> "手表比赛进行中"
            }, color = if (connected) PP.Grass else PP.Amber, style = MaterialTheme.typography.titleSmall)
            Text(reading.pitch.ifBlank { "手表记录" }, color = PP.Text, style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(Formatters.duration(elapsed), color = PP.Text, style = MaterialTheme.typography.titleMedium)
                Text(reading.heart.takeIf { it > 0 }?.let { "$it bpm" } ?: "— bpm", color = PP.Heart)
                Text("${reading.fixes} 个定位点", color = PP.TextSecondary)
            }
        }
    }
}

@Composable
private fun PendingMatchCard(match: LiveSessionEntity, onDelete: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = PP.Card,
        border = BorderStroke(0.5.dp, PP.Hairline),
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, top = 12.dp, end = 6.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("未收到手表数据", style = MaterialTheme.typography.titleSmall, color = PP.Amber)
                Text(
                    "${match.pitchName} · ${Formatters.dateTime(match.startedAt)} · ${Formatters.duration(match.accumulatedMs)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = PP.TextSecondary,
                )
            }
            IconButton(onClick = onDelete) {
                Icon(Icons.Rounded.DeleteOutline, "删除未同步计时记录", tint = PP.Red)
            }
        }
    }
}

@Composable
private fun ActiveMatchCard(
    activeMatch: ActiveMatchState,
    recState: RecorderState,
    onTogglePause: () -> Unit,
    onOpenReference: () -> Unit,
    onFinish: () -> Unit,
) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(activeMatch.active, activeMatch.paused) {
        now = System.currentTimeMillis()
        while (activeMatch.active && !activeMatch.paused) {
            delay(1000)
            now = System.currentTimeMillis()
        }
    }
    val isPaused = activeMatch.paused
    val accent = if (isPaused) PP.Amber else PP.Grass
    val cardBg = if (isPaused) PP.Amber.copy(alpha = 0.12f) else PP.GrassDim
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(spring(dampingRatio = 0.8f, stiffness = 360f)),
        shape = RoundedCornerShape(22.dp),
        color = cardBg,
        border = BorderStroke(0.8.dp, accent.copy(alpha = 0.55f)),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (isPaused) {
                        Box(Modifier.size(8.dp).clip(CircleShape).background(PP.Amber))
                    } else {
                        RadarPulseDot(PP.Grass, size = 16.dp)
                    }
                    Text(
                        if (isPaused) "已暂停 · 休息中" else "比赛进行中",
                        style = MaterialTheme.typography.titleSmall,
                        color = accent,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Text(
                    Formatters.duration(activeMatch.elapsedMs(now)),
                    style = NumberStyle.Medium,
                    color = if (isPaused) PP.Amber else PP.Text,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    activeMatch.pitchName,
                    style = MaterialTheme.typography.titleMedium,
                    color = PP.Text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                activeMatch.position?.let { Tag(it.label, PP.Sky) }
                val direction = activeMatch.attackSections.lastOrNull()
                when {
                    direction != null -> Tag(if (direction.attackLeft) "进攻 ←" else "进攻 →", PP.Grass)
                    activeMatch.swappedSides -> Tag("已换边 ⇄", PP.Amber)
                }
            }
            Text(
                if (isPaused) "场下休息已暂停计时（场边参考站独立持续录制）；上场后点击「继续」。"
                else "在手表上开始记录，赛后保存会自动同步到手机。",
                style = MaterialTheme.typography.labelSmall,
                color = PP.TextSecondary,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Surface(
                    modifier = Modifier.clip(CircleShape).applePressBounce(pressedScale = 0.95f, onClick = onTogglePause),
                    shape = CircleShape,
                    color = if (isPaused) PP.Grass else PP.CardHigh,
                    border = BorderStroke(0.5.dp, if (isPaused) PP.Grass else PP.Hairline),
                ) {
                    Row(
                        Modifier.padding(horizontal = 13.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            if (isPaused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                            null,
                            tint = if (isPaused) PP.Background else PP.Amber,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            if (isPaused) "继续" else "暂停",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isPaused) PP.Background else PP.Amber,
                        )
                    }
                }
                Surface(
                    modifier = Modifier.weight(1f).clip(CircleShape).applePressBounce(pressedScale = 0.96f, onClick = onOpenReference),
                    shape = CircleShape,
                    color = if (recState.recording) PP.Grass.copy(alpha = 0.22f) else PP.Grass,
                    border = if (recState.recording) BorderStroke(0.8.dp, PP.Grass) else null,
                ) {
                    Row(
                        Modifier.padding(vertical = 9.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            Icons.Rounded.SatelliteAlt,
                            null,
                            tint = if (recState.recording) PP.Grass else PP.Background,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            when {
                                recState.recording && recState.paused -> "参考站已暂停"
                                recState.recording -> "参考站录制中"
                                else -> "场边参考站"
                            },
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = if (recState.recording) PP.Grass else PP.Background,
                        )
                    }
                }
                Surface(
                    modifier = Modifier.clip(CircleShape).applePressBounce(
                        enabled = !activeMatch.finishing,
                        pressedScale = 0.95f,
                        onClick = onFinish,
                    ),
                    shape = CircleShape,
                    color = PP.CardHigh,
                    border = BorderStroke(0.5.dp, PP.Hairline),
                ) {
                    Text(
                        if (activeMatch.finishing) "保存中…" else "结束本场",
                        style = MaterialTheme.typography.labelLarge,
                        color = PP.TextSecondary,
                        modifier = Modifier.padding(horizontal = 13.dp, vertical = 9.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun OverviewCard(s: PeriodSummary) {
    val cardShape = RoundedCornerShape(24.dp)
    val (durValue, durUnit) = formatTotalDuration(s.totalDurationMs)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(PP.Card)
            .background(
                Brush.radialGradient(
                    colors = listOf(PP.Grass.copy(alpha = 0.16f), Color.Transparent),
                    center = Offset(750f, 80f),
                    radius = 650f,
                ),
            )
            .border(0.5.dp, PP.Hairline, cardShape)
            .animateContentSize(spring(dampingRatio = 0.8f, stiffness = 360f))
            .padding(20.dp),
    ) {
        Column {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text(s.period.summaryTitle, style = MaterialTheme.typography.titleSmall, color = PP.TextSecondary)
                    Spacer(Modifier.height(2.dp))
                    Text(s.dateRangeLabel, style = MaterialTheme.typography.labelSmall, color = PP.Muted)
                }
                Tag("${s.matchCount} 场有跑动数据", PP.Grass)
            }
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.Bottom) {
                RollingNumberText(
                    Formatters.oneDecimal(s.totalKm),
                    style = NumberStyle.Hero.copy(fontSize = 40.sp),
                    color = PP.Grass,
                )
                Text(
                    " km",
                    style = NumberStyle.Medium,
                    color = PP.Muted,
                    modifier = Modifier.padding(bottom = 6.dp),
                )
            }
            Text("累计跑动里程", style = MaterialTheme.typography.labelSmall, color = PP.Muted)
            Spacer(Modifier.height(14.dp))
            SummaryBarChart(s.bars)
            Spacer(Modifier.height(14.dp))
            HairlineDivider()
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth()) {
                OverviewMetric("总场次", "${s.matchCount}", "场", PP.Text, Modifier.weight(1f))
                OverviewMetric("总时长", durValue, durUnit, PP.Cyan, Modifier.weight(1f))
                OverviewMetric("累计冲刺", "${s.totalSprints}", "次", PP.Orange, Modifier.weight(1f))
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth()) {
                OverviewMetric("场均里程", Formatters.oneDecimal(s.avgKmPerMatch), "km", PP.Grass, Modifier.weight(1f))
                OverviewMetric("场均心率", if (s.avgHr > 0) "${s.avgHr}" else "--", "bpm", PP.Heart, Modifier.weight(1f))
                OverviewMetric("累计消耗", "${s.totalCaloriesKcal}", "kcal", PP.Orange, Modifier.weight(1f))
            }
            Spacer(Modifier.height(10.dp))
            HairlineDivider()
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("最高时速记录", style = MaterialTheme.typography.labelSmall, color = PP.Muted)
                Text("${Formatters.oneDecimal(s.topSpeedKmh)} km/h", style = NumberStyle.Small, color = PP.Sky)
            }
        }
    }
}

@Composable
private fun SummaryBarChart(bars: List<SummaryBar>) {
    val maxKm = remember(bars) { bars.maxOfOrNull { it.km } ?: 0f }
    val animRatios = key(bars.size) {
        bars.mapIndexed { i, bar ->
            val target = if (maxKm > 0f && bar.km > 0f) (bar.km / maxKm).coerceIn(0f, 1f) else 0f
            val anim by animateFloatAsState(
                targetValue = target,
                animationSpec = spring(dampingRatio = 0.76f, stiffness = 260f),
                label = "summaryBar_$i",
            )
            anim
        }
    }

    Column(Modifier.fillMaxWidth()) {
        Canvas(Modifier.fillMaxWidth().height(54.dp)) {
            if (bars.isEmpty()) return@Canvas
            val count = bars.size
            val slotW = size.width / count
            val barW = (slotW * 0.46f).coerceIn(5.dp.toPx(), 20.dp.toPx())
            val radius = CornerRadius(barW / 2f, barW / 2f)
            val h = size.height
            val minActiveH = 6.dp.toPx()

            bars.forEachIndexed { i, bar ->
                val x = i * slotW + (slotW - barW) / 2f
                drawRoundRect(
                    color = if (bar.isCurrent) PP.Border else PP.CardHigh,
                    topLeft = Offset(x, 0f),
                    size = Size(barW, h),
                    cornerRadius = radius,
                )
                val ratio = animRatios.getOrElse(i) { 0f }
                if (ratio > 0.004f) {
                    val activeH = (ratio * h).coerceIn(minActiveH, h)
                    drawRoundRect(
                        color = if (bar.isCurrent) PP.Grass else PP.Grass.copy(alpha = 0.72f),
                        topLeft = Offset(x, h - activeH),
                        size = Size(barW, activeH),
                        cornerRadius = radius,
                    )
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth()) {
            bars.forEach { bar ->
                Text(
                    bar.label,
                    modifier = Modifier.weight(1f),
                    textAlign = TextAlign.Center,
                    style = NumberStyle.Small.copy(
                        fontSize = if (bars.size >= 10) 10.sp else 11.sp,
                        fontWeight = if (bar.isCurrent) FontWeight.SemiBold else FontWeight.Medium,
                    ),
                    color = if (bar.isCurrent) PP.Text else PP.Muted,
                    maxLines = 1,
                )
            }
        }
    }
}

private fun formatTotalDuration(totalMs: Long): Pair<String, String> {
    val totalMin = (totalMs / 60_000L).coerceAtLeast(0L)
    return if (totalMin < 60L) {
        "$totalMin" to "分钟"
    } else {
        Formatters.oneDecimal(totalMin / 60f) to "小时"
    }
}

@Composable
private fun OverviewMetric(label: String, value: String, unit: String, accent: Color, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = PP.Muted)
        Spacer(Modifier.height(3.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, style = NumberStyle.Large.copy(fontSize = 21.sp), color = accent, maxLines = 1)
            Text(" $unit", style = NumberStyle.Small.copy(fontSize = 11.sp), color = PP.Muted, modifier = Modifier.padding(bottom = 2.dp))
        }
    }
}

@Composable
private fun MatchCard(
    match: MatchRecord,
    pitch: PitchConfig?,
    thumbKey: Any,
    peekThumb: () -> Bitmap?,
    loadThumb: suspend () -> Bitmap?,
    onClick: () -> Unit,
) {
    val cachedThumb = remember(match.id, thumbKey) { peekThumb()?.asImageBitmap() }
    val thumb: ImageBitmap? by produceState(cachedThumb, match.id, thumbKey, pitch) {
        val loaded = loadThumb()?.asImageBitmap()
        if (loaded != null) value = loaded
    }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .applePressBounce(pressedScale = 0.985f, onClick = onClick),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = PP.Card),
        border = BorderStroke(0.5.dp, PP.Hairline),
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    "${Formatters.date(match.startTime)} · ${Formatters.time(match.startTime)}",
                    style = MaterialTheme.typography.labelMedium,
                    color = PP.Muted,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    match.pitchName,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = PP.Text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (match.pitchType > 0) Tag("${match.pitchType}人制", PP.Grass)
                    match.position?.let { Tag(it.label, PP.Sky) }
                    Tag(match.source.label, PP.Muted)
                }
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    if (match.pitchId == null) {
                        MiniStat(Formatters.duration(match.stats.effectiveDurationMs), "", PP.Grass)
                    } else MiniStat(Formatters.km(match.stats.totalDistanceMeters), "km", PP.Grass)
                    MiniStat(if (match.stats.avgHr > 0) match.stats.avgHr.toString() else "--", "bpm", PP.Heart)
                    if (match.pitchId != null) MiniStat(match.stats.sprintCount.toString(), "冲刺", PP.Orange)
                }
            }
            if (match.pitchId != null) {
                Spacer(Modifier.width(12.dp))
                Box(Modifier.width(114.dp)) {
                    val markings = pitch?.let { PitchMarkings.forPitch(it.pitchType, it.lengthMeters, it.widthMeters) }
                        ?: PitchMarkings.forPitch(7, 60f, 40f)
                    PitchCanvas(markings, heatmap = thumb, mini = true)
                }
            }
        }
    }
}

@Composable
private fun MiniStat(value: String, unit: String, color: Color) {
    Row(verticalAlignment = Alignment.Bottom) {
        Text(value, style = NumberStyle.Medium, color = color)
        Text(" $unit", style = NumberStyle.Small.copy(fontSize = 11.sp), color = PP.Muted, modifier = Modifier.padding(bottom = 2.dp))
    }
}

@Composable
private fun EmptyHint(
    period: SummaryPeriod,
    hasAnyMatches: Boolean,
    onCreateMatch: () -> Unit,
    onShowAll: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = PP.Card,
        border = BorderStroke(0.5.dp, PP.Hairline),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(vertical = 36.dp, horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            PitchPulseLogo(size = 64.dp)
            Spacer(Modifier.height(14.dp))
            Text(period.emptyTitle, style = MaterialTheme.typography.titleMedium, color = PP.Text)
            Spacer(Modifier.height(6.dp))
            Text(
                if (hasAnyMatches) "当前时间范围暂无记录，可切换到「全部」查看历史场次"
                else "点击右上角「创建比赛」进行赛前准备，Wear OS 手表踢球保存后将自动同步到这里",
                style = MaterialTheme.typography.bodySmall,
                color = PP.Muted,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(14.dp))
            if (hasAnyMatches) {
                ApplePillChip("查看全部比赛", selected = true, onClick = onShowAll)
            } else {
                ApplePillChip("创建比赛", selected = true, onClick = onCreateMatch)
            }
        }
    }
}

@Composable
private fun BusyOverlay(message: String) {
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)).clickable(enabled = true, onClick = {}),
        contentAlignment = Alignment.Center,
    ) {
        LiquidGlassSurface(shape = RoundedCornerShape(20.dp)) {
            Row(Modifier.padding(horizontal = 24.dp, vertical = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(color = PP.Grass, modifier = Modifier.size(24.dp), strokeWidth = 2.5.dp)
                Spacer(Modifier.width(14.dp))
                Text(message, style = MaterialTheme.typography.bodyMedium, color = PP.Text)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CreateMatchDialog(
    pitches: List<PitchConfig>,
    onDismiss: () -> Unit,
    onAddPitch: () -> Unit,
    onConfirm: (PitchConfig, PlayerPosition, Boolean, Boolean) -> Unit,
) {
    var selectedPitchId by rememberSaveable { mutableStateOf(pitches.firstOrNull()?.id) }
    var posName by rememberSaveable { mutableStateOf(PlayerPosition.MIDFIELDER.name) }
    var useRefStation by rememberSaveable { mutableStateOf(true) }

    val selectedPitch = pitches.firstOrNull { it.id == selectedPitchId } ?: pitches.firstOrNull()
    var ownHalfOnRight by rememberSaveable(selectedPitch?.id) { mutableStateOf<Boolean?>(null) }
    val position = PlayerPosition.entries.firstOrNull { it.name == posName } ?: PlayerPosition.MIDFIELDER

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = PP.Card,
        shape = RoundedCornerShape(24.dp),
        title = { Text("创建比赛", style = MaterialTheme.typography.titleLarge, color = PP.Text) },
        text = {
            Column(
                Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("选择球场", style = MaterialTheme.typography.labelLarge, color = PP.TextSecondary)
                if (pitches.isEmpty()) {
                    Text(
                        "还没有已标定球场，请先在地图上标定一块球场。",
                        color = PP.Amber,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    pitches.forEach { p ->
                        ApplePillChip(
                            "${p.name} · ${p.pitchType}人制",
                            selected = selectedPitch?.id == p.id,
                            onClick = { selectedPitchId = p.id },
                        )
                    }
                    ApplePillChip(
                        "+ 标定新球场",
                        selected = false,
                        accentColor = PP.Sky,
                        onClick = onAddPitch,
                    )
                }

                selectedPitch?.let { pitch ->
                    OwnHalfPicker(pitch, ownHalfOnRight) { ownHalfOnRight = it }
                }

                Text("本场位置", style = MaterialTheme.typography.labelLarge, color = PP.TextSecondary)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PlayerPosition.entries.forEach { p ->
                        ApplePillChip(
                            p.label,
                            selected = position == p,
                            onClick = { posName = p.name },
                            accentColor = PP.Sky,
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = PP.CardHigh,
                    border = BorderStroke(0.5.dp, PP.Hairline),
                ) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.size(36.dp).clip(CircleShape).background(PP.Sky.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Rounded.Watch, null, tint = PP.Sky, modifier = Modifier.size(18.dp))
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Wear OS 手表主采集", style = MaterialTheme.typography.titleSmall, color = PP.Text)
                            Text(
                                "开踢前在手表点「开始」等 GPS 锁星，赛后自动同步轨迹",
                                style = MaterialTheme.typography.labelSmall,
                                color = PP.Muted,
                            )
                        }
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("同步开启手机场边参考站", style = MaterialTheme.typography.bodyMedium, color = PP.Text)
                        Text(
                            "手机静置在场边球包旁录制，结合标定球场范围自动纠偏",
                            style = MaterialTheme.typography.labelSmall,
                            color = PP.Muted,
                        )
                    }
                    Switch(
                        checked = useRefStation,
                        onCheckedChange = { useRefStation = it },
                        colors = SwitchDefaults.colors(checkedTrackColor = PP.Grass, checkedThumbColor = PP.Background),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = selectedPitch != null && ownHalfOnRight != null,
                onClick = {
                    val pitch = selectedPitch
                    val ownHalf = ownHalfOnRight
                    if (pitch != null && ownHalf != null) onConfirm(pitch, position, useRefStation, ownHalf)
                },
            ) {
                Text(
                    if (useRefStation) "创建并开启参考站" else "开始比赛",
                    color = if (selectedPitch != null && ownHalfOnRight != null) PP.Grass else PP.Muted,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消", color = PP.Muted) }
        },
    )
}

@Composable
internal fun OwnHalfPicker(pitch: PitchConfig, ownHalfOnRight: Boolean?, onSelect: (Boolean) -> Unit) {
    Text("点选我方半场", style = MaterialTheme.typography.labelLarge, color = PP.TextSecondary)
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))) {
        PitchCanvas(PitchMarkings.forPitch(pitch.pitchType, pitch.lengthMeters, pitch.widthMeters))
        Row(Modifier.matchParentSize().selectableGroup()) {
            for (onRight in listOf(false, true)) {
                val selected = ownHalfOnRight == onRight
                val side = if (onRight) "右" else "左"
                val end = pitch.goalCompassLabel(onRight)
                Box(
                    Modifier.weight(1f).fillMaxSize()
                        .background(if (selected) PP.Grass.copy(alpha = 0.24f) else Color.Transparent)
                        .selectable(selected = selected, role = Role.RadioButton) { onSelect(onRight) },
                    contentAlignment = Alignment.Center,
                ) {
                    Surface(shape = RoundedCornerShape(8.dp), color = PP.Card.copy(alpha = 0.95f)) {
                        Text(
                            if (selected) "我方 · ${end}端" else "${side}半场 · ${end}端",
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 5.dp),
                            color = if (selected) PP.Grass else PP.Text,
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
            }
        }
    }
    if (ownHalfOnRight != null) {
        Text(
            if (ownHalfOnRight) "右端我方球门 · 向左进攻" else "左端我方球门 · 向右进攻",
            style = MaterialTheme.typography.labelSmall,
            color = PP.Grass,
        )
    }
}
