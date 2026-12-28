package app.ferry.ui.screens

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import app.ferry.net.Pairing
import app.ferry.transfer.Phase
import app.ferry.transfer.PreflightResult
import app.ferry.transfer.formatBytes
import app.ferry.ui.components.GlassButton
import app.ferry.ui.components.Icon
import app.ferry.ui.components.IconGlyph
import app.ferry.ui.components.PillCta
import app.ferry.ui.components.QrCode
import app.ferry.ui.components.QrScanner
import app.ferry.ui.components.RockingPip
import app.ferry.ui.components.RoundGlassButton
import app.ferry.ui.components.glass
import app.ferry.ui.theme.Ferry
import app.ferry.ui.theme.Type

// ───────────────────────── Old phone: scan ─────────────────────────

@Composable
fun ScanScreen(onBack: () -> Unit, onScanned: (String) -> Boolean, onCode: (String) -> Boolean) {
    val context = LocalContext.current
    var granted by remember { mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    var torch by remember { mutableStateOf(false) }
    var typing by remember { mutableStateOf(false) }
    // First visit: ask for the camera straight away. Typing the code stays one tap away.
    androidx.compose.runtime.LaunchedEffect(Unit) { if (!granted) ask.launch(Manifest.permission.CAMERA) }

    Box(Modifier.fillMaxSize().drawBehind { drawRect(Color(0xFF050A0C)) }) {
        if (granted) QrScanner(onScanned, torch)
        // Dim everything except the viewfinder. One offscreen layer, drawn once per frame.
        val breathe = rememberInfiniteTransition(label = "breathe")
        val b = breathe.animateFloat(1f, 0.965f, infiniteRepeatable(tween(1200, easing = LinearEasing), RepeatMode.Reverse), label = "b")
        Box(
            Modifier.fillMaxSize()
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawRect(Color(0x8C04101A))
                    val side = 260.dp.toPx()
                    val topLeft = Offset((size.width - side) / 2, size.height * 0.27f)
                    drawRoundRect(Color.Black, topLeft, Size(side, side), CornerRadius(28.dp.toPx()), blendMode = BlendMode.Clear)
                },
        )
        Canvas(
            Modifier.fillMaxSize().graphicsLayer {
                scaleX = b.value; scaleY = b.value
                transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 0.27f + 130.dp.toPx() / size.height)
            },
        ) {
            val side = 260.dp.toPx()
            val l = (size.width - side) / 2
            val t = size.height * 0.27f
            val arm = 54.dp.toPx()
            val r = 24.dp.toPx()
            val st = Stroke(6.dp.toPx(), cap = StrokeCap.Round)
            fun corner(x: Float, y: Float, dx: Float, dy: Float) {
                val p = androidx.compose.ui.graphics.Path().apply {
                    moveTo(x, y + dy * arm)
                    lineTo(x, y + dy * r)
                    quadraticTo(x, y, x + dx * r, y)
                    lineTo(x + dx * arm, y)
                }
                drawPath(p, Ferry.Sunset, style = st)
            }
            corner(l, t, 1f, 1f); corner(l + side, t, -1f, 1f); corner(l, t + side, 1f, -1f); corner(l + side, t + side, -1f, -1f)
        }

        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                RoundGlassButton("Back", Icon.Back, onBack)
                if (granted) RoundGlassButton(if (torch) "Turn torch off" else "Turn torch on", Icon.Torch) { torch = !torch }
            }
            Spacer(Modifier.weight(1f))
            // Always white: the camera behind is dimmed in both themes, so theme colours would vanish in light.
            Text("Point at the code on your new phone", style = Type.Title.copy(color = Color.White), textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp))
            Spacer(Modifier.height(12.dp))
            Text("On the new phone, open Ferry and tap Receive.", style = Type.BodyMuted.copy(color = Color.White), textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(28.dp))
            if (!granted) {
                PillCta("Use the camera", Modifier.padding(horizontal = 8.dp)) { ask.launch(Manifest.permission.CAMERA) }
                Spacer(Modifier.height(12.dp))
            }
            GlassButton("Type the code instead", Modifier.padding(horizontal = 8.dp)) { typing = true }
            Spacer(Modifier.height(8.dp))
        }

        if (typing) TypeCodeSheet(onDismiss = { typing = false }, onCode = onCode)
    }
}

