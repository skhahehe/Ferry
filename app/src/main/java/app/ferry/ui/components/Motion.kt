package app.ferry.ui.components

import android.os.SystemClock
import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.ferry.transfer.Side
import app.ferry.transfer.TransferEngine
import app.ferry.ui.theme.Ferry
import app.ferry.ui.theme.Type
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sin

/*
 * Smoothness rules used everywhere in this file:
 *  - Animated values are read only inside graphicsLayer {} or draw lambdas, never in
 *    composition, so a running animation never recomposes or re-lays out anything.
 *  - Only transforms (translate, scale, rotate) animate. No blur, no shadows, no alpha
 *    on large layers, so nothing needs an offscreen buffer.
 *  - Paths are built once in drawWithCache and reused every frame.
 */

@Composable
fun rememberReducedMotion(): Boolean {
    val ctx = LocalContext.current
    val system = remember {
        Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }
    return system || app.ferry.settings.Prefs.reduceMotion
}

/** One pose of Pip in a keyframed flight, in dp and degrees. */
private data class Pose(
    val tx: Float = 0f, val ty: Float = 0f, val sx: Float = 1f, val sy: Float = 1f,
    val rotY: Float = 0f, val rotZ: Float = 0f,
)

private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t

private fun pose(frames: List<Pair<Float, Pose>>, t: Float): Pose {
    val i = frames.indexOfLast { it.first <= t }.coerceIn(0, frames.size - 2)
    val (t0, a) = frames[i]
    val (t1, b) = frames[i + 1]
    val f = ((t - t0) / (t1 - t0)).coerceIn(0f, 1f)
    return Pose(lerp(a.tx, b.tx, f), lerp(a.ty, b.ty, f), lerp(a.sx, b.sx, f), lerp(a.sy, b.sy, f), lerp(a.rotY, b.rotY, f), lerp(a.rotZ, b.rotZ, f))
}

/** Squash, pop toward you in 3D, then off the right edge. */
private val EXIT = listOf(
    0f to Pose(),
    0.22f to Pose(ty = 6f, sx = 1.12f, sy = 0.9f),
    0.45f to Pose(tx = 20f, ty = -60f, sx = 2.1f, sy = 2.1f, rotY = -24f, rotZ = -6f),
    1f to Pose(tx = 560f, ty = -120f, sx = 2.9f, sy = 2.9f, rotY = -38f, rotZ = -10f),
)

/** The mirror image: in from the left edge at the size and angle it left with, then lands. */
private val ENTER = listOf(
    0f to Pose(tx = -560f, ty = -120f, sx = 2.9f, sy = 2.9f, rotY = 38f, rotZ = 10f),
    0.5f to Pose(tx = -30f, ty = -60f, sx = 2.1f, sy = 2.1f, rotY = 20f, rotZ = 6f),
    0.8f to Pose(ty = 8f, sx = 1.1f, sy = 0.88f),
    1f to Pose(),
)

private val DROP = listOf(
    0f to Pose(ty = -140f),
    0.6f to Pose(ty = 8f),
    0.8f to Pose(ty = -4f),
    1f to Pose(),
)

private val ExitEasing: Easing = CubicBezierEasing(0.55f, 0f, 0.75f, 0.2f)
private val EnterEasing: Easing = CubicBezierEasing(0.2f, 0.75f, 0.3f, 1f)
private val DropEasing: Easing = CubicBezierEasing(0.3f, 0.7f, 0.3f, 1f)

/**
 * The "you're connected" moment. On the old phone Pip drops onto the wave, then pops
 * out of the screen toward the new phone; [onDeparting] fires as it leaves so the new
 * phone can time its entry. On the new phone Pip flies in when [arrivalAt] comes.
 * [onRevealText] gives 0..1 for the text under the scene.
 */
