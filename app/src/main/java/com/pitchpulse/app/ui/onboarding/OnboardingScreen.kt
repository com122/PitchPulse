package com.pitchpulse.app.ui.onboarding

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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.pitchpulse.app.data.model.HrCalibrationSource
import com.pitchpulse.app.data.model.ThemeMode
import com.pitchpulse.app.data.model.UserSettings
import com.pitchpulse.app.ui.components.AppleSegmentedControl
import com.pitchpulse.app.ui.components.HairlineDivider
import com.pitchpulse.app.ui.components.PitchPulseLogo
import com.pitchpulse.app.ui.components.SectionCard
import com.pitchpulse.app.ui.components.applePressBounce
import com.pitchpulse.app.ui.theme.NumberStyle
import com.pitchpulse.app.ui.theme.PP
import kotlin.math.roundToInt

/** First-launch profile & theme setup screen shown before the main tabs. */
@Composable
fun OnboardingScreen(
    initial: UserSettings,
    onPreviewTheme: (ThemeMode) -> Unit,
    onComplete: (UserSettings) -> Unit,
    onSkip: () -> Unit,
) {
    var isMale by remember { mutableStateOf(initial.isMale) }
    var age by remember { mutableIntStateOf(initial.age) }
    var weightKg by remember { mutableFloatStateOf(initial.weightKg) }
    var themeMode by remember { mutableStateOf(initial.themeMode) }

    Scaffold(
        containerColor = PP.Background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .background(
                    Brush.radialGradient(
                        colors = listOf(PP.Grass.copy(alpha = if (PP.isDark) 0.16f else 0.10f), Color.Transparent),
                        center = Offset(500f, 120f),
                        radius = 780f,
                    ),
                ),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(onClick = onSkip) {
                        Text("跳过", style = MaterialTheme.typography.labelLarge, color = PP.Muted)
                    }
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        PitchPulseLogo(size = 84.dp)
                        Spacer(Modifier.height(14.dp))
                        Text(
                            "欢迎来到 PitchPulse",
                            style = MaterialTheme.typography.headlineLarge,
                            color = PP.Text,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "设置个人身体档案，自动精准计算卡路里消耗与心率强度区间",
                            style = MaterialTheme.typography.bodySmall,
                            color = PP.Muted,
                        )
                    }

                    SectionCard(title = "性别") {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            listOf("男" to true, "女" to false).forEach { (label, maleFlag) ->
                                val selected = isMale == maleFlag
                                Surface(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(46.dp)
                                        .clip(CircleShape)
                                        .applePressBounce(pressedScale = 0.96f) { isMale = maleFlag },
                                    shape = CircleShape,
                                    color = if (selected) PP.Grass.copy(alpha = 0.18f) else PP.CardHigh,
                                    border = BorderStroke(
                                        width = if (selected) 1.dp else 0.5.dp,
                                        color = if (selected) PP.Grass else PP.Hairline,
                                    ),
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text(
                                            label,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                            color = if (selected) PP.Grass else PP.TextSecondary,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    SectionCard(title = "年龄与体重") {
                        val ageSubtitle = if (initial.maxHrSource == HrCalibrationSource.ESTIMATED) {
                            "初始心率上限估算 ${UserSettings.autoMaxHrForAge(age)} bpm，踢球同步后按实测自动校准"
                        } else {
                            "参与卡路里计算；最大心率已用${initial.maxHrSource.label} (${initial.maxHr} bpm)"
                        }
                        OnboardingStepper(
                            label = "年龄",
                            valueText = "$age 岁",
                            subtitle = ageSubtitle,
                            canDec = age > 12,
                            canInc = age < 75,
                            onDec = { age = (age - 1).coerceIn(12, 75) },
                            onInc = { age = (age + 1).coerceIn(12, 75) },
                        )
                        Spacer(Modifier.height(12.dp))
                        HairlineDivider()
                        Spacer(Modifier.height(12.dp))
                        val weightInt = weightKg.roundToInt()
                        OnboardingStepper(
                            label = "体重",
                            valueText = "$weightInt kg",
                            subtitle = "用于 Keytel 心率与草地代谢功率热量估算",
                            canDec = weightInt > 35,
                            canInc = weightInt < 140,
                            onDec = { weightKg = (weightInt - 1).coerceIn(35, 140).toFloat() },
                            onInc = { weightKg = (weightInt + 1).coerceIn(35, 140).toFloat() },
                        )
                    }

                    SectionCard(title = "外观主题", subtitle = "随时可在「设置」中切换") {
                        AppleSegmentedControl(
                            items = ThemeMode.entries.map { it.label },
                            selectedIndex = themeMode.ordinal,
                            onSelect = { idx ->
                                val chosen = ThemeMode.entries[idx]
                                themeMode = chosen
                                onPreviewTheme(chosen)
                            },
                            accentColor = PP.Grass,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                }

                Button(
                    onClick = {
                        val preserveCalibrated = initial.maxHrSource != HrCalibrationSource.ESTIMATED
                        onComplete(
                            initial.copy(
                                isMale = isMale,
                                age = age,
                                maxHr = if (preserveCalibrated) initial.maxHr else UserSettings.autoMaxHrForAge(age),
                                maxHrSource = initial.maxHrSource,
                                weightKg = weightKg,
                                themeMode = themeMode,
                                onboardingCompleted = true,
                            ),
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 16.dp)
                        .height(54.dp),
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = PP.Grass, contentColor = PP.OnGrass),
                ) {
                    Text(
                        "开始使用 PitchPulse",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

@Composable
private fun OnboardingStepper(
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
                    .size(36.dp)
                    .clip(CircleShape)
                    .clickable(enabled = canDec, onClick = onDec),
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
                    .size(36.dp)
                    .clip(CircleShape)
                    .clickable(enabled = canInc, onClick = onInc),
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
