package com.pitchpulse.app.ui.settings

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.SatelliteAlt
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Watch
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.contracts.ExerciseRouteRequestContract
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pitchpulse.app.BuildConfig
import com.pitchpulse.app.data.diagnostics.FieldDiagnostics
import com.pitchpulse.app.data.model.HrCalibrationSource
import com.pitchpulse.app.data.model.ThemeMode
import com.pitchpulse.app.data.model.UserSettings
import com.pitchpulse.app.data.repository.PendingRouteSession
import com.pitchpulse.app.data.repository.WatchConnectionState
import com.pitchpulse.app.data.repository.WatchHealthSnapshot
import com.pitchpulse.app.data.repository.WearLiveReading
import com.pitchpulse.app.ui.components.ApplePillChip
import com.pitchpulse.app.ui.components.AppleSectionHeader
import com.pitchpulse.app.ui.components.AppleSegmentedControl
import com.pitchpulse.app.ui.components.HairlineDivider
import com.pitchpulse.app.ui.components.PitchPulseLogo
import com.pitchpulse.app.ui.components.SectionCard
import com.pitchpulse.app.ui.components.Tag
import com.pitchpulse.app.ui.components.applePressBounce
import com.pitchpulse.app.ui.theme.NumberStyle
import com.pitchpulse.app.ui.theme.PP
import com.pitchpulse.app.util.Formatters
import com.pitchpulse.protocol.WearHeartStatus
import com.pitchpulse.protocol.WearProtocol
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(viewModel: SettingsViewModel, onOpenReference: () -> Unit) {
    val context = LocalContext.current
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val watch by viewModel.watchState.collectAsStateWithLifecycle()
    val healthSnapshot by viewModel.healthSnapshot.collectAsStateWithLifecycle()
    val syncingWatch by viewModel.syncingWatch.collectAsStateWithLifecycle()
    val watchLive by viewModel.watchLive.collectAsStateWithLifecycle()
    val heartCheck by viewModel.heartCheck.collectAsStateWithLifecycle()
    val measuringHeart by viewModel.measuringHeart.collectAsStateWithLifecycle()
    val wearSyncEnabled by viewModel.wearSyncEnabled.collectAsStateWithLifecycle()
    val recompute by viewModel.recompute.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var showHrCalibration by rememberSaveable { mutableStateOf(false) }
    var consentingSessionId by rememberSaveable { mutableStateOf<String?>(null) }

    val routeConsentLauncher = rememberLauncherForActivityResult(
        contract = ExerciseRouteRequestContract(),
    ) { route ->
        val sid = consentingSessionId
        consentingSessionId = null
        if (sid != null) viewModel.handleRouteConsentResult(sid, route)
    }

    val hcLauncher = rememberLauncherForActivityResult(
        PermissionController.createRequestPermissionResultContract(),
    ) {
        viewModel.syncWatchHealth()
    }
    val btLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        viewModel.refreshWatch()
        if (!healthSnapshot.permissionsGranted) {
            runCatching { hcLauncher.launch(viewModel.requiredHealthPermissions) }
                .onFailure { viewModel.syncWatchHealth() }
        } else {
            viewModel.syncWatchHealth()
        }
    }

    LaunchedEffect(Unit) {
        viewModel.refreshWatch()
        viewModel.messages.collect { snackbar.showSnackbar(it) }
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
        val s = settings
        Column(Modifier.fillMaxSize().padding(padding)) {
            AppleSectionHeader(title = "设置", subtitle = "身体档案 · 手表同步 · 参考站")
            if (s == null) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = PP.Grass)
                }
            } else {
                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    SectionCard(
                        title = "外观主题",
                        subtitle = "支持深色、浅色或跟随系统自动切换",
                    ) {
                        AppleSegmentedControl(
                            items = ThemeMode.entries.map { it.label },
                            selectedIndex = s.themeMode.ordinal,
                            onSelect = { idx ->
                                viewModel.update { it.copy(themeMode = ThemeMode.entries[idx]) }
                            },
                            accentColor = PP.Grass,
                        )
                    }

                    SectionCard(
                        title = "个人身体档案",
                        subtitle = "用于计算卡路里与心率区间；同步比赛后自动按实测峰值校准",
                    ) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("性别", style = MaterialTheme.typography.bodyMedium, color = PP.Text)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                ApplePillChip(
                                    label = "男",
                                    selected = s.isMale,
                                    onClick = { viewModel.update { it.copy(isMale = true) } },
                                )
                                ApplePillChip(
                                    label = "女",
                                    selected = !s.isMale,
                                    onClick = { viewModel.update { it.copy(isMale = false) } },
                                )
                            }
                        }

                        Spacer(Modifier.height(12.dp))
                        HairlineDivider()
                        Spacer(Modifier.height(12.dp))

                        val ageSubtitle = if (s.maxHrSource == HrCalibrationSource.ESTIMATED) {
                            "按年龄估算初始最大心率 ${UserSettings.autoMaxHrForAge(s.age)} bpm，踢球同步后自动校准"
                        } else {
                            "当前最大心率已用${s.maxHrSource.label} (${s.maxHr} bpm)"
                        }
                        ProfileStepperRow(
                            label = "年龄",
                            valueText = "${s.age} 岁",
                            subtitle = ageSubtitle,
                            canDec = s.age > 12,
                            canInc = s.age < 75,
                            onDec = {
                                val nextAge = (s.age - 1).coerceIn(12, 75)
                                viewModel.update {
                                    if (it.maxHrSource == HrCalibrationSource.ESTIMATED) {
                                        it.copy(age = nextAge, maxHr = UserSettings.autoMaxHrForAge(nextAge))
                                    } else {
                                        it.copy(age = nextAge)
                                    }
                                }
                            },
                            onInc = {
                                val nextAge = (s.age + 1).coerceIn(12, 75)
                                viewModel.update {
                                    if (it.maxHrSource == HrCalibrationSource.ESTIMATED) {
                                        it.copy(age = nextAge, maxHr = UserSettings.autoMaxHrForAge(nextAge))
                                    } else {
                                        it.copy(age = nextAge)
                                    }
                                }
                            },
                        )

                        Spacer(Modifier.height(12.dp))
                        HairlineDivider()
                        Spacer(Modifier.height(12.dp))

                        val weightInt = s.weightKg.roundToInt()
                        ProfileStepperRow(
                            label = "体重",
                            valueText = "$weightInt kg",
                            subtitle = "结合心率 (Keytel) 与足球草地功率自动算热量",
                            canDec = weightInt > 35,
                            canInc = weightInt < 140,
                            onDec = {
                                val nextW = (weightInt - 1).coerceIn(35, 140).toFloat()
                                viewModel.update { it.copy(weightKg = nextW) }
                            },
                            onInc = {
                                val nextW = (weightInt + 1).coerceIn(35, 140).toFloat()
                                viewModel.update { it.copy(weightKg = nextW) }
                            },
                        )

                        Spacer(Modifier.height(12.dp))
                        HairlineDivider()
                        Spacer(Modifier.height(10.dp))

                        val badgeColor = when (s.maxHrSource) {
                            HrCalibrationSource.ESTIMATED -> PP.Muted
                            HrCalibrationSource.OBSERVED -> PP.Grass
                            HrCalibrationSource.MANUAL -> PP.Sky
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { showHrCalibration = !showHrCalibration }
                                .padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f).padding(end = 8.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text("心率区间校准", style = MaterialTheme.typography.bodyMedium, color = PP.Text)
                                    Tag(s.maxHrSource.label, badgeColor)
                                }
                                Spacer(Modifier.height(2.dp))
                                Text(s.hrZoneSummaryLabel(), style = MaterialTheme.typography.labelSmall, color = PP.Muted)
                            }
                            Icon(
                                if (showHrCalibration) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                null,
                                tint = PP.Muted,
                            )
                        }

                        if (showHrCalibration) {
                            Spacer(Modifier.height(12.dp))
                            AppleSegmentedControl(
                                items = listOf("%最大心率", "储备心率 (HRR)"),
                                selectedIndex = if (s.useKarvonenHrr) 1 else 0,
                                onSelect = { idx ->
                                    viewModel.update { it.copy(useKarvonenHrr = idx == 1) }
                                },
                                accentColor = PP.Grass,
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                if (s.useKarvonenHrr) "Karvonen 储备心率法：结合静息心率 (${s.restingHr} bpm) 与个人上限划分 Z1–Z5。"
                                else "按个人最大心率 (${s.maxHr} bpm) 百分比划分 Z1–Z5；如有静息心率可切换为储备心率法。",
                                style = MaterialTheme.typography.labelSmall,
                                color = PP.Muted,
                            )
                            Spacer(Modifier.height(12.dp))
                            ProfileStepperRow(
                                label = "最大心率",
                                valueText = "${s.maxHr} bpm",
                                subtitle = "同步真实比赛出现更高持续峰值时自动上调",
                                canDec = s.maxHr > 150,
                                canInc = s.maxHr < 220,
                                onDec = {
                                    val nextMax = (s.maxHr - 1).coerceIn(150, 220)
                                    viewModel.update { it.copy(maxHr = nextMax, maxHrSource = HrCalibrationSource.MANUAL) }
                                },
                                onInc = {
                                    val nextMax = (s.maxHr + 1).coerceIn(150, 220)
                                    viewModel.update { it.copy(maxHr = nextMax, maxHrSource = HrCalibrationSource.MANUAL) }
                                },
                            )
                            Spacer(Modifier.height(12.dp))
                            val maxRest = (s.maxHr - 20).coerceAtLeast(40)
                            ProfileStepperRow(
                                label = "静息心率",
                                valueText = "${s.restingHr} bpm",
                                subtitle = if (s.useKarvonenHrr) "已用于储备心率法 (HRR) 区间计算" else "切换为储备心率法后生效",
                                canDec = s.restingHr > 35,
                                canInc = s.restingHr < maxRest,
                                onDec = {
                                    val nextRest = (s.restingHr - 1).coerceIn(35, maxRest)
                                    viewModel.update { it.copy(restingHr = nextRest) }
                                },
                                onInc = {
                                    val nextRest = (s.restingHr + 1).coerceIn(35, maxRest)
                                    viewModel.update { it.copy(restingHr = nextRest) }
                                },
                            )
                            Spacer(Modifier.height(12.dp))
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                ApplePillChip(
                                    label = "从历史比赛校准",
                                    selected = false,
                                    onClick = viewModel::calibrateFromHistory,
                                )
                                if (s.maxHrSource != HrCalibrationSource.ESTIMATED) {
                                    TextButton(
                                        onClick = {
                                            viewModel.update {
                                                it.copy(
                                                    maxHr = UserSettings.autoMaxHrForAge(it.age),
                                                    maxHrSource = HrCalibrationSource.ESTIMATED,
                                                )
                                            }
                                        },
                                    ) {
                                        Text("恢复年龄估算", color = PP.Muted)
                                    }
                                }
                            }
                        }

                        Spacer(Modifier.height(14.dp))
                        HairlineDivider()
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedButton(
                                onClick = viewModel::recomputeAll,
                                enabled = recompute == null,
                                shape = CircleShape,
                            ) {
                                if (recompute != null) {
                                    CircularProgressIndicator(Modifier.size(16.dp), color = PP.Grass, strokeWidth = 2.dp)
                                    Text("  ${recompute!!.first}/${recompute!!.second}")
                                } else {
                                    Icon(Icons.Rounded.Refresh, null, modifier = Modifier.size(16.dp), tint = PP.Grass)
                                    Spacer(Modifier.width(6.dp))
                                    Text("按当前档案重算历史数据", color = PP.Grass)
                                }
                            }
                            TextButton(onClick = viewModel::reset) { Text("恢复默认", color = PP.Muted) }
                        }
                    }

                    SectionCard {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .clickable(onClick = onOpenReference),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                Modifier
                                    .size(42.dp)
                                    .clip(CircleShape)
                                    .background(PP.Grass.copy(alpha = 0.18f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Rounded.SatelliteAlt, null, tint = PP.Grass, modifier = Modifier.size(21.dp))
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text("场边参考站录制（可选）", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = PP.Text)
                                Text("手机放场边球包旁静置录制，结合标定球场自动消漂移", style = MaterialTheme.typography.labelSmall, color = PP.Muted)
                            }
                            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = PP.Muted)
                        }
                    }

                    WatchCard(
                        state = watch,
                        health = healthSnapshot,
                        syncing = syncingWatch,
                        live = watchLive,
                        heartCheck = heartCheck,
                        measuringHeart = measuringHeart,
                        wearSyncEnabled = wearSyncEnabled,
                        onWearSyncChanged = viewModel::setWearSyncEnabled,
                        onRefresh = viewModel::measureWatchHeart,
                        onSyncHealth = {
                            val needsBt = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                                ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) !=
                                PackageManager.PERMISSION_GRANTED
                            when {
                                needsBt -> runCatching { btLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT) }
                                    .onFailure { viewModel.refreshWatch() }
                                healthSnapshot.healthConnectAvailable && !healthSnapshot.permissionsGranted ->
                                    runCatching { hcLauncher.launch(viewModel.requiredHealthPermissions) }
                                        .onFailure { viewModel.syncWatchHealth() }
                                else -> viewModel.syncWatchHealth()
                            }
                        },
                        onOpenHealthSettings = {
                            val hcIntent = Intent(HealthConnectClient.ACTION_HEALTH_CONNECT_SETTINGS)
                            val shealthIntent = context.packageManager.getLaunchIntentForPackage("com.sec.android.app.shealth")
                            when {
                                hcIntent.resolveActivity(context.packageManager) != null ->
                                    runCatching { context.startActivity(hcIntent) }
                                shealthIntent != null ->
                                    runCatching { context.startActivity(shealthIntent) }
                                else -> viewModel.syncWatchHealth()
                            }
                        },
                        onConsentRoute = { pending ->
                            consentingSessionId = pending.sessionId
                            runCatching { routeConsentLauncher.launch(pending.sessionId) }
                                .onFailure {
                                    consentingSessionId = null
                                    viewModel.handleRouteConsentResult(pending.sessionId, null)
                                }
                        },
                    )

                    if (BuildConfig.FIELD_DIAGNOSTICS) FieldDiagnosticsCard(snackbar)

                    SectionCard(title = "关于 PitchPulse") {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            PitchPulseLogo(size = 44.dp)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text("PitchPulse", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = PP.Text)
                                    Tag("v${BuildConfig.VERSION_NAME}", PP.Grass)
                                }
                                Text("体能与热区分析 · 手机 / 桌面统一品牌标识", style = MaterialTheme.typography.labelSmall, color = PP.Muted)
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "GPS 平滑、冲刺识别、参考站漂移抵消与球场边界对齐已全自动启用；地图使用高德卫星（GCJ-02 自动纠偏）与离线手动模式。",
                            style = MaterialTheme.typography.labelSmall,
                            color = PP.Muted,
                        )
                    }
                    Spacer(Modifier.height(112.dp))
                }
            }
        }
    }
}

