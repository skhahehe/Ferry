package app.ferry.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.ferry.core.ScanResult
import app.ferry.core.WaApp
import app.ferry.transfer.Demo
import app.ferry.shizuku.ShizukuState
import app.ferry.transfer.formatBytes
import app.ferry.transfer.formatCount
import app.ferry.ui.components.GlassRow
import app.ferry.ui.components.Icon
import app.ferry.ui.components.IconGlyph
import app.ferry.ui.components.Pip
import app.ferry.ui.components.glass
import app.ferry.ui.theme.Ferry
import app.ferry.ui.theme.Type

@Composable
fun HomeScreen(
    shizuku: ShizukuState,
    apps: List<WaApp>,
    selected: WaApp,
    scan: ScanResult?,
    onSelect: (WaApp) -> Unit,
    onSend: () -> Unit,
    onReceive: () -> Unit,
    onSave: () -> Unit,
    onRestore: () -> Unit,
    onFixShizuku: () -> Unit,
    onSettings: () -> Unit,
) {
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(Modifier.fillMaxWidth().padding(start = 8.dp, top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Ferry", style = Type.Hero.copy(fontSize = 40.sp), modifier = Modifier.weight(1f))
            app.ferry.ui.components.RoundGlassButton("Settings", Icon.Settings, onSettings)
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 8.dp)) {
            Pip(60.dp)
            Spacer(Modifier.width(14.dp))
            Text("Hi! What are we\nmoving today?", style = Type.Row.copy(fontSize = 22.sp, lineHeight = 27.sp))
        }

        if (apps.size > 1) {
            Row(Modifier.fillMaxWidth().glass(RoundedCornerShape(26.dp)).padding(5.dp).selectableGroup()) {
                apps.forEach { app ->
                    val on = app == selected
                    Box(
                        Modifier
                            .weight(1f)
                            .height(44.dp)
                            .clip(CircleShape)
                            .drawBehind { if (on) drawRect(Ferry.Chip) }
                            .selectable(on, role = Role.RadioButton) { onSelect(app) },
                        contentAlignment = Alignment.Center,
                    ) { Text(app.label, style = Type.Row.copy(fontSize = 17.sp, color = if (on) Ferry.OnChip else Ferry.TextSoft)) }
                }
            }
        }

        Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.Bottom) {
            when {
                apps.isEmpty() -> Text("WhatsApp isn't installed on this phone.", style = Type.Body)
                scan == null -> Text(if (shizuku == ShizukuState.READY) "Looking at ${selected.label}…" else "Connect Shizuku to see your chats", style = Type.Body)
                !scan.exists -> Text("No ${selected.label} chats on this phone yet", style = Type.Body)
                else -> {
                    Text(formatBytes(scan.totalBytes), style = Type.Title.copy(fontSize = 34.sp))
                    Spacer(Modifier.width(10.dp))
                    Text("${formatCount(scan.fileCount)} files · chats and media", style = Type.BodyMuted, modifier = Modifier.padding(bottom = 4.dp))
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ActionTile("Send", "to your new phone", Ferry.SeaGreen, Ferry.OnSeaGreen, Icon.ArrowRight, Modifier.weight(1f), onSend)
                ActionTile("Receive", "on this phone", Ferry.HarbourBlue, Color.White, Icon.ArrowLeft, Modifier.weight(1f), onReceive)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ActionTile("Save to a drive", "USB, SD card or storage", Ferry.Sand, Ferry.OnSand, Icon.Drive, Modifier.weight(1f), onSave)
                ActionTile("Restore", "from a saved backup", Ferry.Sunset, Ferry.OnSunset, Icon.Restore, Modifier.weight(1f), onRestore)
            }
        }

        Box(Modifier.fillMaxWidth().glass(RoundedCornerShape(26.dp))) {
            if (Demo.on) {
                GlassRow("Demo mode is on", "Only dummy data moves. Make some in Settings.", divider = false, onClick = onSettings)
            } else if (shizuku == ShizukuState.READY) {
                GlassRow("Shizuku connected", "Ferry can open WhatsApp's folder", divider = false)
            } else {
                GlassRow("Shizuku isn't connected", "Tap to set it up again", divider = false, onClick = onFixShizuku) {
                    IconGlyph(Icon.Chevron, Ferry.TextSoft, Modifier.size(16.dp))
                }
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun ActionTile(title: String, subtitle: String, color: Color, on: Color, icon: Icon, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier
            .height(168.dp)
            .clip(RoundedCornerShape(30.dp))
            .drawBehind { drawRect(color) }
            .clickable(role = Role.Button, onClick = onClick)
            .padding(18.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        IconGlyph(icon, on, Modifier.size(30.dp))
        Column {
            Text(title, style = Type.Row.copy(fontSize = 21.sp, lineHeight = 24.sp, fontWeight = FontWeight.Bold, color = on))
            Text(subtitle, style = Type.Caption.copy(color = on))
        }
    }
}
