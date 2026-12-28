package app.ferry.ui.screens

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.ferry.transfer.Kind
import app.ferry.transfer.Phase
import app.ferry.transfer.Side
import app.ferry.transfer.TransferEngine
import app.ferry.transfer.TransferDetails
import app.ferry.settings.Prefs
import app.ferry.ui.components.Icon
import app.ferry.ui.components.IconGlyph
import androidx.compose.foundation.clickable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.ferry.transfer.formatBytes
import app.ferry.transfer.formatCount
import app.ferry.ui.components.AccentHeadline
import app.ferry.ui.components.Crossing
import app.ferry.ui.components.GlassButton
import app.ferry.ui.components.GlassRow
import app.ferry.ui.components.GlassSheet
import app.ferry.ui.components.HandoffStage
import app.ferry.ui.components.Pip
import app.ferry.ui.components.PillCta
import app.ferry.ui.components.RockingPip
import app.ferry.ui.components.glass
import app.ferry.ui.theme.Ferry
import app.ferry.ui.theme.Type

@Composable
fun ConnectingScreen(note: String, onCancel: () -> Unit) {
    BackHandler(onBack = onCancel)
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.weight(1f))
        RockingPip(110.dp)
        Spacer(Modifier.height(24.dp))
        Text(note, style = Type.Title, textAlign = TextAlign.Center)
        Spacer(Modifier.weight(1f))
        GlassButton("Cancel", onClick = onCancel)
    }
}

/** "You're connected." Same layout on both phones; Pip leaves one and arrives on the other. */
@Composable
fun ConnectedScreen(
    phase: Phase.Connected,
    arrivalAt: Long?,
    onDeparting: () -> Unit,
    onStart: () -> Unit,
    onCancel: () -> Unit,
) {
    BackHandler(onBack = onCancel)
    val reveal = remember { Animatable(0f) }
    val canStart by remember { derivedStateOf { reveal.value > 0.5f } }
    val sender = phase.side == Side.SENDER
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Spacer(Modifier.height(48.dp))
        HandoffStage(phase.side, arrivalAt, onDeparting, reveal)
        Column(
            Modifier.weight(1f).padding(horizontal = 16.dp).graphicsLayer {
                alpha = reveal.value
                translationY = (1f - reveal.value) * 16.dp.toPx()
            },
        ) {
            Column(Modifier.padding(horizontal = 12.dp)) {
                AccentHeadline("You're ", "connected.", style = Type.Hero.copy(fontSize = 44.sp, lineHeight = 46.sp))
                Spacer(Modifier.height(12.dp))
                Text(
                    if (sender) "Pip just hopped over to your new phone." else "Pip made it across from your old phone.",
                    style = Type.Body,
                )
            }
            Spacer(Modifier.height(24.dp))
            Column(Modifier.fillMaxWidth().glass().padding(20.dp)) {
                Text(
                    if (sender) "Check that your new phone shows these same two words:" else "Your old phone should show the same two words:",
                    style = Type.Body.copy(fontSize = 16.sp),
                )
                Spacer(Modifier.height(10.dp))
                Text("${phase.words.first} · ${phase.words.second}", style = Type.Words)
                Spacer(Modifier.height(10.dp))
                Text(
                    if (sender) "Different words? Go back. Another phone may have picked up the code." else "Different words? Cancel, and show the code again.",
                    style = Type.Caption,
                )
            }
            Spacer(Modifier.weight(1f))
            if (sender) {
                Text(
                    "Sending ${phase.summary.app.label}: ${formatBytes(phase.summary.totalBytes)}, ${formatCount(phase.summary.fileCount)} files. We'll close ${phase.summary.app.label} while we copy.",
                    style = Type.BodyMuted, modifier = Modifier.padding(horizontal = 12.dp),
                )
                Spacer(Modifier.height(16.dp))
                PillCta("The words match, start", Modifier.padding(horizontal = 8.dp), enabled = canStart, onClick = onStart)
            } else {
                Column(Modifier.padding(horizontal = 12.dp)) {
                    Text("Waiting for your old phone to start", style = Type.Row)
                    Text("It starts as soon as you tap Start over there.", style = Type.BodyMuted)
                }
                Spacer(Modifier.height(16.dp))
                GlassButton("Cancel", Modifier.padding(horizontal = 8.dp), onClick = onCancel)
            }
            Spacer(Modifier.height(20.dp))
        }
    }
}

