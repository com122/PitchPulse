package com.pitchpulse.app.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.SatelliteAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.pitchpulse.app.data.model.EnhancementSettings
import com.pitchpulse.app.ui.components.HairlineDivider
import com.pitchpulse.app.ui.components.SectionCard
import com.pitchpulse.app.ui.theme.NumberStyle
import com.pitchpulse.app.ui.theme.PP
import kotlin.math.roundToInt

@Composable
fun EnhancementSettingsCard(
    s: EnhancementSettings,
    onChange: ((EnhancementSettings) -> EnhancementSettings) -> Unit,
    onReset: () -> Unit,
    onOpenReference: () -> Unit,
    showReferenceEntry: Boolean = true,
) {
    SectionCard(
        title = "GPS 精度增强",
        subtitle = "每一层均与「关」对比，若使 P90 垂距或 CEP95 变差超 5% 则自动停用",
    ) {
        if (showReferenceEntry) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .clickable(onClick = onOpenReference),
                shape = RoundedCornerShape(16.dp),
                color = PP.CardHigh,
                border = BorderStroke(0.5.dp, PP.Hairline),
            ) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(PP.Grass.copy(alpha = 0.18f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.SatelliteAlt, null, tint = PP.Grass, modifier = Modifier.size(20.dp))
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("场边参考站录制", style = MaterialTheme.typography.titleSmall, color = PP.Text)
                        Text("场边放置手机录制，辅助提升比赛定位精度", style = MaterialTheme.typography.labelSmall, color = PP.Muted)
                    }
                    Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = PP.Muted)
                }
            }
            Spacer(Modifier.height(14.dp))
        }

        Toggle("A · 参考站位置域改正", "用场边手机误差修正手表慢变漂移与偏移", s.tierA) { v -> onChange { it.copy(tierA = v) } }
        HairlineDivider(Modifier.padding(vertical = 4.dp))
        Toggle("B · 伪距差分（实验）", "需两端支持 GNSS 原始观测；多数 Wear OS 手表暂不提供", s.tierB) { v -> onChange { it.copy(tierB = v) } }
        HairlineDivider(Modifier.padding(vertical = 4.dp))
        Toggle("C · 卡尔曼 + RTS 平滑", "赛后双向平滑，剔除跳点并计算速度与冲刺", s.tierC) { v -> onChange { it.copy(tierC = v) } }
        HairlineDivider(Modifier.padding(vertical = 4.dp))
        Toggle("D · 球场约束平移", "无已知点参考站时，在 ±8 m 内对齐球场边界", s.tierD) { v -> onChange { it.copy(tierD = v) } }
        HairlineDivider(Modifier.padding(vertical = 4.dp))
        Toggle("融合手表多普勒速度", "设备提供 spd 时融合进平滑器与冲刺判定", s.useDeviceSpeed) { v -> onChange { it.copy(useDeviceSpeed = v) } }
        HairlineDivider(Modifier.padding(vertical = 4.dp))
        Toggle("自适应观测噪声", "按新息一致性从数据估计噪声缩放比例", s.adaptiveNoise) { v -> onChange { it.copy(adaptiveNoise = v) } }
        HairlineDivider(Modifier.padding(vertical = 4.dp))
        Toggle("复盘默认显示增强轨迹", null, s.defaultEnhanced) { v -> onChange { it.copy(defaultEnhanced = v) } }

        Spacer(Modifier.height(10.dp))
        HairlineDivider()
        Spacer(Modifier.height(10.dp))

        Param("参考站低通截止周期", s.lowPassPeriodSec, 20f..180f, 15, { "${it.roundToInt()} s" }) { v -> onChange { it.copy(lowPassPeriodSec = (v / 10).roundToInt() * 10f) } }
        Param("平滑加速度 σ", s.accelSigma, 1f..4f, 11, { "%.2f m/s²".format(it) }) { v -> onChange { it.copy(accelSigma = (v * 4).roundToInt() / 4f) } }
        Param("手表 acc 系数", s.accScale, 0.5f..3f, 9, { "× %.2f".format(it) }) { v -> onChange { it.copy(accScale = (v * 4).roundToInt() / 4f) } }
        TextButton(onClick = onReset) { Text("恢复默认增强参数", color = PP.Muted) }
    }
}

@Composable
internal fun Toggle(title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 10.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = PP.Text)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.labelSmall, color = PP.Muted)
        }
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(checkedTrackColor = PP.Grass, checkedThumbColor = PP.Background),
        )
    }
}

@Composable
private fun Param(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    display: (Float) -> String,
    onCommit: (Float) -> Unit,
) {
    var local by remember(value) { mutableFloatStateOf(value) }
    Column(Modifier.padding(top = 6.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.bodyMedium, color = PP.Text)
            Text(display(local), style = NumberStyle.Small, color = PP.Grass)
        }
        Slider(
            value = local,
            onValueChange = { local = it },
            onValueChangeFinished = { onCommit(local) },
            valueRange = range,
            steps = steps,
            colors = SliderDefaults.colors(
                thumbColor = Color.White,
                activeTrackColor = PP.Grass,
                inactiveTrackColor = PP.CardHigh,
                activeTickColor = Color.Transparent,
                inactiveTickColor = Color.Transparent,
            ),
        )
    }
}
