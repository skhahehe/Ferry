package app.ferry.desktop

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.sin

/** The harbour at dusk: dusk glow, sea light and wave lines, drawn from cached shapes. */
@Composable
fun Harbour(content: @Composable BoxScope.() -> Unit) {
    Box(
        Modifier.fillMaxSize().drawWithCache {
            val w = size.width
            val h = size.height
            val big = maxOf(w, h)
            val sea = Brush.radialGradient(
                0f to Color(0x801FB7A6), 0.5f to Color(0x241F7FA8), 1f to Color(0x001F7FA8),
                center = Offset(0.15f * w, h), radius = 0.75f * big,
            )
            val dusk = Brush.radialGradient(
                0f to Color(0x80FF8A4C), 0.45f to Color(0x1AFF8A4C), 1f to Color(0x00FF8A4C),
                center = Offset(0.85f * w, 0.08f * h), radius = 0.6f * big,
            )
            val waveBrush = Brush.horizontalGradient(listOf(Ferry.SeaGreen, Color(0xFF4FB3FF)))
            val waves = (0 until 8).map { i ->
                val y = h * (0.72f + i * 0.035f)
                val amp = h * 0.018f
                Path().apply {
                    moveTo(-0.05f * w, y)
                    cubicTo(0.13f * w, y - amp, 0.31f * w, y + amp, 0.5f * w, y)
                    cubicTo(0.69f * w, y - amp, 0.87f * w, y - amp, 1.05f * w, y)
                } to (0.5f - i * 0.05f)
            }
            onDrawBehind {
                drawRect(Ferry.Ink)
                drawRect(sea)
                drawRect(dusk)
                waves.forEach { (p, a) -> drawPath(p, waveBrush, alpha = a, style = Stroke(1.6.dp.toPx(), cap = StrokeCap.Round)) }
            }
        },
        content = content,
    )
}

fun Modifier.glass(shape: Shape = RoundedCornerShape(26.dp), fill: Color = Ferry.GlassFill): Modifier =
    this.clip(shape).drawBehind {
        drawRect(fill)
        drawLine(Ferry.GlassHighlight, Offset(24f, 0.5f), Offset(size.width - 24f, 0.5f), 1.dp.toPx())
    }.border(1.dp, Ferry.GlassStroke, shape)

@Composable
fun GlassPanel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.glass().padding(22.dp), content = content)
}

@Composable
fun PillCta(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    Box(
        modifier
            .height(52.dp)
            .graphicsLayer { alpha = if (enabled) 1f else 0.45f; val s = if (hovered && enabled) 1.02f else 1f; scaleX = s; scaleY = s }
            .clip(CircleShape)
            .drawBehind { drawRect(Ferry.Sunset) }
            .hoverable(hover)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 28.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, style = Type.Button.copy(color = Ferry.OnSunset)) }
}

@Composable
fun GlassButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier.height(52.dp).glass(CircleShape, Color(0x1AFFFFFF)).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 24.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, style = Type.Button.copy(fontWeight = Type.Row.fontWeight)) }
}

/** A big coloured choice tile, as on the Android home screen. */
@Composable
fun ActionTile(title: String, subtitle: String, color: Color, on: Color, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    Column(
        modifier
            .graphicsLayer { val s = if (hovered) 1.015f else 1f; scaleX = s; scaleY = s }
            .clip(RoundedCornerShape(30.dp))
            .drawBehind { drawRect(color) }
            .hoverable(hover)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(24.dp),
    ) {
        Text(title, style = Type.Title.copy(color = on))
        Text(subtitle, style = Type.Body.copy(color = on))
    }
}