@Composable
fun MovingScreen(phase: Phase.Moving, onCancel: () -> Unit) {
    BackHandler { /* stay: leaving mid-move is what Cancel is for */ }
    val progress by animateFloatAsState(phase.fraction, tween(450), label = "progress")
    val title = when (phase.kind) {
        Kind.PHONE -> if (phase.side == Side.SENDER) "Moving your chats" else "Chats arriving"
        Kind.DRIVE_SAVE -> "Saving to your drive"
        Kind.DRIVE_RESTORE -> "Restoring your chats"
    }
    val (left, right) = when (phase.kind) {
        Kind.PHONE -> if (phase.side == Side.SENDER) "This phone" to "New phone" else "Old phone" to "This phone"
        Kind.DRIVE_SAVE -> "This phone" to "Drive"
        Kind.DRIVE_RESTORE -> "Drive" to "This phone"
    }
    val left2 = remainingText(phase)
    val sentence = when {
        phase.bytes >= phase.totalBytes -> phase.viaLabel + "."
        phase.kind == Kind.PHONE && phase.side == Side.SENDER && phase.viaLabel == TransferEngine.VIA_DIRECT ->
            "Going straight from phone to phone over Wi‑Fi Direct at ${formatBytes(phase.bytesPerSecond.toLong())} a second. No router, no server."
        phase.kind == Kind.PHONE && phase.side == Side.SENDER ->
            "Going across your Wi‑Fi at ${formatBytes(phase.bytesPerSecond.toLong())} a second. Nothing passes through a server."
        phase.kind == Kind.PHONE -> "Don't open WhatsApp yet. If it starts before we finish, it begins fresh without your chats."
        phase.kind == Kind.DRIVE_SAVE -> "Writing at ${formatBytes(phase.bytesPerSecond.toLong())} a second. Keep the drive plugged in."
        else -> "Reading at ${formatBytes(phase.bytesPerSecond.toLong())} a second. Keep the drive plugged in."
    }
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Text(title, style = Type.Title.copy(fontSize = 34.sp), textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 32.dp))
        Column(Modifier.padding(horizontal = 28.dp, vertical = 20.dp).semantics { liveRegion = LiveRegionMode.Polite }) {
            Text("${(phase.fraction * 100).toInt()}%", style = Type.Giant)
            Text("${formatBytes(phase.bytes)} of ${formatBytes(phase.totalBytes)} · $left2", style = Type.Body.copy(fontSize = 18.sp))
        }
        Crossing({ progress }, left, right)
        Column(Modifier.padding(horizontal = 28.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(sentence, style = Type.Body.copy(fontSize = 18.sp, color = Ferry.Text.copy(alpha = 0.92f)))
            if (phase.totalFiles > 0) {
                Text(
                    "${formatCount(phase.files)} files ${if (phase.side == Side.RECEIVER) "checked" else "read"} so far." +
                        if (phase.kind == Kind.PHONE) " Keep both phones close with their screens on." else "",
                    style = Type.BodyMuted,
                )
            }
        }
        Spacer(Modifier.weight(1f))
        GlassButton("Cancel", Modifier.padding(horizontal = 24.dp, vertical = 20.dp), onClick = onCancel)
    }
}