@Composable
private fun TypeCodeSheet(onDismiss: () -> Unit, onCode: (String) -> Boolean) {
    var text by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    Box(Modifier.fillMaxSize().drawBehind { drawRect(Color(0x99000000)) }.clickable(onClick = onDismiss, indication = null, interactionSource = null)) {
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().imePadding().padding(12.dp)
                .glass(RoundedCornerShape(32.dp), Ferry.GlassSolid.copy(alpha = 0.96f))
                .clickable(enabled = false) {}
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("Type the code", style = Type.Title)
            Text("It's under the QR code on your new phone. Both phones need to be on the same Wi‑Fi.", style = Type.BodyMuted)
            OutlinedTextField(
                value = text,
                onValueChange = { text = if (app.ferry.BuildConfig.DEBUG) it else it.take(12); error = null },
                singleLine = true,
                textStyle = Type.Words.copy(fontSize = 28.sp, letterSpacing = 4.sp),
                placeholder = { Text("7Q4K M2XP", style = Type.Words.copy(fontSize = 28.sp, color = Ferry.TextMuted.copy(alpha = 0.5f))) },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { if (!onCode(text)) error = "That doesn't look like a Ferry code. It's 8 letters and numbers." }),
                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Ferry.Sunset, unfocusedBorderColor = Ferry.GlassStroke, cursorColor = Ferry.Sunset),
                modifier = Modifier.fillMaxWidth(),
            )
            error?.let { Text(it, style = Type.Caption.copy(color = Ferry.Peach)) }
            PillCta("Connect", enabled = Pairing.normalizeCode(text) != null || (app.ferry.BuildConfig.DEBUG && text.trim().startsWith("ferry://"))) {
                if (!onCode(text)) error = "That doesn't look like a Ferry code."
            }
        }
    }
}

// ───────────────────────── New phone: show the code ─────────────────────────

@Composable
fun ReceiveScreen(listening: Phase.Listening?, preflight: PreflightResult?, onBack: () -> Unit) {
    val context = LocalContext.current
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RoundGlassButton("Back", Icon.Back, onBack)
            Spacer(Modifier.width(12.dp))
            Text("Receive", style = Type.Row.copy(fontSize = 26.sp))
        }

        // Pre-flight, in words. Ticks only where something is actually done.
        Column(Modifier.fillMaxWidth().glass(RoundedCornerShape(28.dp)).padding(horizontal = 20.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (preflight == null) {
                Text("Checking this phone…", style = Type.Row)
            } else {
                Text(if (preflight.problem == null) "This phone is ready" else "One thing first", style = Type.Row)
                CheckLine(preflight.installed && !preflight.hasExistingChats, if (app.ferry.transfer.Demo.on) "Demo mode is on" else if (preflight.installed) "${preflight.app.label} installed, not opened yet" else "${preflight.app.label} needs installing")
                CheckLine(true, "${formatBytes(preflight.freeBytes)} free")
                if (preflight.problem != null) Text(preflight.problem!!, style = Type.Caption.copy(color = Ferry.Peach))
            }
        }

        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Box(
                Modifier.size(250.dp).clip(RoundedCornerShape(36.dp)).drawBehind { drawRect(Color.White) }.padding(18.dp),
            ) {
                if (listening != null) QrCode(listening.qrPayload, Modifier.fillMaxSize())
            }
            // Just outside the card: a QR code needs clear space around it to scan reliably.
            RockingPip(70.dp, Modifier.align(Alignment.Center).offset(x = 160.dp, y = 140.dp))
        }
        Text("Open Ferry on your old phone and scan this code.", style = Type.Row.copy(fontSize = 19.sp), textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp))

        if (listening != null && listening.typedCode.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth().glass(RoundedCornerShape(24.dp)).padding(start = 20.dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Or type this code", style = Type.Caption)
                    Text(Pairing.displayCode(listening.typedCode), style = Type.Row.copy(fontSize = 20.sp, letterSpacing = 1.5.sp))
                }
                Box(
                    Modifier.height(44.dp).clip(RoundedCornerShape(22.dp)).glass(RoundedCornerShape(22.dp), Ferry.Veil)
                        .clickable {
                            context.getSystemService(ClipboardManager::class.java)
                                .setPrimaryClip(ClipData.newPlainText("Ferry code", listening.typedCode))
                        }.padding(horizontal = 18.dp),
                    contentAlignment = Alignment.Center,
                ) { Text("Copy", style = Type.Row.copy(fontSize = 16.sp)) }
            }
        }

        if (app.ferry.BuildConfig.DEBUG && listening != null) {
            // Test builds only: lets an emulator without a camera pair by pasting this link.
            androidx.compose.material3.TextButton(
                onClick = {
                    context.getSystemService(ClipboardManager::class.java)
                        .setPrimaryClip(ClipData.newPlainText("Ferry pairing link", listening.qrPayload))
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Copy pairing link (test build)", style = Type.Caption.copy(color = Ferry.Peach)) }
        }

        Column(Modifier.padding(horizontal = 12.dp)) {
            Text("Waiting for your old phone", style = Type.Row)
            Text("We'll start the moment it scans the code. Pip will wait.", style = Type.BodyMuted)
        }
    }
}

@Composable
private fun CheckLine(ok: Boolean, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconGlyph(if (ok) Icon.Check else Icon.Chevron, if (ok) Ferry.SeaGreen else Ferry.Sand, Modifier.size(18.dp))
        Spacer(Modifier.width(10.dp))
        Text(text, style = Type.Body.copy(fontSize = 15.sp))
    }
}
