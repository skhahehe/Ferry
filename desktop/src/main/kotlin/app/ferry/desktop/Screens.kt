package app.ferry.desktop

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import uniffi.ferry_core.DeviceInfo
import uniffi.ferry_core.WhatsAppApp
import java.text.SimpleDateFormat
import java.util.Date

private val Ease = CubicBezierEasing(0.2f, 0.8f, 0.2f, 1f)

@Composable
fun App(model: DesktopModel) {
    Harbour {
        AnimatedContent(
            model.screen,
            transitionSpec = { (slideInHorizontally(tween(320, easing = Ease)) { it / 20 } + fadeIn(tween(220))).togetherWith(fadeOut(tween(140))) },
            contentKey = { it::class },
            label = "screens",
        ) { s ->
            Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 56.dp, vertical = 40.dp)) {
                Column(Modifier.widthIn(max = 760.dp).align(Alignment.TopCenter)) {
                    when (s) {
                        Screen.Home -> Home(model)
                        Screen.SaveSource -> SaveSource(model)
                        is Screen.Unlock -> Unlock(model, s)
                        is Screen.SaveWhere -> SaveWhere(model, s)
                        is Screen.Saved -> Saved(model, s)
                        is Screen.RestoreArchive -> RestoreArchive(model, s)
                        is Screen.RestoreTarget -> RestoreTarget(model, s)
                        is Screen.Restored -> Restored(model, s)
                        is Screen.Working -> Working(model, s)
                        is Screen.Failed -> Failed(model, s)
                    }
                }
            }
        }
    }
}

@Composable
private fun Home(model: DesktopModel) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Pip(84.dp)
        Spacer(Modifier.width(18.dp))
        Column {
            Text("Ferry for iPhone", style = Type.Hero)
            Text("Keep your WhatsApp chats safe, and put them on another iPhone.", style = Type.Body)
        }
    }
    Spacer(Modifier.height(36.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
        ActionTile("Save chats", "From an iPhone to this computer or a drive", Ferry.SeaGreen, Ferry.OnSeaGreen, Modifier.weight(1f).height(180.dp)) {
            model.go(Screen.SaveSource)
        }
        ActionTile("Put chats on an iPhone", "From a Ferry backup, onto an iPhone with the same Apple ID", Ferry.Sunset, Ferry.OnSunset, Modifier.weight(1f).height(180.dp)) {
            model.go(Screen.RestoreArchive())
        }
    }
    Spacer(Modifier.height(28.dp))
    GlassPanel {
        Text("You'll need", style = Type.Section)
        Spacer(Modifier.height(8.dp))
        Text("A cable, and the iPhone unlocked. Tap Trust if the iPhone asks.", style = Type.Body)
        Text("On Windows, the Apple Devices app (or iTunes) for the USB driver.", style = Type.Body)
        Text("Your iPhone backup password, if you use one.", style = Type.Body)
    }
}

@Composable
private fun Heading(model: DesktopModel, back: Screen, before: String, accent: String, sub: String) {
    BackLink { model.go(back) }
    Spacer(Modifier.height(14.dp))
    AccentHeadline(before, accent)
    Spacer(Modifier.height(10.dp))
    Text(sub, style = Type.Body)
    Spacer(Modifier.height(26.dp))
}

@Composable
private fun DeviceRow(d: DeviceInfo, action: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).clickable(role = Role.Button, onClick = onClick).padding(vertical = 12.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(42.dp).clip(RoundedCornerShape(14.dp)).drawBehind { drawRect(Ferry.Sky) }, contentAlignment = Alignment.Center) {
            Box(Modifier.size(16.dp, 26.dp).clip(RoundedCornerShape(5.dp)).drawBehind { drawRect(Color.White) })
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(d.name, style = Type.Row)
            Text(listOfNotNull(d.iosVersion.takeIf { it.isNotEmpty() }?.let { "iOS $it" }, if (d.encryptsBackups == true) "password-protected backups" else null).joinToString(" · ").ifEmpty { "Connected" }, style = Type.Caption)
        }
        Text(action, style = Type.Row.copy(color = Ferry.Peach))
    }
}

