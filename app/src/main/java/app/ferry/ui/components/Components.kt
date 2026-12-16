package app.ferry.ui.components

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import app.ferry.ui.theme.Ferry
import app.ferry.ui.theme.Type

/** Set from Settings › Reduce transparency (or automatically before the backdrop is ready). */
object GlassPrefs {
    var reduceTransparency by mutableStateOf(false)
}

/**
 * Frosted glass: samples the pre-blurred backdrop at this element's screen position.
 * Reading the position only inside the draw lambda means moving or scrolling redraws
 * the panel without recomposing it.
 */
fun Modifier.glass(shape: Shape = RoundedCornerShape(30.dp), tint: Color = Ferry.GlassFill): Modifier = composed {
    val backdrop = LocalBackdrop.current
    val pos = remember { PositionHolder() }
    this
        .onGloballyPositioned { pos.value = it.positionInRoot() }
        .clip(shape)
        .drawBehind {
            val img = backdrop.blurred
            if (img != null && !GlassPrefs.reduceTransparency) {
                val s = backdrop.blurScale
                val p = pos.value
                drawImage(
                    img,
                    srcOffset = IntOffset((p.x / s).toInt().coerceAtLeast(0), (p.y / s).toInt().coerceAtLeast(0)),
                    srcSize = IntSize(
                        (size.width / s).toInt().coerceIn(1, img.width),
                        (size.height / s).toInt().coerceIn(1, img.height),
                    ),
                    dstSize = IntSize(size.width.toInt(), size.height.toInt()),
                    filterQuality = FilterQuality.Low,
                )
                drawRect(tint)
            } else {
                drawRect(Ferry.GlassSolid)
            }
            drawLine(Ferry.GlassHighlight, Offset(24f, 0.5f), Offset(size.width - 24f, 0.5f), 1.dp.toPx())
        }
        .border(1.dp, Ferry.GlassStroke, shape)
}

/** Holds a position in a snapshot state so only the draw phase reads it. */
private class PositionHolder {
    var value by mutableStateOf(Offset.Zero)
}

@Composable
fun GlassSheet(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth().glass().padding(vertical = 6.dp), content = content)
}

/** A row in a glass sheet: icon tile, words, and something on the right. */
@Composable
fun GlassRow(
    title: String,
    subtitle: String? = null,
    tile: (@Composable () -> Unit)? = null,
    divider: Boolean = true,
    onClick: (() -> Unit)? = null,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (tile != null) { tile(); Spacer(Modifier.width(16.dp)) }
        Row(
            Modifier
                .weight(1f)
                .heightIn(min = 64.dp)
                .drawBehind { if (divider) drawLine(Ferry.Hairline, Offset(0f, size.height), Offset(size.width + 20.dp.toPx(), size.height), 1.dp.toPx()) },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).padding(vertical = 12.dp)) {
                Text(title, style = Type.Row)
                if (subtitle != null) Text(subtitle, style = Type.Caption)
            }
            trailing()
        }
    }
}

/** Squircle icon tile. The icon draws itself in [on] colour. */
@Composable
fun IconTile(color: Color, on: Color = Color.White, size: Dp = 42.dp, icon: Icon) {
    Box(
        Modifier
            .size(size)
            .clip(RoundedCornerShape(14.dp))
            .drawBehind { drawRect(color) },
        contentAlignment = Alignment.Center,
    ) { IconGlyph(icon, on, Modifier.size(size * 0.5f)) }
}

/** The one main button on a screen. Always sunset. Springs down a little when pressed. */
@Composable
fun PillCta(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val haptics = LocalHapticFeedback.current
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.97f else 1f, spring(dampingRatio = 0.6f, stiffness = 600f), label = "press")
    Box(
        modifier
            .fillMaxWidth()
            .height(60.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale; alpha = if (enabled) 1f else 0.45f }
            .clip(CircleShape)
            .drawBehind { drawRect(Ferry.Sunset) }
            .clickable(source, indication = null, enabled = enabled, role = Role.Button) {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            },
        contentAlignment = Alignment.Center,
    ) { Text(text, style = Type.Button.copy(color = Ferry.OnSunset)) }
}