private fun remainingText(p: Phase.Moving): String {
    if (p.bytes >= p.totalBytes) return "almost done"
    if (p.bytesPerSecond < 1) return "working it out"
    val secs = ((p.totalBytes - p.bytes) / p.bytesPerSecond).toLong()
    return when {
        secs < 60 -> "under a minute to go"
        secs < 3600 -> "about ${(secs + 30) / 60} min to go"
        else -> "about ${secs / 3600} h ${(secs % 3600) / 60} min to go"
    }
}

@Composable
fun DoneScreen(phase: Phase.Done, onClose: () -> Unit) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    LaunchedEffect(Unit) { if (Prefs.haptics) haptics.performHapticFeedback(HapticFeedbackType.LongPress) }
    var showDetails by remember { mutableStateOf(false) }
    BackHandler { if (showDetails) showDetails = false else onClose() }
    val demo = phase.app == app.ferry.core.WaApp.DEMO
    val restoredHere = phase.side == Side.RECEIVER && !demo
    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Box(Modifier.fillMaxWidth().padding(top = 24.dp), contentAlignment = Alignment.Center) { RockingPip(120.dp) }
        Spacer(Modifier.height(20.dp))
        val (head, accent) = when (phase.kind) {
            Kind.DRIVE_SAVE -> "All " to "saved."
            else -> "All " to "moved."
        }
        AccentHeadline(head, accent, style = Type.Hero.copy(fontSize = 52.sp, lineHeight = 54.sp, textAlign = TextAlign.Center), modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(14.dp))
        Text(
            when (phase.kind) {
                Kind.DRIVE_SAVE -> "All ${formatCount(phase.totalFiles)} files are in ${phase.savedTo ?: "the backup folder"}, with a fingerprint of each one."
                else -> "All ${formatCount(phase.verifiedFiles)} files arrived and were checked. Nothing is missing."
            },
            style = Type.Body.copy(fontSize = 18.sp), textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
        )
        Spacer(Modifier.height(24.dp))
        if (restoredHere) {
            GlassSheet {
                Text("What's next", style = Type.Section, modifier = Modifier.padding(start = 20.dp, top = 10.dp, bottom = 4.dp))
                NumberRow(1, Ferry.Blue, Color.White, "Open ${phase.app.label} on this phone")
                NumberRow(2, Ferry.Sky, Color.White, "Verify the same phone number")
                NumberRow(3, Ferry.Sand, Ferry.OnSand, "Tap Restore when it finds the backup", last = true)
            }
        } else if (demo) {
            GlassSheet { GlassRow("That was a demo", "Only dummy data moved, not your chats. See the speed in Check details.", divider = false) }
        } else {
            GlassSheet {
                GlassRow(
                    if (phase.kind == Kind.DRIVE_SAVE) "Safe to wipe this phone" else "Your old phone still has everything",
                    if (phase.kind == Kind.DRIVE_SAVE) "Keep the drive somewhere safe until the new phone is set up." else "Nothing was deleted here. Wipe it once the new phone looks right.",
                    divider = false,
                )
            }
        }
        if (phase.details != null) {
            Spacer(Modifier.height(12.dp))
            Row(
                Modifier.fillMaxWidth().height(56.dp).glass(RoundedCornerShape(22.dp), Ferry.Veil).clickable { showDetails = true }.padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Check details", style = Type.Body, modifier = Modifier.weight(1f))
                IconGlyph(Icon.Chevron, Ferry.TextSoft, Modifier.size(16.dp))
            }
        }
        Spacer(Modifier.height(28.dp))
        if (restoredHere) {
            PillCta("Open ${phase.app.label}") {
                context.packageManager.getLaunchIntentForPackage(phase.app.packageName)?.let {
                    context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
                onClose()
            }
        } else {
            PillCta("Done", onClick = onClose)
        }
    }
    if (showDetails && phase.details != null) DetailsSheet(phase, phase.details) { showDetails = false }
    }
}