@Composable
private fun DeviceList(model: DesktopModel, action: String, onPick: (DeviceInfo) -> Unit) {
    GlassPanel {
        Text("Connected iPhones", style = Type.Section)
        Spacer(Modifier.height(6.dp))
        when {
            model.deviceProblem != null -> Text(model.deviceProblem!!, style = Type.Body.copy(color = Ferry.Peach))
            model.devices.isEmpty() -> Row(verticalAlignment = Alignment.CenterVertically) {
                RockingPip(44.dp)
                Spacer(Modifier.width(12.dp))
                Text("Waiting for an iPhone. Connect it with a cable and unlock it.", style = Type.Body)
            }
            else -> model.devices.forEach { DeviceRow(it, action) { onPick(it) } }
        }
    }
}

@Composable
private fun SaveSource(model: DesktopModel) {
    Heading(model, Screen.Home, "Save ", "chats.", "Ferry backs up the iPhone first, the same way Finder does, then copies WhatsApp out of that backup.")
    DeviceList(model, "Back up") { model.backUpDevice(it) }
    if (model.existingBackups.isNotEmpty()) {
        Spacer(Modifier.height(18.dp))
        GlassPanel {
            Text("Or use a backup already on this computer", style = Type.Section)
            Spacer(Modifier.height(6.dp))
            model.existingBackups.forEach { b ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).clickable(role = Role.Button) { model.openBackup(b.path) }.padding(vertical = 10.dp, horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(b.deviceName, style = Type.Row)
                        Text(listOfNotNull("iOS ${b.iosVersion}", b.lastBackup?.take(10), if (b.encrypted) "password-protected" else null).joinToString(" · "), style = Type.Caption)
                    }
                    Text("Open", style = Type.Row.copy(color = Ferry.Peach))
                }
            }
        }
    }
    Spacer(Modifier.height(14.dp))
    Text(
        "Choose another backup folder…",
        style = Type.Row.copy(color = Ferry.TextSoft),
        modifier = Modifier.clip(CircleShape).clickable { pickFolder("Choose an iPhone backup folder")?.let(model::openBackup) }.padding(8.dp),
    )
}

@Composable
private fun PasswordField(value: String, onValue: (String) -> Unit, label: String, onGo: () -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onValue,
        singleLine = true,
        label = { Text(label, style = Type.Caption) },
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Go),
        keyboardActions = KeyboardActions(onGo = { onGo() }),
        textStyle = Type.Row,
        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Ferry.Sunset, unfocusedBorderColor = Ferry.GlassStroke, cursorColor = Ferry.Sunset),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun Unlock(model: DesktopModel, s: Screen.Unlock) {
    var pw by remember { mutableStateOf("") }
    Heading(model, Screen.SaveSource, "Unlock the ", "backup.", "This iPhone's backups are protected with a password. It's the one you set in Finder or iTunes, not your Apple ID password.")
    GlassPanel {
        PasswordField(pw, { pw = it }, "Backup password") { if (pw.isNotEmpty()) model.unlock(s.session, pw) }
        s.error?.let { Spacer(Modifier.height(10.dp)); Text(it, style = Type.Body.copy(color = Ferry.Peach)) }
    }
    Spacer(Modifier.height(24.dp))
    PillCta("Unlock", enabled = pw.isNotEmpty()) { model.unlock(s.session, pw) }
}