/** Secondary: translucent, never competes with the main button. */
@Composable
fun GlassButton(text: String, modifier: Modifier = Modifier, height: Dp = 60.dp, onClick: () -> Unit) {
    Box(
        modifier
            .fillMaxWidth()
            .height(height)
            .glass(CircleShape, Color(0x14FFFFFF))
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(text, style = Type.Body.copy(color = Ferry.Text, fontSize = Type.Button.fontSize * 0.9f)) }
}

@Composable
fun RoundGlassButton(label: String, icon: Icon, onClick: () -> Unit) {
    Box(
        Modifier
            .size(48.dp)
            .glass(CircleShape, Color(0x8C0A222C))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { IconGlyph(icon, Color.White, Modifier.size(22.dp)) }
}

/** Headline with one accent word in peach and a wavy sunset underline drawn under it. */
@Composable
fun AccentHeadline(before: String, accent: String, after: String = "", style: TextStyle = Type.Hero, modifier: Modifier = Modifier) {
    var layout by remember { mutableStateOf<androidx.compose.ui.text.TextLayoutResult?>(null) }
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
            if (end <= start) return@drawBehind
            val amp = 2.5.dp.toPx()
            val wave = 9.dp.toPx()
            val width = 3.dp.toPx()
            for (line in l.getLineForOffset(start)..l.getLineForOffset(end - 1)) {
                val a = maxOf(start, l.getLineStart(line))
                val b = minOf(end, l.getLineEnd(line, visibleEnd = true))
                if (b <= a) continue
                val x0 = l.getHorizontalPosition(a, true)
                val x1 = l.getHorizontalPosition(b, true)
                val y = l.getLineBaseline(line) + 8.dp.toPx()
                val path = Path().apply {
                    moveTo(x0, y)
                    var x = x0
                    var up = true
                    while (x < x1) {
                        val nx = minOf(x + wave / 2, x1)
                        quadraticTo((x + nx) / 2, if (up) y - amp * 2 else y + amp * 2, nx, y)
                        x = nx; up = !up
                    }
                }
                drawPath(path, Ferry.Sunset, style = Stroke(width, cap = StrokeCap.Round))
            }
        },
    )
}

@Composable
fun ScreenPadding(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.padding(PaddingValues(horizontal = 16.dp)), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
}

// ───────────── Icons: drawn as strokes so they stay crisp and cost nothing to load ─────────────

enum class Icon { Back, Settings, Torch, ArrowRight, ArrowLeft, Drive, Restore, Chat, Box, Doc, Download, Wifi, Key, Check, Chevron, Shield }

@Composable
fun IconGlyph(icon: Icon, color: Color, modifier: Modifier = Modifier) {
    Box(
        modifier.drawWithCache {
            val s = size.minDimension / 24f
            val stroke = Stroke(width = 2.3f * s, cap = StrokeCap.Round, join = StrokeJoin.Round)
            val path = Path().apply { iconPath(icon, s) }
            onDrawBehind { drawPath(path, color, style = stroke) }
        },
    )
}

