package com.pitchpulse.app.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pitchpulse.app.R
import com.pitchpulse.app.ui.theme.NumberStyle
import com.pitchpulse.app.ui.theme.PP
import dev.chrisbanes.haze.HazeDefaults
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeChild

@Composable
fun SectionCard(
    modifier: Modifier = Modifier,
    title: String? = null,
    subtitle: String? = null,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = PP.Card),
        border = BorderStroke(0.5.dp, PP.Hairline),
    ) {
        Column(Modifier.padding(18.dp)) {
            if (title != null || trailing != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f, fill = false)) {
                        if (title != null) {
                            Text(
                                title,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = PP.Text,
                            )
                        }
                        if (subtitle != null) {
                            Spacer(Modifier.height(2.dp))
                            Text(subtitle, style = MaterialTheme.typography.labelSmall, color = PP.Muted)
                        }
                    }
                    if (trailing != null) {
                        Spacer(Modifier.width(8.dp))
                        trailing()
                    }
                }
                Spacer(Modifier.height(14.dp))
            }
            content()
        }
    }
}

/** Apple Fitness metric tile: muted label + large tabular number + unit. */
@Composable
fun StatTile(
    label: String,
    value: String,
    unit: String,
    modifier: Modifier = Modifier,
    accent: Color = PP.Text,
    containerColor: Color = PP.CardHigh,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = containerColor,
        border = BorderStroke(0.5.dp, PP.Hairline),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                if (accent != PP.Text) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(accent))
                }
                Text(label, style = MaterialTheme.typography.labelSmall, color = PP.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.Bottom) {
                Text(value, style = NumberStyle.Large.copy(fontSize = 23.sp), color = accent, maxLines = 1)
                if (unit.isNotBlank()) {
                    Text(
                        " $unit",
                        style = NumberStyle.Small.copy(fontSize = 11.sp),
                        color = PP.Muted,
                        modifier = Modifier.padding(bottom = 3.dp),
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
fun Tag(text: String, color: Color = PP.Grass) {
    Surface(
        shape = CircleShape,
        color = color.copy(alpha = 0.16f),
    ) {
        Text(
            text,
            color = color,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
            maxLines = 1,
        )
    }
}

/** Apple Liquid Glass translucent panel backed by Haze backdrop blur when [hazeState] is provided. */
@Composable
fun LiquidGlassSurface(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(24.dp),
    hazeState: HazeState? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val isDark = PP.isDark
    val bgTop = PP.GlassTop
    val bgBottom = PP.GlassBottom
    val rimTop = PP.GlassRimTop
    val rimBottom = PP.GlassRimBottom
    val bgBrush = remember(isDark, bgTop, bgBottom) { Brush.verticalGradient(listOf(bgTop, bgBottom)) }
    val rimBrush = remember(isDark, rimTop, rimBottom) { Brush.verticalGradient(listOf(rimTop, rimBottom)) }
    val hazeBg = PP.Background
    val hazeTint = PP.GlassTint
    val hazeStyle = remember(isDark, hazeBg, hazeTint) {
        HazeDefaults.style(
            backgroundColor = hazeBg,
            tint = hazeTint,
            blurRadius = 18.dp,
            noiseFactor = 0f,
        )
    }
    val elev = if (hazeState != null) (if (isDark) 14.dp else 10.dp) else 4.dp
    val base = modifier
        .shadow(
            elevation = elev,
            shape = shape,
            ambientColor = PP.GlassShadow,
            spotColor = PP.GlassShadow,
        )
        .clip(shape)
    val frosted = if (hazeState != null) {
        base.hazeChild(
            state = hazeState,
            shape = shape,
            style = hazeStyle,
        )
    } else {
        base
    }
    Box(
        modifier = frosted
            .background(bgBrush)
            .border(width = 0.9.dp, brush = rimBrush, shape = shape),
        content = content,
    )
}

/** Circular Liquid Glass icon button for floating overlays & iOS top bars with spring bounce. */
@Composable
fun GlassIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    LiquidGlassSurface(
        modifier = modifier
            .size(42.dp)
            .clip(CircleShape)
            .applePressBounce(enabled = enabled, pressedScale = 0.90f, onClick = onClick),
        shape = CircleShape,
    ) {
        Box(
            modifier = Modifier.size(42.dp),
            contentAlignment = Alignment.Center,
        ) {
            content()
        }
    }
}

/** iOS-style pill segmented control with spring-driven sliding glass capsule. */
@Composable
fun AppleSegmentedControl(
    items: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    accentColor: Color = PP.Text,
) {
    val trackShape = RoundedCornerShape(12.dp)
    val pillShape = RoundedCornerShape(9.dp)
    val count = items.size.coerceAtLeast(1)
    val safeIndex = selectedIndex.coerceIn(0, count - 1)

    BoxWithConstraints(
        modifier = modifier
            .clip(trackShape)
            .background(PP.SegmentTrack)
            .border(0.5.dp, PP.Hairline, trackShape)
            .padding(3.dp),
    ) {
        val slotWidth = maxWidth / count
        val indicatorFraction by animateFloatAsState(
            targetValue = safeIndex.toFloat(),
            animationSpec = spring(dampingRatio = 0.80f, stiffness = 450f),
            label = "segPillFraction",
        )

        Box(modifier = Modifier.matchParentSize()) {
            Box(
                modifier = Modifier
                    .width(slotWidth)
                    .fillMaxHeight()
                    .graphicsLayer {
                        translationX = indicatorFraction * size.width
                    }
                    .clip(pillShape)
                    .background(PP.SegmentPill)
                    .border(0.6.dp, PP.SegmentPillBorder, pillShape),
            )
        }

        Row(modifier = Modifier.fillMaxWidth()) {
            items.forEachIndexed { i, label ->
                val selected = i == safeIndex
                val labelColor by animateColorAsState(
                    targetValue = if (selected) accentColor else PP.Muted,
                    animationSpec = tween(180),
                    label = "segColor_$i",
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(pillShape)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { onSelect(i) },
                        )
                        .padding(vertical = 7.dp, horizontal = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        color = labelColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** Apple-style selectable pill chip with animated color & spring press bounce. */
@Composable
fun ApplePillChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accentColor: Color = PP.Grass,
) {
    val bg by animateColorAsState(
        targetValue = if (selected) accentColor.copy(alpha = 0.2f) else PP.CardHigh,
        animationSpec = tween(180),
        label = "chipBg",
    )
    val rim by animateColorAsState(
        targetValue = if (selected) accentColor.copy(alpha = 0.8f) else PP.Hairline,
        animationSpec = tween(180),
        label = "chipRim",
    )
    val fg by animateColorAsState(
        targetValue = if (selected) accentColor else PP.TextSecondary,
        animationSpec = tween(180),
        label = "chipFg",
    )
    Surface(
        modifier = modifier.clip(CircleShape).applePressBounce(pressedScale = 0.94f, onClick = onClick),
        shape = CircleShape,
        color = bg,
        border = BorderStroke(
            width = if (selected) 1.dp else 0.5.dp,
            color = rim,
        ),
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
        )
    }
}

/** Rounded PitchPulse brand emblem rendered from the high-res app logo asset. */
@Composable
fun PitchPulseLogo(
    size: Dp,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(size * 0.225f)
    Image(
        painter = painterResource(id = R.drawable.ic_app_logo),
        contentDescription = "PitchPulse",
        contentScale = ContentScale.Crop,
        modifier = modifier
            .size(size)
            .clip(shape)
            .border(0.5.dp, PP.Hairline, shape),
    )
}

/** iOS Large Title top header with optional leading badge, subtitle, and right-aligned action. */
@Composable
fun AppleSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (leading != null) {
                leading()
                Spacer(Modifier.width(12.dp))
            }
            Column(Modifier.weight(1f)) {
                if (subtitle != null) {
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.labelMedium,
                        color = PP.Grass,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(2.dp))
                }
                Text(
                    title,
                    style = MaterialTheme.typography.headlineLarge,
                    color = PP.Text,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(12.dp))
            trailing()
        }
    }
}

@Composable
fun HairlineDivider(modifier: Modifier = Modifier) {
    HorizontalDivider(modifier = modifier, thickness = 0.5.dp, color = PP.Hairline)
}