@Composable
private fun SaveWhere(model: DesktopModel, s: Screen.SaveWhere) {
    var app by remember { mutableStateOf(s.sizes.keys.first()) }
    val info = s.session.info()
    Heading(model, Screen.SaveSource, "Found your ", "chats.", "From ${info.deviceName}. Pick where to keep them: this computer, or a USB drive you'll keep somewhere safe.")
    if (s.sizes.size > 1) {
        Row(Modifier.glass(CircleShape).padding(5.dp)) {
            s.sizes.keys.forEach { a ->
                val on = a == app
                Box(
                    Modifier.clip(CircleShape).drawBehind { if (on) drawRect(Color.White) }.clickable(role = Role.RadioButton) { app = a }.padding(horizontal = 22.dp, vertical = 10.dp),
                ) { Text(appLabel(a), style = Type.Row.copy(color = if (on) Color(0xFF14121F) else Ferry.TextSoft)) }
            }
        }
        Spacer(Modifier.height(18.dp))
    }
    val size = s.sizes.getValue(app)
    Row(verticalAlignment = Alignment.Bottom) {
        Text(formatBytes(size.bytes), style = Type.Title.copy(fontSize = 34.sp))
        Spacer(Modifier.width(12.dp))
        Text("%,d files · chats and media".format(size.files.toLong()), style = Type.Muted, modifier = Modifier.padding(bottom = 4.dp))
    }
    Spacer(Modifier.height(22.dp))
    GlassPanel {
        Text("What goes in", style = Type.Section)
        Spacer(Modifier.height(8.dp))
        Text("Your ${appLabel(app)} chats, photos, videos and voice notes.", style = Type.Body)
        Text("A fingerprint of every file, so nothing can go missing unnoticed.", style = Type.Body)
        Text("What Ferry needs to put them on an iPhone later, even after this one is wiped.", style = Type.Body)
    }
    Spacer(Modifier.height(26.dp))
    PillCta("Choose where to save") { pickFolder("Choose where to save your chats")?.let { model.export(s.session, app, it) } }
}