@Composable
fun HandoffStage(
    side: Side,
    arrivalAt: Long?,
    onDeparting: () -> Unit,
    reveal: Animatable<Float, *>,
    modifier: Modifier = Modifier,
) {
    val reduced = rememberReducedMotion()
    val line = remember { Animatable(0f) }
    val drop = remember { Animatable(if (side == Side.SENDER) 0f else 1f) }
    val exit = remember { Animatable(0f) }
    val enter = remember { Animatable(if (side == Side.RECEIVER) 0f else 1f) }
    val ripple = remember { Animatable(0f) }
    val departing by rememberUpdatedState(onDeparting)

    LaunchedEffect(Unit) {
        launch { delay(200); line.animateTo(1f, tween(700, easing = CubicBezierEasing(0.2f, 0.8f, 0.2f, 1f))) }
        if (side == Side.SENDER) {
            if (reduced) {
                drop.snapTo(1f); delay(1200); departing(); exit.snapTo(1f); reveal.animateTo(1f, tween(300)); return@LaunchedEffect
            }
            delay(600)
            drop.animateTo(1f, tween(600, easing = DropEasing))
            delay(700) // Pip sits on the wave for a beat
            departing()
            launch { ripple.snapTo(0f); ripple.animateTo(1f, tween(900, easing = LinearEasing)) }
            exit.animateTo(1f, tween(TransferEngine.PIP_EXIT_MS.toInt(), easing = ExitEasing))
            reveal.animateTo(1f, tween(500, easing = CubicBezierEasing(0.2f, 0.8f, 0.2f, 1f)))
        }
    }

    if (side == Side.RECEIVER) {
        LaunchedEffect(arrivalAt) {
            val shownAt = SystemClock.uptimeMillis()
            // Fly in when the old phone says Pip left; if that message never comes, go anyway.
            val target = arrivalAt ?: (shownAt + 3_500)
            delay((target - SystemClock.uptimeMillis()).coerceAtLeast(0))
            if (enter.value >= 1f) return@LaunchedEffect
            if (reduced) { enter.snapTo(1f); reveal.animateTo(1f, tween(300)); return@LaunchedEffect }
            launch { delay(650); ripple.snapTo(0f); ripple.animateTo(1f, tween(1000, easing = LinearEasing)) }
            enter.animateTo(1f, tween(TransferEngine.PIP_EXIT_MS.toInt(), easing = EnterEasing))
            reveal.animateTo(1f, tween(500, easing = CubicBezierEasing(0.2f, 0.8f, 0.2f, 1f)))
        }
    }

    val bob = rememberInfiniteTransition(label = "bob")
    val bobPhase = bob.animateFloat(0f, (2 * Math.PI).toFloat(), infiniteRepeatable(tween(2200, easing = LinearEasing), RepeatMode.Restart), label = "bobPhase")

    Box(modifier.fillMaxWidth().height(240.dp)) {
        // Dotted wave, drawn on progressively.
        Box(
            Modifier.fillMaxWidth().height(240.dp).drawWithCache {
                val sx = size.width / 390f
                val y = 170.dp.toPx()
                val path = Path().apply {
                    moveTo(-10 * sx, y)
                    cubicTo(70 * sx, y - 20 * sx, 130 * sx, y + 20 * sx, 195 * sx, y)
                    cubicTo(260 * sx, y - 20 * sx, 320 * sx, y - 20 * sx, 400 * sx, y)
                }
                val measure = PathMeasure().apply { setPath(path, false) }
                val len = measure.length
                val seg = Path()
                val dots = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 9.dp.toPx())))
                val rippleColor = Ferry.Foam
                onDrawBehind {
                    seg.reset()
                    measure.getSegment(0f, len * line.value, seg, true)
                    drawPath(seg, Ferry.TextSoft.copy(alpha = 0.45f), style = dots)
                    val r = ripple.value
                    if (r > 0f && r < 1f) {
                        val w = 88.dp.toPx() * (0.3f + 2.1f * r)
                        val h = 20.dp.toPx() * (0.3f + 2.1f * r)
                        drawOval(rippleColor.copy(alpha = 0.9f * (1 - r)), Offset(size.width / 2 - w / 2, y + 2.dp.toPx() - h / 2), Size(w, h), style = Stroke(2.dp.toPx()))
                    }
                }
            },
        )
        // Pip itself: one layer, transforms only.
        Pip(
            140.dp,
            Modifier
                .align(Alignment.TopCenter)
                .offset(y = 44.dp)
                .graphicsLayer {
                    val d = pose(DROP, drop.value)
                    val p = if (side == Side.SENDER) pose(EXIT, exit.value) else pose(ENTER, enter.value)
                    val settled = (side == Side.RECEIVER && enter.value >= 1f) || (side == Side.SENDER && drop.value >= 1f && exit.value == 0f)
                    val bobY = if (settled) -abs(sin(bobPhase.value)) * 5f else 0f
                    val bobR = if (settled) sin(bobPhase.value) * 3f else 0f
                    translationX = p.tx * density
                    translationY = (p.ty + d.ty + bobY) * density
                    scaleX = p.sx
                    scaleY = p.sy
                    rotationY = p.rotY
                    rotationZ = p.rotZ + bobR
                    cameraDistance = 8f * density
                    transformOrigin = TransformOrigin(0.5f, 0.8f)
                    alpha = if (side == Side.SENDER && drop.value == 0f) 0f else 1f
                },
        )
    }
}

