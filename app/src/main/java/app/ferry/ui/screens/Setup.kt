package app.ferry.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.ferry.shizuku.ShizukuGate
import app.ferry.shizuku.ShizukuState
import app.ferry.ui.components.AccentHeadline
import app.ferry.ui.components.GlassRow
import app.ferry.ui.components.GlassSheet
import app.ferry.ui.components.Icon
import app.ferry.ui.components.IconGlyph
import app.ferry.ui.components.IconTile
import app.ferry.ui.components.PillCta
import app.ferry.ui.theme.Ferry
import app.ferry.ui.theme.Type

/** Shown on its own when Shizuku stops later on. */
@Composable
fun SetupScreen(shizuku: ShizukuState, onDone: () -> Unit) {
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(40.dp))
        SetupContent(shizuku)
        Spacer(Modifier.weight(1f))
        PillCta("Continue", Modifier.padding(horizontal = 8.dp, vertical = 20.dp), enabled = shizuku == ShizukuState.READY, onClick = onDone)
    }
}

@Composable
fun ColumnScope.SetupContent(shizuku: ShizukuState) {
    val context = LocalContext.current
    Column(Modifier.padding(horizontal = 12.dp)) {
        AccentHeadline("Give Ferry ", "the key.")
        Spacer(Modifier.height(14.dp))
        Text("Android keeps WhatsApp's folder locked. Shizuku, a free helper app, lets Ferry open it while you move.", style = Type.Body)
    }
    Spacer(Modifier.height(24.dp))
    val installed = shizuku != ShizukuState.NOT_INSTALLED
    val running = shizuku == ShizukuState.NEEDS_PERMISSION || shizuku == ShizukuState.READY
    val allowed = shizuku == ShizukuState.READY
    GlassSheet {
        GlassRow(
            "Install Shizuku", "Free, from Google Play",
            tile = { IconTile(Ferry.Blue, icon = Icon.Download) },
            onClick = if (!installed) ({ ShizukuGate.openShizukuApp(context) }) else null,
        ) { StepEnd(done = installed, action = "Get") { ShizukuGate.openShizukuApp(context) } }
        GlassRow(
            "Start Shizuku", "Uses wireless debugging, no computer or root",
            tile = { IconTile(Ferry.Sky, icon = Icon.Wifi) },
        ) { StepEnd(done = running, action = if (installed) "Open" else null) { ShizukuGate.openShizukuApp(context) } }
        GlassRow(
            "Allow Ferry", "Shizuku will ask once",
            tile = { IconTile(Ferry.Sand, Ferry.OnSand, icon = Icon.Key) },
            divider = false,
        ) { StepEnd(done = allowed, action = if (running) "Allow" else null) { ShizukuGate.requestPermission() } }
    }
    Spacer(Modifier.height(20.dp))
    Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.Top) {
        IconGlyph(Icon.Shield, Ferry.Foam, Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Text("Ferry only reads WhatsApp's folder, and lets go when you close the app.", style = Type.BodyMuted)
    }
    if (app.ferry.BuildConfig.DEBUG && !allowed) {
        androidx.compose.material3.TextButton(onClick = { app.ferry.transfer.Demo.turn(true) }) {
            Text("Use demo mode instead (test build)", style = Type.Caption.copy(color = Ferry.Peach))
        }
    }
}

/** A tick in a checklist means done. Otherwise the next action, as a small white button. */
@Composable
private fun StepEnd(done: Boolean, action: String?, onAction: () -> Unit) {
    when {
        done -> androidx.compose.foundation.layout.Box(
            Modifier.size(26.dp).clip(CircleShape).drawBehind { drawRect(Ferry.SeaGreen) },
            contentAlignment = Alignment.Center,
        ) { IconGlyph(Icon.Check, Ferry.OnSeaGreen, Modifier.size(16.dp)) }
        action != null -> androidx.compose.material3.TextButton(
            onClick = onAction,
            colors = androidx.compose.material3.ButtonDefaults.textButtonColors(containerColor = Ferry.Chip, contentColor = Ferry.OnChip),
        ) { Text(action, style = Type.Row.copy(color = Ferry.OnChip, fontSize = Type.Caption.fontSize * 1.1f)) }
    }
}
