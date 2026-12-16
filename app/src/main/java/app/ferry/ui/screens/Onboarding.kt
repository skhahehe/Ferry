package app.ferry.ui.screens

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.ferry.shizuku.ShizukuState
import app.ferry.ui.components.AccentHeadline
import app.ferry.ui.components.Pip
import app.ferry.ui.components.PillCta
import app.ferry.ui.components.glass
import app.ferry.ui.theme.Ferry
import app.ferry.ui.theme.Type
import kotlinx.coroutines.launch

@Composable
fun OnboardingScreen(shizuku: ShizukuState, onDone: () -> Unit) {
    val pager = rememberPagerState { 3 }
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Box(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 24.dp), contentAlignment = Alignment.CenterEnd) {
            if (pager.currentPage < 2) {
                Text(
                    "Skip",
                    style = Type.Row.copy(color = Ferry.TextSoft),
                    modifier = Modifier.clickable(role = Role.Button) { scope.launch { pager.animateScrollToPage(2) } }.padding(12.dp),
                )
            }
        }
        HorizontalPager(pager, Modifier.weight(1f).fillMaxWidth(), beyondViewportPageCount = 1) { page ->
            when (page) {
                0 -> WelcomePage(pager, page)
                1 -> HowPage(pager, page)
                else -> Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) { SetupContent(shizuku) }
            }
        }
        StepProgress(pager.currentPage + 1, 3, Modifier.padding(horizontal = 28.dp, vertical = 16.dp))
        PillCta(
            text = if (pager.currentPage < 2) "Continue" else "Get started",
            enabled = pager.currentPage < 2 || shizuku == ShizukuState.READY,
            modifier = Modifier.padding(horizontal = 24.dp).padding(bottom = 20.dp),
        ) {
            if (pager.currentPage < 2) scope.launch { pager.animateScrollToPage(pager.currentPage + 1) } else onDone()
        }
    }
}

@Composable
fun StepProgress(step: Int, of: Int, modifier: Modifier = Modifier) {
    val fill by animateFloatAsState(step / of.toFloat(), spring(stiffness = 300f), label = "step")
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("$step / $of", style = Type.Section.copy(color = Ferry.TextSoft))
        Spacer(Modifier.width(14.dp))
        Box(
            Modifier.weight(1f).height(3.dp).clip(RoundedCornerShape(2.dp)).drawBehind {
                drawRect(Color(0x1FFFFFFF))
                drawRect(Ferry.Sunset, size = size.copy(width = size.width * fill))
            },
        )
    }
}

/** Cards drift a little faster than the page when swiping: a cheap parallax, transforms only. */
private fun Modifier.parallax(pager: PagerState, page: Int, factor: Float, rotation: Float) = graphicsLayer {
    val offset = (pager.currentPage - page) + pager.currentPageOffsetFraction
    translationX = -offset * size.width * (factor - 1f)
    rotationZ = rotation
}

@Composable
private fun WelcomePage(pager: PagerState, page: Int) {
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            FerryLogo(Modifier.size(72.dp))
            Spacer(Modifier.height(22.dp))
            Text("Hello,", style = Type.HeroXL)
            Text("Ferry", style = Type.HeroXL.copy(fontSize = 76.sp, lineHeight = 80.sp, color = Ferry.Peach))
        }
        GlassCard(Modifier.offset(x = 24.dp, y = 300.dp).width(196.dp).parallax(pager, page, 1.3f, -6f)) {
            Text("Your chats", style = Type.Row.copy(color = Color(0xFF8FE3C0)))
            Text("Every message", style = Type.Title.copy(fontSize = 26.sp))
            Text("photos, voice notes and stickers", style = Type.Caption)
        }
        Box(
            Modifier
                .align(Alignment.TopEnd)
                .offset(x = (-22).dp, y = 340.dp)
                .parallax(pager, page, 1.45f, 6f)
                .width(150.dp).height(190.dp)
                .clip(RoundedCornerShape(30.dp))
                .drawBehind { drawRect(Brush.linearGradient(listOf(Color(0xFFFFE7C7), Color(0xFFFFC59A), Color(0xFFFFA270)))) }
                .padding(18.dp),
        ) {
            Text("Meet Pip", style = Type.Row.copy(color = Color(0xFF3A1A05), fontWeight = FontWeight.Bold))
            Pip(100.dp, Modifier.align(Alignment.BottomCenter))
        }
        GlassCard(Modifier.offset(x = 46.dp, y = 490.dp).width(186.dp).parallax(pager, page, 1.2f, 3f)) {
            Text("No cloud.", style = Type.Title.copy(fontSize = 28.sp))
            Text("Phone to phone, directly.", style = Type.Caption)
        }
    }
}