@Composable
private fun FieldDiagnosticsCard(snackbar: SnackbarHostState) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var exporting by remember { mutableStateOf(false) }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) scope.launch {
            exporting = true
            val message = try {
                FieldDiagnostics.export(context, uri)
                "实测日志已保存"
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                "日志导出失败，请检查保存位置"
            } finally {
                exporting = false
            }
            snackbar.showSnackbar(message)
        }
    }
    SectionCard(title = "实测日志", subtitle = "记录手表连接、比赛回传和同步结果") {
        OutlinedButton(
            onClick = { export.launch("PitchPulse-实测日志-${Formatters.fileStamp(System.currentTimeMillis())}.txt") },
            enabled = !exporting,
        ) {
            Text(if (exporting) "正在导出" else "导出实测日志")
        }
    }
}

@Composable
private fun ProfileStepperRow(
    label: String,
    valueText: String,
    subtitle: String,
    canDec: Boolean,
    canInc: Boolean,
    onDec: () -> Unit,
    onInc: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 10.dp)) {
            Text(label, style = MaterialTheme.typography.bodyMedium, color = PP.Text)
            Text(subtitle, style = MaterialTheme.typography.labelSmall, color = PP.Muted)
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .applePressBounce(enabled = canDec, pressedScale = 0.9f, onClick = onDec),
                shape = CircleShape,
                color = PP.CardHigh,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Remove, "减小", tint = if (canDec) PP.Text else PP.Muted, modifier = Modifier.size(18.dp))
                }
            }
            Text(valueText, style = NumberStyle.Medium, color = PP.Grass)
            Surface(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .applePressBounce(enabled = canInc, pressedScale = 0.9f, onClick = onInc),
                shape = CircleShape,
                color = PP.CardHigh,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Add, "增加", tint = if (canInc) PP.Text else PP.Muted, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

@Composable
private fun WatchCard(
    state: WatchConnectionState,
    health: WatchHealthSnapshot,
    syncing: Boolean,
    live: WearLiveReading?,
    heartCheck: WatchHeartCheck?,
    measuringHeart: Boolean,
    wearSyncEnabled: Boolean,
    onWearSyncChanged: (Boolean) -> Unit,
    onRefresh: () -> Unit,
    onSyncHealth: () -> Unit,
    onOpenHealthSettings: () -> Unit,
    onConsentRoute: (PendingRouteSession) -> Unit,
) {
    var showSpec by rememberSaveable { mutableStateOf(false) }
    val liveBpm by produceState<Int?>(null, live) {
        val remaining = live?.let { it.receivedAt + WearProtocol.HEART_FRESH_MS - SystemClock.elapsedRealtime() } ?: 0L
        value = live?.takeIf { remaining > 0L && !it.paused && !it.ended && it.heart > 0 }?.heart
        if (value != null) {
            delay(remaining)
            value = null
        }
    }
    SectionCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Surface(shape = CircleShape, color = PP.Sky.copy(alpha = 0.16f), modifier = Modifier.size(42.dp)) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Watch, null, tint = PP.Sky, modifier = Modifier.size(22.dp))
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Wear OS 手表同步", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = PP.Text)
                val (color, text) = when (state) {
                    is WatchConnectionState.AwaitingWatch -> PP.Amber to state.message
                    is WatchConnectionState.Connected -> {
                        val c = if (state.activeLink) PP.Grass else PP.Sky
                        val prefix = if (state.activeLink) "已连接" else "已配对"
                        c to "$prefix ${state.deviceName} · ${state.channelLabel}"
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp)) {
                    Surface(shape = CircleShape, color = color, modifier = Modifier.size(7.dp)) {}
                    Spacer(Modifier.width(6.dp))
                    Text(text, style = MaterialTheme.typography.labelMedium, color = color)
                }
            }
            IconButton(onClick = onRefresh, enabled = wearSyncEnabled && !measuringHeart) {
                if (wearSyncEnabled && measuringHeart) {
                    CircularProgressIndicator(Modifier.size(18.dp), color = PP.Heart, strokeWidth = 2.dp)
                } else {
                    Icon(Icons.Rounded.Refresh, contentDescription = "测量手表心率", tint = PP.Muted, modifier = Modifier.size(18.dp))
                }
            }
        }

        Toggle("手机与手表同步", null, wearSyncEnabled, onWearSyncChanged)

        val liveHeart = liveBpm
        val bpm = if (wearSyncEnabled) liveHeart ?: heartCheck?.response?.bpm else null
        val heartMessage = when {
            !wearSyncEnabled -> "跨设备同步已暂停"
            liveHeart != null -> "比赛中 · 手表实时数据"
            measuringHeart -> "正在向手表请求心率…"
            else -> when (heartCheck?.response?.status) {
                WearHeartStatus.MEASURED -> "上次实测 ${Formatters.time(heartCheck.response.measuredAt ?: heartCheck.receivedAt)}"
                WearHeartStatus.OPEN_WATCH -> "请在手表打开 PitchPulse，再点刷新"
                WearHeartStatus.PERMISSION -> "请在手表首页允许 PitchPulse 读取心率"
                WearHeartStatus.WAITING_FOR_SAMPLE -> "未收到心率样本，请戴稳手表再试"
                WearHeartStatus.UNAVAILABLE -> "手表的心率服务暂不可用"
                WearHeartStatus.WATCH_OFFLINE -> "手表未连接，请检查 Galaxy Wearable"
                WearHeartStatus.UPDATE_WATCH -> "请在手表安装或更新 PitchPulse 后重试"
                WearHeartStatus.NO_REPLY -> "手表未响应，请打开表端 PitchPulse 后重试"
                null -> "打开表端 PitchPulse，点右上角测量"
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(top = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("手表心率", style = MaterialTheme.typography.labelLarge, color = PP.Text)
                Text(heartMessage, style = MaterialTheme.typography.labelSmall, color = PP.Muted)
            }
            Text(bpm?.let { "$it bpm" } ?: "—", style = MaterialTheme.typography.titleMedium, color = PP.Heart)
        }

        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            WatchHealthMiniTile(
                label = "历史心率",
                value = health.latestHrBpm?.toString() ?: "--",
                unit = if (health.latestHrBpm != null) "bpm" else "",
                accent = PP.Heart,
                modifier = Modifier.weight(1f),
            )
            WatchHealthMiniTile(
                label = "静息心率",
                value = health.restingHrBpm?.toString() ?: "--",
                unit = if (health.restingHrBpm != null) "bpm" else "",
                accent = PP.Grass,
                modifier = Modifier.weight(1f),
            )
            WatchHealthMiniTile(
                label = "静息血氧",
                value = health.latestSpo2Pct?.toString() ?: "--",
                unit = if (health.latestSpo2Pct != null) "%" else "",
                accent = PP.Cyan,
                modifier = Modifier.weight(1f),
            )
            WatchHealthMiniTile(
                label = "30天足球",
                value = health.exerciseCount30d.toString(),
                unit = "场",
                accent = PP.Sky,
                modifier = Modifier.weight(1f),
            )
        }

        if (health.readErrors.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = PP.Red.copy(alpha = 0.14f),
                border = BorderStroke(0.5.dp, PP.Red.copy(alpha = 0.45f)),
            ) {
                Text(
                    "数据读取异常：${health.readErrors.joinToString("；")}",
                    style = MaterialTheme.typography.labelSmall,
                    color = PP.Red,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                )
            }
        }

        if (health.pendingRouteSessions.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    "待授权读取的手表路线（${health.pendingRouteSessions.size} 场）",
                    style = MaterialTheme.typography.labelLarge,
                    color = PP.Amber,
                )
                health.pendingRouteSessions.forEach { pending ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = PP.CardHigh,
                        border = BorderStroke(0.5.dp, PP.Hairline),
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    "${pending.title} · ${Formatters.date(pending.startTimeMs)} ${Formatters.time(pending.startTimeMs)}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = PP.Text,
                                )
                                Text(
                                    if (pending.consentDenied) "已取消授权，可重新发起" else "系统需单独授权路线访问",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (pending.consentDenied) PP.Amber else PP.Muted,
                                )
                            }
                            TextButton(enabled = !syncing, onClick = { onConsentRoute(pending) }) {
                                Text("授权读取路线", color = PP.Grass, style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        Text(
            buildString {
                append(health.statusMessage)
                health.lastSyncedAt?.let { append(" · 上次同步 ${Formatters.time(it)}") }
            },
            style = MaterialTheme.typography.labelSmall,
            color = PP.Muted,
        )

        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(
                onClick = onSyncHealth,
                enabled = !syncing,
                modifier = Modifier.weight(1f),
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(containerColor = PP.Grass, contentColor = PP.OnGrass),
            ) {
                if (syncing) {
                    CircularProgressIndicator(Modifier.size(16.dp), color = PP.OnGrass, strokeWidth = 2.dp)
                    Spacer(Modifier.width(6.dp))
                    Text("同步中…", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                } else {
                    Icon(Icons.Rounded.Sync, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("同步 Health Connect 历史记录", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(top = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "支持 Galaxy Watch 5 / Wear OS（经 Health Connect 与数据层）",
                style = MaterialTheme.typography.labelSmall,
                color = PP.Muted,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onOpenHealthSettings) {
                Text("三星健康 / HC", color = PP.Sky, style = MaterialTheme.typography.labelMedium)
            }
        }

        Spacer(Modifier.height(4.dp))
        HairlineDivider()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .clickable { showSpec = !showSpec }
                .padding(top = 10.dp, bottom = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("查看 JSONL 轨迹数据契约", style = MaterialTheme.typography.labelLarge, color = PP.Grass)
            Icon(
                if (showSpec) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                null,
                tint = PP.Grass,
                modifier = Modifier.size(20.dp),
            )
        }
        if (showSpec) {
            Spacer(Modifier.height(10.dp))
            Surface(shape = RoundedCornerShape(12.dp), color = PP.Background) {
                Text(
                    "{\"t\":1732070400000,\"lat\":22.543101,\"lng\":113.942011,\n \"acc\":3.8,\"spd\":2.41,\"hr\":152,\"p\":1,\"spo2\":98}",
                    style = NumberStyle.Code,
                    color = PP.Grass,
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                )
            }
            Spacer(Modifier.height(8.dp))
            val fields = listOf(
                "t" to "Long · 毫秒时间戳",
                "lat / lng" to "Double · WGS-84 经纬度",
                "acc" to "Float · GPS 水平精度 (m)，>15 m 过滤",
                "spd" to "Float · 瞬时速度 (m/s)",
                "hr" to "Int · 实时心率 (bpm)",
                "p" to "Int · 1 上半场 / 2 下半场 / 0 中场暂停",
                "spo2" to "Int? · 可选，中场休息/静息血氧 (%)",
            )
            fields.forEach { (k, v) ->
                Row(Modifier.padding(vertical = 2.dp)) {
                    Text(k, style = NumberStyle.Small, color = PP.Text, modifier = Modifier.width(80.dp))
                    Text(v, style = MaterialTheme.typography.labelSmall, color = PP.Muted)
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "运动中手腕晃动不连续采血氧，手表会在中场休息/静息时段自动采血氧；路径：filesDir/tracks/{matchId}.jsonl。",
                style = MaterialTheme.typography.labelSmall,
                color = PP.Muted,
            )
        }
    }
}

@Composable
private fun WatchHealthMiniTile(
    label: String,
    value: String,
    unit: String,
    accent: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = PP.CardHigh,
        border = BorderStroke(0.5.dp, PP.Hairline),
    ) {
        Column(Modifier.padding(horizontal = 8.dp, vertical = 8.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = PP.Muted, maxLines = 1)
            Spacer(Modifier.height(2.dp))
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(value, style = NumberStyle.Medium, color = accent, maxLines = 1)
                if (unit.isNotEmpty()) {
                    Text(unit, style = MaterialTheme.typography.labelSmall, color = PP.Muted, maxLines = 1)
                }
            }
        }
    }
}
