package app.ferry.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import app.ferry.ui.theme.Ferry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The harbour scene, rendered ONCE into a bitmap, plus a pre-blurred copy at a quarter
 * of the size. Glass panels sample the blurred copy at their own position, which looks
 * the same as a live backdrop blur (the scene never moves) but costs one textured quad
 * per panel instead of a blur pass every frame. That's what keeps a Mali-G57 at 60–90 fps.
 */
@Immutable
class Backdrop(val sharp: ImageBitmap?, val blurred: ImageBitmap?, val blurScale: Int) {
    companion object {
        val Empty = Backdrop(null, null, 4)
    }
}

val LocalBackdrop = staticCompositionLocalOf { Backdrop.Empty }

private object BackdropCache {
    var key: Pair<IntSize, Boolean>? = null
    var value: Backdrop? = null
}

@Composable
fun HarbourBackground(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    var size by remember { mutableStateOf(IntSize.Zero) }
    val dark = Ferry.dark
    val backdrop by produceState(BackdropCache.value?.takeIf { BackdropCache.key?.second == dark } ?: Backdrop.Empty, size, dark) {
        if (size.width == 0 || size.height == 0) return@produceState
        val key = size to dark
        if (BackdropCache.key == key) { value = BackdropCache.value!!; return@produceState }
        value = withContext(Dispatchers.Default) { renderBackdrop(size.width, size.height, dark) }
        BackdropCache.key = key
        BackdropCache.value = value
    }
    Box(
        modifier
            .fillMaxSize()
            .onSizeChanged { size = it }
            .drawBehind { drawRect(Ferry.Ink) },
    ) {
        backdrop.sharp?.let {
            Image(it, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds, filterQuality = FilterQuality.Low)
        }
        CompositionLocalProvider(LocalBackdrop provides backdrop) { content() }
    }
}

/** Renders the background now, on this thread. Screenshot tests use it so glass has something to sample. */
internal fun warmBackdrop(w: Int, h: Int, dark: Boolean) {
    BackdropCache.value = renderBackdrop(w, h, dark)
    BackdropCache.key = IntSize(w, h) to dark
}

private fun renderBackdrop(w: Int, h: Int, dark: Boolean): Backdrop {
    val sharp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    drawScene(Canvas(sharp), w.toFloat(), h.toFloat(), dark)
    val scale = 4
    val small = Bitmap.createScaledBitmap(sharp, (w / scale).coerceAtLeast(1), (h / scale).coerceAtLeast(1), true)
    boxBlur(small, radius = 7, passes = 3)
    return Backdrop(sharp.asImageBitmap(), small.asImageBitmap(), scale)
}

/** Same scene as the mockups, in a 390×844 design space scaled to the screen. */
/** Dusk (dark): ink sea, sunset glow. Dawn (light): pale sky-water, soft peach sunrise. */
private fun drawScene(c: Canvas, w: Float, h: Float, dark: Boolean) {
    c.drawColor(if (dark) 0xFF04101A.toInt() else 0xFFEEF5F6.toInt())
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    val big = maxOf(w, h)
    val sea = if (dark) intArrayOf(0x801FB7A6.toInt(), 0x241F7FA8, 0x001F7FA8) else intArrayOf(0x5C5FD3C0, 0x1F7CC6E8, 0x007CC6E8)
    p.shader = RadialGradient(0.15f * w, h, 0.75f * big, sea, floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
    c.drawRect(0f, 0f, w, h, p)
    val glow = if (dark) intArrayOf(0x80FF8A4C.toInt(), 0x1AFF8A4C, 0x00FF8A4C) else intArrayOf(0x66FFB27A, 0x1FFFC59A, 0x00FFC59A)
    p.shader = RadialGradient(0.85f * w, 0.08f * h, 0.6f * big, glow, floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
    c.drawRect(0f, 0f, w, h, p)

    val sx = w / 390f
    val sy = h / 844f
    val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        shader = LinearGradient(0f, 0f, w, 0f, 0xFF3DDC97.toInt(), 0xFF4FB3FF.toInt(), Shader.TileMode.CLAMP)
    }
    fun wave(y: Float, amp: Float, alpha: Float, width: Float) {
        val path = Path().apply {
            moveTo(-20 * sx, y * sy)
            cubicTo(50 * sx, (y - amp) * sy, 120 * sx, (y + amp) * sy, 195 * sx, y * sy)
            cubicTo(270 * sx, (y - amp) * sy, 340 * sx, (y - amp) * sy, 410 * sx, y * sy)
        }
        line.alpha = (alpha * (if (dark) 255 else 190)).toInt()
        line.strokeWidth = width * sx
        c.drawPath(path, line)
    }
    for (i in 0 until 8) wave(600f + i * 30f, 16f, 0.55f - i * 0.05f, 1.6f)
    for (i in 0 until 3) wave(380f + i * 30f, -12f, 0.18f - i * 0.04f, 1.2f)
}

/** Separable box blur; three passes approximate a Gaussian. Runs once, off the main thread. */
private fun boxBlur(bmp: Bitmap, radius: Int, passes: Int) {
    val w = bmp.width
    val h = bmp.height
    val a = IntArray(w * h)
    val b = IntArray(w * h)
    bmp.getPixels(a, 0, w, 0, 0, w, h)
    repeat(passes) {
        blurLine(a, b, w, h, radius, horizontal = true)
        blurLine(b, a, w, h, radius, horizontal = false)
    }
    bmp.setPixels(a, 0, w, 0, 0, w, h)
}

private fun blurLine(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int, horizontal: Boolean) {
    val outer = if (horizontal) h else w
    val inner = if (horizontal) w else h
    val div = 2 * r + 1
    for (o in 0 until outer) {
        var sa = 0; var sr = 0; var sg = 0; var sb = 0
        fun idx(i: Int): Int {
            val c = i.coerceIn(0, inner - 1)
            return if (horizontal) o * w + c else c * w + o
        }
        for (i in -r..r) {
            val px = src[idx(i)]
            sa += px ushr 24; sr += (px shr 16) and 0xff; sg += (px shr 8) and 0xff; sb += px and 0xff
        }
        for (i in 0 until inner) {
            dst[idx(i)] = ((sa / div) shl 24) or ((sr / div) shl 16) or ((sg / div) shl 8) or (sb / div)
            val add = src[idx(i + r + 1)]
            val sub = src[idx(i - r)]
            sa += (add ushr 24) - (sub ushr 24)
            sr += ((add shr 16) and 0xff) - ((sub shr 16) and 0xff)
            sg += ((add shr 8) and 0xff) - ((sub shr 8) and 0xff)
            sb += (add and 0xff) - (sub and 0xff)
        }
    }
}