@Composable
private fun Working(model: DesktopModel, s: Screen.Working) {
    Column(Modifier.fillMaxWidth().padding(top = 40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        RockingPip(110.dp)
        Spacer(Modifier.height(28.dp))
        Text(s.title, style = Type.Title, textAlign = TextAlign.Center)
        Spacer(Modifier.height(10.dp))
        Text(model.step.ifEmpty { "Getting ready…" }, style = Type.Body, textAlign = TextAlign.Center)
        Spacer(Modifier.height(22.dp))
        model.progress?.let { Text("${(it * 100).toInt()}%", style = Type.Big); Spacer(Modifier.height(12.dp)) }
        ProgressLine(model.progress, Modifier.widthIn(max = 520.dp))
        Spacer(Modifier.height(18.dp))
        Text("Keep the cable connected and this window open.", style = Type.Muted)
    }
}

@Composable
private fun Saved(model: DesktopModel, s: Screen.Saved) {
    RockingPip(96.dp)
    Spacer(Modifier.height(16.dp))
    AccentHeadline("All ", "saved.")
    Spacer(Modifier.height(12.dp))
    Text("%,d files (%s), each with a fingerprint%s.".format(s.result.files.toLong(), formatBytes(s.result.bytes), if (s.result.parts > 1uL) ", in ${s.result.parts} parts for FAT32 drives" else ""), style = Type.Body)
    Spacer(Modifier.height(18.dp))
    GlassPanel {
        Text("Saved in", style = Type.Section)
        Text(s.result.folder, style = Type.Row.copy(fontSize = 15.sp))
    }
    Spacer(Modifier.height(24.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        PillCta("Show the folder") { openFolder(s.result.folder) }
        GlassButton("Done") { model.go(Screen.Home) }
    }
}

@Composable
private fun RestoreArchive(model: DesktopModel, s: Screen.RestoreArchive) {
    Heading(model, Screen.Home, "Put chats on an ", "iPhone.", "Pick the Ferry backup folder (Ferry_iPhone_Backup_…). It can be on this computer or a USB drive.")
    s.error?.let { Text(it, style = Type.Body.copy(color = Ferry.Peach)); Spacer(Modifier.height(16.dp)) }
    PillCta("Find my Ferry backup") { pickFolder("Choose a Ferry backup folder")?.let(model::pickArchive) }
}

/** A numbered step: the order matters, so it's shown. */
@Composable
private fun Step(n: Int, text: String) {
    Row(Modifier.padding(vertical = 5.dp), verticalAlignment = Alignment.Top) {
        Text("$n", style = Type.Row.copy(color = Ferry.Peach), modifier = Modifier.width(22.dp))
        Text(text, style = Type.Body)
    }
}

@Composable
private fun RestoreTarget(model: DesktopModel, s: Screen.RestoreTarget) {
    var chosen by remember { mutableStateOf<DeviceInfo?>(null) }
    var pw by remember { mutableStateOf("") }
    val date = SimpleDateFormat("d MMM yyyy").format(Date(s.archive.createdAtMillis.toLong()))
    Heading(model, Screen.RestoreArchive(), "Which ", "iPhone?", "${appLabel(s.archive.app)} from ${s.archive.sourceDevice}, saved $date: ${formatBytes(s.archive.bytes)}, %,d files.".format(s.archive.files.toLong()))
    GlassPanel {
        Text("Before you start, on that iPhone", style = Type.Section)
        Spacer(Modifier.height(6.dp))
        Step(1, "Sign in with the same Apple ID as the old iPhone.")
        Step(2, "Install ${appLabel(s.archive.app)} from the App Store, but don't open it.")
        Step(3, "Turn off Find My for a few minutes (Settings › your name › Find My). Turn it back on afterwards.")
        Spacer(Modifier.height(6.dp))
        Text("Ferry backs this iPhone up first and keeps that copy, so you can undo.", style = Type.Muted)
    }
    Spacer(Modifier.height(18.dp))
    val target = chosen
    if (target == null) {
        DeviceList(model, "Choose") { chosen = it }
    } else {
        GlassPanel {
            DeviceRow(target, "Change") { chosen = null }
            if (target.encryptsBackups != false) {
                Spacer(Modifier.height(8.dp))
                Text(
                    if (target.encryptsBackups == true) "This iPhone protects its backups with a password. Ferry needs it to add your chats." else "If this iPhone protects its backups with a password, enter it.",
                    style = Type.Muted,
                )
                Spacer(Modifier.height(8.dp))
                PasswordField(pw, { pw = it }, "This iPhone's backup password") {}
            }
        }
        Spacer(Modifier.height(24.dp))
        PillCta("Put my chats on ${target.name}", enabled = target.encryptsBackups != true || pw.isNotEmpty()) {
            model.restore(s.folder, target, pw)
        }
    }
}

@Composable
private fun Restored(model: DesktopModel, s: Screen.Restored) {
    RockingPip(96.dp)
    Spacer(Modifier.height(16.dp))
    AccentHeadline("All ", "moved.")
    Spacer(Modifier.height(12.dp))
    Text("%,d files were checked and restored. Your iPhone is restarting.".format(s.report.graft.files.toLong()), style = Type.Body)
    Spacer(Modifier.height(18.dp))
    GlassPanel {
        Text("What's next, on the iPhone", style = Type.Section)
        Spacer(Modifier.height(6.dp))
        Step(1, "Wait for it to finish restarting and unlock it.")
        Step(2, "Open WhatsApp and verify the same phone number.")
        Step(3, "Turn Find My back on.")
    }
    Spacer(Modifier.height(14.dp))
    Text("The backup Ferry made before changing anything is kept in ${s.report.safetyBackup}.", style = Type.Caption)
    Spacer(Modifier.height(24.dp))
    PillCta("Done") { model.go(Screen.Home) }
}

@Composable
private fun Failed(model: DesktopModel, s: Screen.Failed) {
    Pip(88.dp, Modifier.padding(top = 30.dp))
    Spacer(Modifier.height(20.dp))
    Text("That didn't work", style = Type.Hero.copy(fontSize = 38.sp))
    Spacer(Modifier.height(12.dp))
    Text(s.message, style = Type.Body.copy(fontSize = 17.sp))
    Spacer(Modifier.height(28.dp))
    PillCta("Back to start") { model.go(Screen.Home) }
}
