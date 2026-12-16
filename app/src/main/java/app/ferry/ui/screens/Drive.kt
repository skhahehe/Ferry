package app.ferry.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.ferry.core.ScanResult
import app.ferry.core.WaApp
import app.ferry.transfer.formatBytes
import app.ferry.transfer.formatCount
import app.ferry.ui.BackupChoice
import app.ferry.ui.DriveChoice
import app.ferry.ui.components.AccentHeadline
import app.ferry.ui.components.GlassRow
import app.ferry.ui.components.GlassSheet
import app.ferry.ui.components.Icon
import app.ferry.ui.components.IconGlyph
import app.ferry.ui.components.IconTile
import app.ferry.ui.components.Pip
import app.ferry.ui.components.PillCta
import app.ferry.ui.components.RoundGlassButton
import app.ferry.ui.theme.Ferry
import app.ferry.ui.theme.Type

private const val FAT32_LIMIT = 3_900L * 1024 * 1024

@Composable
fun SaveDriveScreen(
    app: WaApp,
    scan: ScanResult?,
    drive: DriveChoice?,
    gzip: Boolean,
    onGzip: (Boolean) -> Unit,
    onPicked: (Uri) -> Unit,
    onSave: () -> Unit,
    onBack: () -> Unit,
) {
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { it?.let(onPicked) }
    val total = scan?.totalBytes ?: 0
    Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(16.dp)) {
        RoundGlassButton("Back", Icon.Back, onBack)
        Spacer(Modifier.height(20.dp))
        Column(Modifier.padding(horizontal = 8.dp)) {
            AccentHeadline("Save to a ", "drive")
            Spacer(Modifier.height(8.dp))
            Text("For when you're wiping this phone before the new one arrives.", style = Type.BodyMuted)
        }
        Spacer(Modifier.height(20.dp))
        GlassSheet {
            Text("Saving to", style = Type.Section, modifier = Modifier.padding(start = 20.dp, top = 10.dp))
            GlassRow(
                drive?.label ?: "Choose a drive or folder",
                drive?.freeBytes?.let { "${formatBytes(it)} free" } ?: "USB drive, SD card or this phone",
                tile = { IconTile(Ferry.Sand, Ferry.OnSand, icon = Icon.Drive) },
                divider = false,
            ) {
                TextButton(onClick = { pick.launch(null) }) { Text(if (drive == null) "Choose" else "Change", style = Type.Row.copy(fontSize = 15.sp)) }
            }
            if (total > FAT32_LIMIT) {
                Text(
                    "If this drive can't hold files over 4 GB, Ferry saves the backup in ${(total / FAT32_LIMIT) + 1} parts. Nothing else changes.",
                    style = Type.Caption.copy(color = Color(0xFFFFE2B0)),
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp).fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .drawBehind { drawRect(Color(0x1FF2C94C)) }
                        .padding(14.dp),
                )
            }
            Spacer(Modifier.height(6.dp))
            Text("What goes in", style = Type.Section, modifier = Modifier.padding(start = 20.dp, top = 10.dp))
            GlassRow("Chats and media", tile = { IconTile(Ferry.SeaGreen, Ferry.OnSeaGreen, icon = Icon.Chat) }) {
                Text(scan?.let { formatBytes(it.totalBytes) } ?: "…", style = Type.Body)
            }
            GlassRow("Ferry, to install offline", tile = { IconTile(Ferry.Sky, icon = Icon.Box) }) { Text("the app", style = Type.Body) }
            GlassRow("Restore guide", tile = { IconTile(Ferry.Blue, icon = Icon.Doc) }) { Text("plain text", style = Type.Body) }
            GlassRow("Compress", "Slower. Photos and videos barely shrink.", divider = false) {
                Switch(
                    gzip, onGzip,
                    colors = SwitchDefaults.colors(checkedTrackColor = Ferry.SeaGreen, checkedThumbColor = Color.White, uncheckedTrackColor = Color(0x1FFFFFFF), uncheckedThumbColor = Color.White, uncheckedBorderColor = Ferry.GlassStroke),
                )
            }
        }
        Spacer(Modifier.height(16.dp))
        if (drive?.freeBytes != null && scan != null && drive.freeBytes < scan.totalBytes + 64L * 1024 * 1024) {
            Text("That drive needs ${formatBytes(scan.totalBytes - drive.freeBytes)} more free space.", style = Type.Body.copy(color = Ferry.Peach), modifier = Modifier.padding(horizontal = 12.dp))
            Spacer(Modifier.height(12.dp))
        }
        Spacer(Modifier.weight(1f))
        PillCta(
            if (scan != null) "Save ${formatBytes(scan.totalBytes)}" else "Save backup",
            Modifier.padding(horizontal = 8.dp),
            enabled = drive != null && scan?.exists == true,
            onClick = onSave,
        )
        Spacer(Modifier.height(12.dp))
        Text("We'll close ${app.label} while we copy, so nothing changes mid-save.", style = Type.Caption, modifier = Modifier.padding(horizontal = 12.dp))
    }
}

