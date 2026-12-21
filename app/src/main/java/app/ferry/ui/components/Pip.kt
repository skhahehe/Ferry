package app.ferry.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import kotlin.math.sin

/**
 * Pip, the little paper boat. Drawn from cached paths (built once per size), so drawing
 * it every frame of an animation is just a few path fills on the GPU.
 */
@Composable
fun Pip(size: Dp, modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(size)
            .semantics { contentDescription = "Pip, a little paper boat" }
            .drawWithCache {
                val k = this.size.minDimension / 120f
                fun p(block: Path.() -> Unit) = Path().apply(block)
                val sail1 = p { moveTo(58 * k, 10 * k); lineTo(58 * k, 72 * k); lineTo(24 * k, 72 * k); close() }
                val sail2 = p { moveTo(64 * k, 26 * k); lineTo(64 * k, 72 * k); lineTo(94 * k, 72 * k); close() }
                val hull = p {
                    moveTo(10 * k, 76 * k); lineTo(110 * k, 76 * k); lineTo(94 * k, 104 * k)
                    cubicTo(92 * k, 108 * k, 88 * k, 110 * k, 84 * k, 110 * k)
                    lineTo(36 * k, 110 * k)
                    cubicTo(32 * k, 110 * k, 28 * k, 108 * k, 26 * k, 104 * k); close()
                }
                val hullBrush = Brush.verticalGradient(listOf(Color(0xFFFFB27A), Color(0xFFFF7A3D)), 76 * k, 110 * k)
                val face = Color(0xFF2A0E00)
                // A faint outline keeps the pale sails visible on the light theme's pale water.
                val outline = androidx.compose.ui.graphics.drawscope.Stroke(1.6f * k, join = androidx.compose.ui.graphics.StrokeJoin.Round)
                val outlineColor = Color(0x33062530)
                onDrawBehind {
                    drawPath(sail1, Color(0xFFF6F1E6))
                    drawPath(sail2, Color(0xFFCDEFE3))
                    drawPath(sail1, outlineColor, style = outline)
                    drawPath(sail2, outlineColor, style = outline)
                    drawPath(hull, hullBrush)
                    drawRoundRect(face, Offset(44 * k, 84 * k), Size(6 * k, 9 * k), CornerRadius(3 * k))
                    drawRoundRect(face, Offset(70 * k, 84 * k), Size(6 * k, 9 * k), CornerRadius(3 * k))
                    drawLine(face, Offset(55 * k, 97 * k), Offset(65 * k, 97 * k), 3 * k, StrokeCap.Round)
                }
            },
    )
}

/** Pip gently rocking, as if waiting at the dock. Only the layer moves; nothing re-lays out. */
@Composable
fun RockingPip(size: Dp, modifier: Modifier = Modifier, amplitudeDeg: Float = 4f) {
    val t = rememberInfiniteTransition(label = "rock")
    val phase = t.animateFloat(0f, (2 * Math.PI).toFloat(), infiniteRepeatable(tween(2400, easing = LinearEasing), RepeatMode.Restart), label = "phase")
    Pip(
        size,
        modifier.graphicsLayer {
            val s = sin(phase.value)
            rotationZ = s * amplitudeDeg
            translationY = -kotlin.math.abs(s) * 4f * density
            transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 0.9f)
        },
    )
}

