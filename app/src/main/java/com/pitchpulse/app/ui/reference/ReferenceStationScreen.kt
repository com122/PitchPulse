package com.pitchpulse.app.ui.reference

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pitchpulse.app.data.model.KnownPoint
import com.pitchpulse.app.data.model.PitchConfig
import com.pitchpulse.app.data.model.RefPlacement
import com.pitchpulse.app.data.model.ReferenceSessionMeta
import com.pitchpulse.app.service.RecorderState
import com.pitchpulse.app.service.ActiveMatchController
import com.pitchpulse.app.service.ReferenceSaveState
import com.pitchpulse.app.service.ReferenceStationController
import com.pitchpulse.app.ui.components.ApplePillChip
import com.pitchpulse.app.ui.components.GlassIconButton
import com.pitchpulse.app.ui.components.HairlineDivider
import com.pitchpulse.app.ui.components.SectionCard
import com.pitchpulse.app.ui.components.StatTile
import com.pitchpulse.app.ui.components.Tag
import com.pitchpulse.app.ui.theme.NumberStyle
import com.pitchpulse.app.ui.theme.PP
import com.pitchpulse.app.util.Formatters
import kotlinx.coroutines.delay

@Composable
fun ReferenceStationScreen(viewModel: ReferenceStationViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val pitches by viewModel.pitches.collectAsStateWithLifecycle()
    val sessions by viewModel.sessions.collectAsStateWithLifecycle()
    val rec by viewModel.recorder.collectAsStateWithLifecycle()
    val setup by viewModel.setup.collectAsStateWithLifecycle()

    val permissions = remember {
        buildList {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
        }.toTypedArray()
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (result[Manifest.permission.ACCESS_FINE_LOCATION] == true) viewModel.start(context)
        else Toast.makeText(context, "参考站需要「精确位置」权限才能记录 GPS", Toast.LENGTH_LONG).show()
    }

    LaunchedEffect(rec.error) { rec.error?.let { Toast.makeText(context, it, Toast.LENGTH_LONG).show() } }

    LaunchedEffect(rec.saveState, rec.lastSavedSessionId) {
        if (rec.saveState == ReferenceSaveState.SAVED) {
            val message = if (ActiveMatchController.state.value.active) {
                "参考站已保存，比赛仍在计时"
            } else {
                "参考站数据已保存"
            }
            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
            ReferenceStationController.resetSaveState()
            onBack()
        }
    }

    Scaffold(
        containerColor = PP.Background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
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
                Column {
                    Text("场边参考站", style = MaterialTheme.typography.titleLarge, color = PP.Text)
                    Text("场边球包静置采集 · 结合球场边界自动消漂移", style = MaterialTheme.typography.labelSmall, color = PP.Muted)
                }
            }

            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                if (rec.recording) {
                    RecordingCard(
                        rec = rec,
                        onPause = { viewModel.pause(context) },
                        onResume = { viewModel.resume(context) },
                        onMarkStart = { viewModel.markStart(context) },
                        onMarkEnd = { viewModel.markEnd(context) },
                        onStop = { viewModel.stop(context) },
                    )
                } else {
                    SetupCard(
                        pitches = pitches,
                        setup = setup,
                        lastSaveError = if (rec.saveState == ReferenceSaveState.FAILED) rec.error else null,
                        onPitch = viewModel::setPitch,
                        onPlacement = viewModel::setPlacement,
                        onKnownPoint = viewModel::setKnownPoint,
                        onProtocol = viewModel::setProtocol,
                        onStart = {
                            val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                            if (granted) viewModel.start(context) else launcher.launch(permissions)
                        },
                    )
                }
                SessionsCard(sessions, rec.sessionId.takeIf { rec.recording }, viewModel::delete)
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SetupCard(
    pitches: List<PitchConfig>,
    setup: ReferenceSetup,
    lastSaveError: String? = null,
    onPitch: (String) -> Unit,
    onPlacement: (RefPlacement) -> Unit,
    onKnownPoint: (KnownPoint) -> Unit,
    onProtocol: (Boolean) -> Unit,
    onStart: () -> Unit,
) {
    SectionCard(
        title = "开始录制",
        subtitle = "把手机静置在场边球包旁，或放置在已知球场特征点做绝对校准",
    ) {
        if (lastSaveError != null) {
            Warning(lastSaveError)
            Spacer(Modifier.height(10.dp))
        }
        Text("选择关联球场", style = MaterialTheme.typography.labelLarge, color = PP.TextSecondary)
        Spacer(Modifier.height(8.dp))
        if (pitches.isEmpty()) {
            Text("请先在「球场」页添加并标定球场", color = PP.Red, style = MaterialTheme.typography.bodySmall)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            pitches.forEach { p ->
                ApplePillChip(p.name, selected = setup.pitchId == p.id, onClick = { onPitch(p.id) })
            }
        }

        Spacer(Modifier.height(14.dp))
        Text("摆放位置与校准模式", style = MaterialTheme.typography.labelLarge, color = PP.TextSecondary)
        Spacer(Modifier.height(8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            RefPlacement.entries.forEach { mode ->
                ApplePillChip(
                    mode.label,
                    selected = setup.placement == mode,
                    onClick = { onPlacement(mode) },
                    accentColor = if (mode == RefPlacement.KNOWN_POINT) PP.Sky else PP.Grass,
                )
            }
        }

        if (setup.placement == RefPlacement.KNOWN_POINT) {
            Spacer(Modifier.height(12.dp))
            Text("选择参考点位置", style = MaterialTheme.typography.labelLarge, color = PP.TextSecondary)
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                KnownPoint.entries.forEach { kp ->
                    ApplePillChip(
                        kp.label,
                        selected = setup.knownPoint == kp,
                        onClick = { onKnownPoint(kp) },
                        accentColor = PP.Sky,
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("开启真机精度测试协议", style = MaterialTheme.typography.bodyMedium, color = PP.Text)
                    Text(
                        "录制时显示「我出发了 / 我回来了」闭环基准打点按钮",
                        style = MaterialTheme.typography.labelSmall,
                        color = PP.Muted,
                    )
                }
                Switch(
                    checked = setup.protocol,
                    onCheckedChange = onProtocol,
                    colors = SwitchDefaults.colors(checkedTrackColor = PP.Cyan, checkedThumbColor = PP.Background),
                )
            }
        }

        Spacer(Modifier.height(14.dp))
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = (if (setup.placement == RefPlacement.KNOWN_POINT) PP.Sky else PP.Grass).copy(alpha = 0.12f),
        ) {
            Text(
                if (setup.placement == RefPlacement.KNOWN_POINT) {
                    "已知点绝对校准：将手机静置在选定特征点（${setup.knownPoint.label}），可同时消除时变漂移和系统整体偏移（Tier A）。"
                } else {
                    "未知点智能对齐：只需静置在场边记录这段时间的 GPS 漂移曲线；赛后会自动结合标定球场边界消除漂移。"
                },
                style = MaterialTheme.typography.labelSmall,
                color = PP.TextSecondary,
                modifier = Modifier.fillMaxWidth().padding(12.dp),
            )
        }

        Spacer(Modifier.height(16.dp))
        Button(
            onClick = onStart,
            enabled = setup.pitchId != null,
            modifier = Modifier.fillMaxWidth().height(50.dp),
            shape = CircleShape,
            colors = ButtonDefaults.buttonColors(containerColor = PP.Grass, contentColor = PP.OnGrass),
        ) {
            Icon(Icons.Rounded.FiberManualRecord, null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("开始录制参考站", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(8.dp))
        Text(
            "使用系统 GPS 1 Hz 采样（可锁屏放置场边），参考站暂停与停止均独立于比赛计分计时。",
            style = MaterialTheme.typography.labelSmall,
            color = PP.Muted,
        )
    }
}

@Composable
private fun RecordingCard(
    rec: RecorderState,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onMarkStart: () -> Unit,
    onMarkEnd: () -> Unit,
    onStop: () -> Unit,
) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(rec.recording, rec.paused) {
        now = System.currentTimeMillis()
        while (rec.recording && !rec.paused) {
            delay(1000)
            now = System.currentTimeMillis()
        }
    }
    SectionCard(
        title = if (rec.paused) "已暂停 · 休息中" else "正在录制 · ${rec.pitchName}",
        trailing = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Tag(
                    rec.knownPoint?.label ?: rec.placement.label,
                    if (rec.placement == RefPlacement.KNOWN_POINT) PP.Sky else PP.Muted,
                )
                Tag(
                    if (rec.paused) "暂停" else "录制中",
                    if (rec.paused) PP.Amber else PP.Grass,
                )
            }
        },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(12.dp).clip(CircleShape).background(if (rec.paused) PP.Amber else PP.Red))
            Spacer(Modifier.width(10.dp))
            Text(
                Formatters.duration(rec.elapsedMs(now)),
                style = NumberStyle.Hero.copy(fontSize = 36.sp),
                color = if (rec.paused) PP.Amber else PP.Text,
            )
        }
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatTile("已记录定位", "${rec.fixCount}", "点", Modifier.weight(1f), PP.Grass)
            StatTile("最新精度", rec.lastFix?.let { "%.1f".format(it.acc) } ?: "--", "m", Modifier.weight(1f), PP.Sky)
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatTile("卫星(用/见)", "${rec.satsUsed}/${rec.satsVisible}", "颗", Modifier.weight(1f), PP.Amber)
            StatTile("平均信噪比", if (rec.meanCn0 > 0) "%.1f".format(rec.meanCn0) else "--", "dB-Hz", Modifier.weight(1f), PP.Cyan)
        }
        Spacer(Modifier.height(12.dp))
        StatusLine(
            "GNSS 原始观测",
            when (rec.measurementsSupported) {
                true -> "支持 · 已记录 ${rec.rawEpochs} 个历元"
                false -> "本机不支持"
                null -> "检测中…"
            },
        )
        rec.lastFix?.let {
            if (it.acc > 10f) Warning("当前精度 > 10 m，此类点不会用于改正。请把手机放在开阔场边，远离看台顶棚。")
        }
        if (rec.protocol) {
            Spacer(Modifier.height(12.dp))
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = PP.Cyan.copy(alpha = 0.10f),
                border = BorderStroke(0.5.dp, PP.Cyan.copy(alpha = 0.35f)),
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("真机精度测试协议打点", style = MaterialTheme.typography.labelLarge, color = PP.Cyan)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = onMarkStart,
                            modifier = Modifier.weight(1f),
                            shape = CircleShape,
                        ) {
                            Text(
                                if (rec.routeStart != null) "出发 ${Formatters.time(rec.routeStart)}" else "我出发了",
                                color = PP.Text,
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                        OutlinedButton(
                            onClick = onMarkEnd,
                            modifier = Modifier.weight(1f),
                            shape = CircleShape,
                        ) {
                            Text(
                                if (rec.routeEnd != null) "返回 ${Formatters.time(rec.routeEnd)}" else "我回来了",
                                color = PP.Text,
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                    }
                }
            }
        }
        if (rec.saveState == ReferenceSaveState.FAILED && rec.error != null) {
            Warning(rec.error)
        }
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(
                onClick = if (rec.paused) onResume else onPause,
                enabled = rec.saveState != ReferenceSaveState.SAVING,
                modifier = Modifier.weight(1f).height(50.dp),
                shape = CircleShape,
            ) {
                Icon(
                    if (rec.paused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                    null,
                    tint = if (rec.paused) PP.Grass else PP.Amber,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    if (rec.paused) "继续录制" else "暂停",
                    color = if (rec.paused) PP.Grass else PP.Amber,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Button(
                onClick = onStop,
                enabled = rec.saveState != ReferenceSaveState.SAVING,
                modifier = Modifier.weight(1f).height(50.dp),
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(containerColor = PP.Red, contentColor = Color.White),
            ) {
                Icon(Icons.Rounded.Stop, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    if (rec.saveState == ReferenceSaveState.SAVING) "正在保存…" else "停止并保存",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@Composable
private fun SessionsCard(sessions: List<ReferenceSessionMeta>, recordingId: String?, onDelete: (String) -> Unit) {
    SectionCard(title = "已录制的参考站数据") {
        if (sessions.isEmpty()) {
            Text(
                "还没有参考站录制。踢球前点击上方「开始录制参考站」，将手机静置在场边即可。",
                style = MaterialTheme.typography.bodySmall,
                color = PP.Muted,
            )
            return@SectionCard
        }
        sessions.forEachIndexed { idx, s ->
            if (idx > 0) {
                HairlineDivider(Modifier.padding(vertical = 8.dp))
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "${Formatters.dateTime(s.startedAt)} · ${s.pitchName.ifBlank { "未关联球场" }}",
                        style = MaterialTheme.typography.titleSmall,
                        color = PP.Text,
                    )
                    Spacer(Modifier.height(4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Tag(s.placement.label, PP.Grass)
                        s.knownPoint?.let { Tag(it.label, PP.Sky) }
                        if (s.protocol) Tag("精度协议", PP.Cyan)
                        if (s.hasMeasurements) Tag("原始观测", PP.Amber)
                        if (s.simulated) Tag("仿真", PP.Muted)
                    }
                    Spacer(Modifier.height(4.dp))
                    val dur = if (s.firstFixAt != null && s.lastFixAt != null) Formatters.duration(s.lastFixAt - s.firstFixAt) else "--"
                    Text("${s.fixCount} 个定位 · 时长 $dur", style = NumberStyle.Small, color = PP.Muted)
                }
                if (s.id != recordingId) {
                    IconButton(onClick = { onDelete(s.id) }) {
                        Icon(Icons.Rounded.DeleteOutline, "删除", tint = PP.Muted)
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = PP.Muted)
        Text(value, style = NumberStyle.Small, color = PP.Text)
    }
}

@Composable
private fun Warning(text: String) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = PP.Amber.copy(alpha = 0.12f),
        border = BorderStroke(0.5.dp, PP.Amber.copy(alpha = 0.4f)),
        modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
    ) {
        Text(text, style = MaterialTheme.typography.labelSmall, color = PP.Amber, modifier = Modifier.padding(10.dp))
    }
}