private fun Path.iconPath(icon: Icon, s: Float) {
    fun m(x: Float, y: Float) = moveTo(x * s, y * s)
    fun l(x: Float, y: Float) = lineTo(x * s, y * s)
    fun c(x1: Float, y1: Float, x2: Float, y2: Float, x: Float, y: Float) = cubicTo(x1 * s, y1 * s, x2 * s, y2 * s, x * s, y * s)
    when (icon) {
        Icon.Back -> { m(15f, 6f); l(9f, 12f); l(15f, 18f) }
        Icon.Chevron -> { m(9f, 6f); l(15f, 12f); l(9f, 18f) }
        Icon.ArrowRight -> { m(4f, 12f); l(18f, 12f); m(13f, 6f); l(19f, 12f); l(13f, 18f) }
        Icon.ArrowLeft -> { m(20f, 12f); l(6f, 12f); m(11f, 6f); l(5f, 12f); l(11f, 18f) }
        Icon.Check -> { m(5f, 12.5f); l(10f, 17.5f); l(19f, 7f) }
        Icon.Torch -> { m(8f, 2f); l(16f, 2f); l(15f, 8f); l(9f, 8f); close(); m(9f, 8f); l(10f, 21f); l(14f, 21f); l(15f, 8f) }
        Icon.Drive -> { m(7f, 2f); l(17f, 2f); l(17f, 9f); l(7f, 9f); close(); m(5f, 12f); c(5f, 10f, 6f, 9f, 8f, 9f); l(16f, 9f); c(18f, 9f, 19f, 10f, 19f, 12f); l(19f, 19f); c(19f, 21f, 18f, 22f, 16f, 22f); l(8f, 22f); c(6f, 22f, 5f, 21f, 5f, 19f); close() }
        Icon.Restore -> { m(4f, 12f); c(4f, 7.5f, 7.6f, 4f, 12f, 4f); c(16.4f, 4f, 20f, 7.6f, 20f, 12f); c(20f, 16.4f, 16.4f, 20f, 12f, 20f); c(9f, 20f, 6.5f, 18.5f, 5f, 16f); m(4f, 4f); l(4f, 9f); l(9f, 9f) }
        Icon.Chat -> { m(4f, 5f); l(20f, 5f); l(20f, 16f); l(10f, 16f); l(6f, 20f); l(6f, 16f); l(4f, 16f); close() }
        Icon.Box -> { m(18f, 12f); c(18f, 9f, 15.5f, 6f, 12f, 6f); c(8.5f, 6f, 6f, 9f, 6f, 12f); close(); m(6f, 12f); l(6f, 18f); l(18f, 18f); l(18f, 12f) }
        Icon.Doc -> { m(7f, 3f); l(15f, 3f); l(19f, 7f); l(19f, 21f); l(7f, 21f); close(); m(10f, 12f); l(16f, 12f); m(10f, 16f); l(16f, 16f) }
        Icon.Download -> { m(12f, 4f); l(12f, 15f); m(7f, 10f); l(12f, 15f); l(17f, 10f); m(5f, 20f); l(19f, 20f) }
        Icon.Wifi -> { m(3f, 9f); c(8f, 4f, 16f, 4f, 21f, 9f); m(6f, 13f); c(9.5f, 10f, 14.5f, 10f, 18f, 13f); m(11.9f, 17f); l(12.1f, 17f) }
        Icon.Key -> { m(12f, 15f); c(12f, 17.2f, 10.2f, 19f, 8f, 19f); c(5.8f, 19f, 4f, 17.2f, 4f, 15f); c(4f, 12.8f, 5.8f, 11f, 8f, 11f); c(10.2f, 11f, 12f, 12.8f, 12f, 15f); close(); m(11f, 12f); l(20f, 3f); m(16f, 7f); l(19f, 10f) }
        Icon.Settings -> { m(12f, 2f); l(12f, 5f); m(12f, 19f); l(12f, 22f); m(2f, 12f); l(5f, 12f); m(19f, 12f); l(22f, 12f); m(4.9f, 4.9f); l(7f, 7f); m(17f, 17f); l(19.1f, 19.1f); m(4.9f, 19.1f); l(7f, 17f); m(17f, 7f); l(19.1f, 4.9f); m(15f, 12f); c(15f, 13.7f, 13.7f, 15f, 12f, 15f); c(10.3f, 15f, 9f, 13.7f, 9f, 12f); c(9f, 10.3f, 10.3f, 9f, 12f, 9f); c(13.7f, 9f, 15f, 10.3f, 15f, 12f) }
        Icon.Shield -> { m(12f, 3f); l(20f, 6f); l(20f, 12f); c(20f, 16.5f, 16.5f, 20f, 12f, 21f); c(7.5f, 20f, 4f, 16.5f, 4f, 12f); l(4f, 6f); close() }
    }
}
