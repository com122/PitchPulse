package com.pitchpulse.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.sp
import com.pitchpulse.app.domain.algorithm.PitchMarkings
import com.pitchpulse.app.ui.theme.PP
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Apple Compass-inspired dark dial (north up) with the pitch drawn rotated to its bearing.
 * When [onBearingChange] is set, dragging around the dial rotates the pitch.
 */
@Composable
fun PitchCompass(
    markings: PitchMarkings,
    bearingDegrees: Float,
    modifier: Modifier = Modifier,
    showLabels: Boolean = true,
    onBearingChange: ((Float) -> Unit)? = null,
) {
    val measurer = rememberTextMeasurer()
    val callback = rememberUpdatedState(onBearingChange)
    val dragModifier = if (onBearingChange != null) {
        Modifier.pointerInput(Unit) {
            fun angleAt(p: Offset): Float {
                val cx = size.width / 2f
                val cy = size.height / 2f
                val deg = Math.toDegrees(atan2((p.x - cx).toDouble(), (cy - p.y).toDouble())).toFloat()
                return ((deg % 360f) + 360f) % 360f
            }
            detectDragGestures(
                onDragStart = { callback.value?.invoke(angleAt(it)) },
                onDrag = { change, _ -> callback.value?.invoke(angleAt(change.position)) },
            )
        }
    } else Modifier

    Canvas(modifier.aspectRatio(1f).then(dragModifier)) {
        val c = center
        val radius = min(size.width, size.height) / 2f * 0.92f
        drawCircle(Color(0xFF141416), radius, c)
        drawCircle(PP.Hairline, radius, c, style = Stroke(1.5f))
        drawCircle(Color(0xFF242428), radius * 0.68f, c, style = Stroke(1f))

        for (k in 0 until 72) {
            val a = Math.toRadians(k * 5.0)
            val cardinal = k % 18 == 0
            val major = k % 6 == 0
            val inner = radius * when {
                cardinal -> 0.85f
                major -> 0.89f
                else -> 0.94f
            }
            drawLine(
                color = when {
                    k == 0 -> PP.Red
                    cardinal -> PP.Text.copy(alpha = 0.85f)
                    major -> PP.Muted
                    else -> Color(0xFF3A3A3D)
                },
                start = Offset(c.x + inner * sin(a).toFloat(), c.y - inner * cos(a).toFloat()),
                end = Offset(c.x + radius * sin(a).toFloat(), c.y - radius * cos(a).toFloat()),
                strokeWidth = when {
                    cardinal -> 2.5f
                    major -> 1.6f
                    else -> 1f
                },
                cap = StrokeCap.Round,
            )
        }

        if (showLabels) {
            val style = TextStyle(
                color = PP.Muted,
                fontSize = 11.sp,
                fontFamily = FontFamily.SansSerif,
                fontWeight = FontWeight.Bold,
            )
            listOf("N" to 0.0, "E" to 90.0, "S" to 180.0, "W" to 270.0).forEach { (label, deg) ->
                val t = measurer.measure(label, if (label == "N") style.copy(color = PP.Red) else style)
                val a = Math.toRadians(deg)
                val r = radius * 0.74f
                drawText(
                    t,
                    topLeft = Offset(
                        c.x + r * sin(a).toFloat() - t.size.width / 2,
                        c.y - r * cos(a).toFloat() - t.size.height / 2,
                    ),
                )
            }
        }

        // Pitch: long axis along the bearing.
        val maxLen = radius * 1.12f
        val scale = min(maxLen / markings.length, maxLen / markings.width)
        val w = markings.length * scale
        val h = markings.width * scale
        rotate(bearingDegrees - 90f, c) {
            val rect = Rect(c.x - w / 2, c.y - h / 2, c.x + w / 2, c.y + h / 2)
            drawGrass(rect, 6, bg = Color.Transparent)
            drawPitchMarkings(rect, markings, Color.White.copy(alpha = 0.85f), 1.4f)
            drawLine(
                PP.Amber,
                Offset(rect.right, c.y),
                Offset(rect.right + radius * 0.14f, c.y),
                strokeWidth = 3.5f,
                cap = StrokeCap.Round,
            )
        }
        val a = Math.toRadians(bearingDegrees.toDouble())
        val dotCenter = Offset(c.x + radius * 0.94f * sin(a).toFloat(), c.y - radius * 0.94f * cos(a).toFloat())
        drawCircle(PP.Amber, 6f, dotCenter)
        drawCircle(Color.Black, 2.5f, dotCenter)
    }
}