/** The technical record of a finished move, for people who want to see it. */
@Composable
private fun DetailsSheet(phase: Phase.Done, d: TransferDetails, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var copied by remember { mutableStateOf(false) }
    Box(
        Modifier.fillMaxSize().drawBehind { drawRect(Ferry.Scrim) }
            .clickable(onClick = onDismiss, indication = null, interactionSource = null),
    ) {
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().safeDrawingPadding().padding(12.dp)
                .glass(RoundedCornerShape(32.dp), Ferry.GlassSolid.copy(alpha = 0.97f))
                .clickable(enabled = false) {}
                .padding(vertical = 18.dp),
        ) {
            Text("Details", style = Type.Title, modifier = Modifier.padding(horizontal = 20.dp))
            Spacer(Modifier.height(8.dp))
            val secs = d.durationMs / 1000
            val time = if (secs >= 60) "${secs / 60} min ${secs % 60} s" else "$secs s"
            val how = when (phase.kind) {
                Kind.PHONE -> if (d.via == TransferEngine.VIA_DIRECT) "Wi‑Fi Direct, phone to phone" else "Same Wi‑Fi network"
                Kind.DRIVE_SAVE -> "Written to your drive"
                Kind.DRIVE_RESTORE -> "Read from your drive"
            }
            DetailRow("Connection", if (phase.kind == Kind.PHONE) "$how, ${d.streams} encrypted ${if (d.streams == 1) "connection" else "connections"}" else how)
            DetailRow("Moved", "${formatBytes(d.bytes)} in $time (about ${formatBytes(d.bytesPerSecond.toLong())} a second)")
            DetailRow("Checked", "${formatCount(d.files)} of ${formatCount(phase.totalFiles)} files matched their fingerprints")
            if (phase.kind == Kind.PHONE) DetailRow("Security", "AES‑256‑GCM with keys agreed through the code (J‑PAKE). Nothing went through a server.")
            if (d.parts > 1) DetailRow("Parts", "${d.parts} files, so drives that can't hold 4 GB files still work")
            GlassRow(
                "Fingerprint of everything",
                if (copied) "Copied" else d.rootHash.chunked(16).joinToString(" "),
                divider = false,
                onClick = {
                    context.getSystemService(android.content.ClipboardManager::class.java)
                        .setPrimaryClip(android.content.ClipData.newPlainText("Ferry fingerprint", d.rootHash))
                    copied = true
                },
            )
            Spacer(Modifier.height(8.dp))
            // Plain fill: glass would sample the harbour behind this solid sheet.
            Box(
                Modifier.padding(horizontal = 16.dp).fillMaxWidth().height(56.dp).clip(RoundedCornerShape(28.dp))
                    .drawBehind { drawRect(Ferry.Veil) }.clickable(onClick = onDismiss),
                contentAlignment = Alignment.Center,
            ) { Text("Close", style = Type.Row) }
        }
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    GlassRow(label, value)
}

@Composable
private fun NumberRow(n: Int, color: Color, on: Color, text: String, last: Boolean = false) {
    GlassRow(text, divider = !last, tile = {
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(13.dp)).drawBehind { drawRect(color) }, contentAlignment = Alignment.Center) {
            Text("$n", style = Type.Row.copy(color = on))
        }
    })
}

@Composable
fun FailedScreen(phase: Phase.Failed, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp)) {
        Spacer(Modifier.weight(1f))
        Pip(96.dp, Modifier.graphicsLayer { rotationZ = -14f })
        Spacer(Modifier.height(24.dp))
        Text("That didn't work", style = Type.Hero.copy(fontSize = 40.sp))
        Spacer(Modifier.height(12.dp))
        Text(phase.message, style = Type.Body.copy(fontSize = 18.sp))
        phase.detail?.let {
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth().glass(RoundedCornerShape(20.dp)).padding(16.dp)) {
                Text(it, style = Type.Caption)
            }
        }
        Spacer(Modifier.weight(1.4f))
        PillCta("Back to start", onClick = onClose)
        Spacer(Modifier.width(1.dp))
    }
}