/** Plain holder: written at layout time, read at draw time, never triggers recomposition. */
private class WidthHolder { var value = 1080f }

/**
 * Progress shown as a crossing: Pip sails from one phone to the other along a dashed
 * wave, leaving a solid sunset wake. [progress] is read only while drawing.
 */
@Composable
fun Crossing(progress: () -> Float, leftLabel: String, rightLabel: String, modifier: Modifier = Modifier) {
    val bob = rememberInfiniteTransition(label = "sail")
    val phase = bob.animateFloat(0f, (2 * Math.PI).toFloat(), infiniteRepeatable(tween(2200, easing = LinearEasing), RepeatMode.Restart), label = "sailPhase")
    val width = remember { WidthHolder() }
    Box(modifier.fillMaxWidth().height(200.dp).onSizeChanged { width.value = it.width.toFloat() }) {
        Box(
            Modifier.fillMaxWidth().height(200.dp).drawWithCache {
                val sx = size.width / 390f
                val y = 120.dp.toPx()
                val wave = Path().apply {
                    moveTo(30 * sx, y)
                    cubicTo(90 * sx, y - 20 * sx, 140 * sx, y + 20 * sx, 195 * sx, y)
                    cubicTo(250 * sx, y - 20 * sx, 300 * sx, y - 20 * sx, 360 * sx, y)
                }
                val measure = PathMeasure().apply { setPath(wave, false) }
                val len = measure.length
                val wake = Path()
                val dots = Stroke(2.dp.toPx(), cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 9.dp.toPx())))
                val solid = Stroke(3.dp.toPx(), cap = StrokeCap.Round)
                val phoneW = 28 * sx
                val phoneH = 48 * sx
                onDrawBehind {
                    drawPath(wave, Ferry.TextSoft.copy(alpha = 0.35f), style = dots)
                    wake.reset()
                    measure.getSegment(0f, len * progress().coerceIn(0f, 1f), wake, true)
                    drawPath(wake, Ferry.Sunset, style = solid)
                    // Two phones, drawn as outlines.
                    drawRoundRect(Ferry.TextSoft, Offset(16 * sx, 46.dp.toPx()), Size(phoneW, phoneH), CornerRadius(7 * sx), style = Stroke(2.dp.toPx()))
                    drawRoundRect(Ferry.Sunset.copy(alpha = 0.15f), Offset(size.width - 16 * sx - phoneW, 46.dp.toPx()), Size(phoneW, phoneH), CornerRadius(7 * sx))
                    drawRoundRect(Ferry.Peach, Offset(size.width - 16 * sx - phoneW, 46.dp.toPx()), Size(phoneW, phoneH), CornerRadius(7 * sx), style = Stroke(2.dp.toPx()))
                }
            },
        )
        Text(leftLabel, style = Type.Caption, modifier = Modifier.align(Alignment.TopStart).offset(x = 8.dp, y = 140.dp))
        Text(rightLabel, style = Type.Caption.copy(color = Ferry.Peach), modifier = Modifier.align(Alignment.TopEnd).offset(x = (-8).dp, y = 140.dp))
        Pip(
            64.dp,
            Modifier
                .offset(y = 62.dp)
                .graphicsLayer {
                    // 14..312 in the 390-wide design space, scaled to this screen's width.
                    val p = progress().coerceIn(0f, 1f)
                    translationX = (14f + p * 298f) * (width.value / 390f)
                    val s = sin(phase.value)
                    translationY = -abs(s) * 4f * density
                    rotationZ = s * 3f
                    transformOrigin = TransformOrigin(0.5f, 0.9f)
                },
        )
    }
}