@Composable
private fun HowPage(pager: PagerState, page: Int) {
    Column(Modifier.fillMaxSize().padding(horizontal = 28.dp)) {
        AccentHeadline("Phone to phone, ", "direct.")
        Spacer(Modifier.height(14.dp))
        Text("Show a code on the new phone, scan it with the old one. Your chats travel over Wi‑Fi, never through a server.", style = Type.Body)
        Box(Modifier.fillMaxWidth().weight(1f)) {
            Canvas(Modifier.fillMaxWidth().height(140.dp).offset(y = 40.dp)) {
                drawPath(
                    androidx.compose.ui.graphics.Path().apply {
                        moveTo(size.width * 0.18f, size.height * 0.85f)
                        cubicTo(size.width * 0.3f, 0f, size.width * 0.7f, 0f, size.width * 0.82f, size.height * 0.85f)
                    },
                    Ferry.Foam,
                    style = Stroke(3.dp.toPx(), cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 10.dp.toPx()))),
                )
            }
            Pip(84.dp, Modifier.align(Alignment.TopCenter).offset(y = 40.dp).parallax(pager, page, 1.15f, 0f))
            MiniPhone("Old phone", false, Modifier.align(Alignment.BottomStart).offset(y = (-24).dp).parallax(pager, page, 1.3f, -8f))
            MiniPhone("New phone", true, Modifier.align(Alignment.BottomEnd).offset(y = (-24).dp).parallax(pager, page, 1.3f, 8f))
        }
    }
}

@Composable
private fun MiniPhone(label: String, lit: Boolean, modifier: Modifier) {
    GlassCard(modifier.width(136.dp).height(170.dp), padding = 16) {
        Text(label, style = Type.Caption.copy(color = if (lit) Ferry.Foam else Ferry.TextMuted, fontWeight = FontWeight.SemiBold))
        val colors = if (lit) listOf(Color(0xFF4FB3FF), Ferry.SeaGreen, Color(0xFF4FB3FF), Ferry.Sunset) else List(4) { Color(0x2EFFFFFF) }
        listOf(0.8f, 0.6f, 0.7f, 0.5f).forEachIndexed { i, w ->
            Box(Modifier.fillMaxWidth(), contentAlignment = if (i % 2 == 0) Alignment.CenterStart else Alignment.CenterEnd) {
                Box(Modifier.fillMaxWidth(w).height(14.dp).clip(RoundedCornerShape(7.dp)).drawBehind { drawRect(colors[i]) })
            }
        }
    }
}

@Composable
fun GlassCard(modifier: Modifier = Modifier, padding: Int = 20, content: @Composable () -> Unit) {
    Column(
        modifier.glass(RoundedCornerShape(28.dp), Color(0x8C0A222C)).padding(padding.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) { content() }
}

@Composable
fun FerryLogo(modifier: Modifier) {
    Canvas(modifier) {
        drawCircle(Brush.linearGradient(listOf(Ferry.SeaGreen, Color(0xFF3B82F6), Ferry.Sunset), Offset.Zero, Offset(size.width, size.height)))
        val s = size.width / 72f
        val stroke = Stroke(5 * s, cap = StrokeCap.Round)
        drawPath(androidx.compose.ui.graphics.Path().apply { moveTo(18 * s, 42 * s); cubicTo(26 * s, 26 * s, 42 * s, 24 * s, 52 * s, 32 * s) }, Color.White, style = stroke)
        drawPath(androidx.compose.ui.graphics.Path().apply { moveTo(44 * s, 26 * s); lineTo(53 * s, 32 * s); lineTo(45 * s, 40 * s) }, Color.White, style = stroke)
    }
}