@Composable
fun RestoreScreen(choice: BackupChoice?, onPicked: (Uri) -> Unit, onRestore: () -> Unit, onBack: () -> Unit, message: String?) {
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { it?.let(onPicked) }
    Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(16.dp)) {
        RoundGlassButton("Back", Icon.Back, onBack)
        Spacer(Modifier.height(20.dp))
        if (choice == null) {
            Column(Modifier.padding(horizontal = 8.dp)) {
                AccentHeadline("Restore from a ", "drive")
                Spacer(Modifier.height(8.dp))
                Text("Plug in the drive, then pick the folder named Ferry_Backup_ and a date.", style = Type.BodyMuted)
                message?.let { Spacer(Modifier.height(12.dp)); Text(it, style = Type.Body.copy(color = Ferry.Peach)) }
            }
            Spacer(Modifier.weight(1f))
            PillCta("Find my backup", Modifier.padding(horizontal = 8.dp)) { pick.launch(null) }
            return@Column
        }

        val info = choice.info
        val pf = choice.preflight
        Column(Modifier.padding(horizontal = 8.dp)) {
            AccentHeadline("Welcome ", "back.")
            Spacer(Modifier.height(8.dp))
            Text("We found a backup on your drive.", style = Type.BodyMuted)
        }
        Spacer(Modifier.height(20.dp))
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp)
                .graphicsLayer { rotationZ = -2f }
                .clip(RoundedCornerShape(30.dp))
                .drawBehind { drawRect(Brush.linearGradient(listOf(Color(0xFFCFF7E6), Color(0xFFA6DDF5)))) }
                .padding(20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Pip(64.dp)
            Spacer(Modifier.width(14.dp))
            Column {
                val date = java.text.SimpleDateFormat("d MMM yyyy", java.util.Locale.getDefault()).format(java.util.Date(info.createdAtMillis))
                Text("Backup from $date", style = Type.Row.copy(fontSize = 20.sp, color = Color(0xFF062530)))
                Text(
                    "${formatBytes(info.totalBytes)} · ${formatCount(info.fileCount)} files" + if (info.parts.size > 1) " · ${info.parts.size} parts" else "",
                    style = Type.Caption.copy(color = Color(0xFF062530), fontSize = 15.sp),
                )
            }
        }
        Spacer(Modifier.height(24.dp))
        GlassSheet {
            Text("Before we start", style = Type.Section, modifier = Modifier.padding(start = 20.dp, top = 10.dp))
            if (pf == null) {
                GlassRow("Checking this phone…", divider = false)
            } else {
                CheckRow(pf.installed && !pf.hasExistingChats, if (pf.installed) "${pf.app.label} is installed" else "${pf.app.label} isn't installed",
                    if (pf.hasExistingChats) "It was already opened. Clear its storage first." else if (pf.installed) "And not opened yet, which is right" else "Install it, but don't open it", Ferry.Blue, Icon.Chat)
                CheckRow(pf.enoughSpace, if (pf.enoughSpace) "Enough space" else "Not enough space",
                    "${formatBytes(pf.freeBytes)} free, needs ${formatBytes(pf.neededBytes ?: 0)}", Ferry.Sky, Icon.Box)
                CheckRow(!pf.hasExistingChats, "No old chats here", "Nothing will be overwritten", Ferry.Sunset, Icon.Restore, last = true)
            }
        }
        Spacer(Modifier.height(16.dp))
        Text("Ferry checks every file as it copies, and changes nothing if anything doesn't match.", style = Type.BodyMuted, modifier = Modifier.padding(horizontal = 12.dp))
        Spacer(Modifier.weight(1f))
        Spacer(Modifier.height(16.dp))
        PillCta("Restore my chats", Modifier.padding(horizontal = 8.dp), enabled = pf?.ready == true, onClick = onRestore)
    }
}

@Composable
private fun CheckRow(ok: Boolean, title: String, subtitle: String, color: Color, icon: Icon, last: Boolean = false) {
    GlassRow(title, subtitle, tile = { IconTile(color, if (color == Ferry.Sunset) Ferry.OnSunset else Color.White, icon = icon) }, divider = !last) {
        Box(
            Modifier.size(24.dp).clip(RoundedCornerShape(12.dp)).drawBehind { drawRect(if (ok) Ferry.SeaGreen else Ferry.Sand) },
            contentAlignment = Alignment.Center,
        ) { IconGlyph(if (ok) Icon.Check else Icon.Chevron, if (ok) Ferry.OnSeaGreen else Ferry.OnSand, Modifier.size(15.dp)) }
    }
}