/** Headline with one peach word and a wavy sunset underline. */
@Composable
fun AccentHeadline(before: String, accent: String, after: String = "", style: TextStyle = Type.Hero, modifier: Modifier = Modifier) {
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val start = before.length
    val end = start + accent.trimEnd('.', ',', '!', '?').length
    Text(
        buildAnnotatedString {
            append(before)
            withStyle(SpanStyle(color = Ferry.Peach)) { append(accent) }
            append(after)
        },
        style = style,
        onTextLayout = { layout = it },
        modifier = modifier.drawBehind {
            val l = layout ?: return@drawBehind
            for (line in l.getLineForOffset(start)..l.getLineForOffset(end - 1)) {
                val a = maxOf(start, l.getLineStart(line))
                val b = minOf(end, l.getLineEnd(line, visibleEnd = true))
                if (b <= a) continue
                val x0 = l.getHorizontalPosition(a, true)
                val x1 = l.getHorizontalPosition(b, true)
                val y = l.getLineBaseline(line) + 8.dp.toPx()
                val amp = 2.5.dp.toPx()
                val step = 4.5.dp.toPx()
                val p = Path().apply {
                    moveTo(x0, y)
                    var x = x0
                    var up = true
                    while (x < x1) {
                        val nx = minOf(x + step, x1)
                        quadraticTo((x + nx) / 2, if (up) y - amp * 2 else y + amp * 2, nx, y)
                        x = nx; up = !up
                    }
                }
                drawPath(p, Ferry.Sunset, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round))
            }
        },
    )
}

/** Pip, the paper boat. */
@Composable
fun Pip(size: Dp, modifier: Modifier = Modifier) {
    Box(
        modifier.size(size).drawWithCache {
            val k = this.size.minDimension / 120f
            val sail1 = Path().apply { moveTo(58 * k, 10 * k); lineTo(58 * k, 72 * k); lineTo(24 * k, 72 * k); close() }
            val sail2 = Path().apply { moveTo(64 * k, 26 * k); lineTo(64 * k, 72 * k); lineTo(94 * k, 72 * k); close() }
            val hull = Path().apply {
                moveTo(10 * k, 76 * k); lineTo(110 * k, 76 * k); lineTo(94 * k, 104 * k)
                cubicTo(92 * k, 108 * k, 88 * k, 110 * k, 84 * k, 110 * k); lineTo(36 * k, 110 * k)
                cubicTo(32 * k, 110 * k, 28 * k, 108 * k, 26 * k, 104 * k); close()
            }
            val hullBrush = Brush.verticalGradient(listOf(Color(0xFFFFB27A), Color(0xFFFF7A3D)), 76 * k, 110 * k)
            val face = Color(0xFF2A0E00)
            onDrawBehind {
                drawPath(sail1, Color(0xFFF6F1E6))
                drawPath(sail2, Color(0xFFCDEFE3))
                drawPath(hull, hullBrush)
                drawRoundRect(face, Offset(44 * k, 84 * k), Size(6 * k, 9 * k), CornerRadius(3 * k))
                drawRoundRect(face, Offset(70 * k, 84 * k), Size(6 * k, 9 * k), CornerRadius(3 * k))
                drawLine(face, Offset(55 * k, 97 * k), Offset(65 * k, 97 * k), 3 * k, StrokeCap.Round)
            }
        },
    )
}

@Composable
fun RockingPip(size: Dp, modifier: Modifier = Modifier) {
    val t = rememberInfiniteTransition(label = "rock")
    val phase = t.animateFloat(0f, (2 * Math.PI).toFloat(), infiniteRepeatable(tween(2400, easing = LinearEasing), RepeatMode.Restart), label = "p")
    Pip(size, modifier.graphicsLayer {
        val s = sin(phase.value)
        rotationZ = s * 4f
        translationY = -abs(s) * 4f * density
        transformOrigin = TransformOrigin(0.5f, 0.9f)
    })
}

/** Progress as a sunset line on a faint track. [fraction] null = still working out the size. */
@Composable
fun ProgressLine(fraction: Float?, modifier: Modifier = Modifier) {
    val t = rememberInfiniteTransition(label = "indeterminate")
    val sweep = t.animateFloat(0f, 1f, infiniteRepeatable(tween(1400, easing = LinearEasing)), label = "s")
    Box(
        modifier.fillMaxWidth().height(6.dp).clip(CircleShape).drawBehind {
            drawRect(Color(0x1FFFFFFF))
            if (fraction != null) {
                drawRect(Ferry.Sunset, size = size.copy(width = size.width * fraction.coerceIn(0f, 1f)))
            } else {
                val x = (sweep.value * 1.4f - 0.4f) * size.width
                drawRect(Ferry.Sunset, topLeft = Offset(x, 0f), size = size.copy(width = size.width * 0.4f))
            }
        },
    )
}

@Composable
fun BackLink(onClick: () -> Unit) {
    Text("‹ Back", style = Type.Row.copy(color = Ferry.TextSoft), modifier = Modifier.clip(CircleShape).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 10.dp, vertical = 6.dp))
}
