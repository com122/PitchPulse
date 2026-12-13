package com.pitchpulse.app.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.pitchpulse.app.ui.theme.PP
import kotlinx.coroutines.delay

/** Physics-driven Apple spring curves inspired by modern Compose fluid-motion kits. */
object AppleSpring {
    val Fluid = spring<Float>(dampingRatio = 0.78f, stiffness = 360f)
    val Bouncy = spring<Float>(dampingRatio = 0.62f, stiffness = 460f)
    val Snappy = spring<Float>(dampingRatio = 0.85f, stiffness = 520f)
}

/**
 * Per-character rolling digit ticker (`number-flow` style): digits roll vertically
 * with spring physics when changed while punctuation stays anchored.
 */
@Composable
fun RollingNumberText(
    text: String,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
) {
    AnimatedContent(
        targetState = text,
        modifier = modifier,
        transitionSpec = {
            (slideInVertically(tween(200, easing = FastOutSlowInEasing)) { it / 3 } + fadeIn(tween(160))) togetherWith
                (slideOutVertically(tween(160)) { -it / 3 } + fadeOut(tween(120)))
        },
        label = "rollingNumber",
    ) { target ->
        Text(target, style = style, color = color, maxLines = 1)
    }
}

/** Tactile Apple spring press bounce without harsh ripple rectangle artifacts. */
fun Modifier.applePressBounce(
    enabled: Boolean = true,
    pressedScale: Float = 0.965f,
    onClick: () -> Unit,
): Modifier = composed {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) pressedScale else 1f,
        animationSpec = AppleSpring.Bouncy,
        label = "pressScale",
    )
    this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .clickable(
            interactionSource = interaction,
            indication = null,
            enabled = enabled,
            onClick = onClick,
        )
}

/** Animated radar / GPS lock pulse dot for live tracking cards. */
@Composable
fun RadarPulseDot(
    color: Color = PP.Grass,
    size: Dp = 18.dp,
    modifier: Modifier = Modifier,
) {
    val transition = rememberInfiniteTransition(label = "radarPulse")
    val progress by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1500, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "pulseProgress",
    )
    Canvas(modifier = modifier.size(size)) {
        val coreR = this.size.minDimension * 0.24f
        val maxR = this.size.minDimension * 0.49f
        val ringR = coreR + (maxR - coreR) * progress
        val ringAlpha = (1f - progress) * 0.65f
        drawCircle(
            color = color.copy(alpha = ringAlpha),
            radius = ringR,
            style = Stroke(width = 1.6.dp.toPx()),
        )
        drawCircle(color = color, radius = coreR)
    }
}

/** Subtle staggered spring reveal for cards entering the viewport. */
@Composable
fun StaggeredReveal(
    index: Int,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        delay((index.coerceIn(0, 6) * 35L))
        progress.animateTo(1f, animationSpec = AppleSpring.Fluid)
    }
    Box(
        modifier = modifier.graphicsLayer {
            val v = progress.value
            alpha = v.coerceIn(0f, 1f)
            translationY = (1f - v) * 14.dp.toPx()
        },
    ) {
        content()
    }
}
