package app.ferry.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.ferry.BuildConfig
import app.ferry.net.WifiDirect
import app.ferry.settings.Prefs
import app.ferry.settings.ThemeChoice
import app.ferry.settings.Updates
import app.ferry.shizuku.ShizukuState
import app.ferry.transfer.Demo
import app.ferry.ui.components.GlassButton
import app.ferry.ui.components.GlassRow
import app.ferry.ui.components.GlassSheet
import app.ferry.ui.components.Icon
import app.ferry.ui.components.IconGlyph
import app.ferry.ui.components.IconTile
import app.ferry.ui.components.RoundGlassButton
import app.ferry.ui.theme.Ferry
import app.ferry.ui.theme.Type
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(shizuku: ShizukuState, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var update by remember { mutableStateOf<Updates.Result?>(null) }
    var checking by remember { mutableStateOf(false) }
    var versionTaps by remember { mutableIntStateOf(0) }
    var showLicenses by remember { mutableStateOf(false) }
    var copied by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RoundGlassButton("Back", Icon.Back, onBack)
            Spacer(Modifier.width(12.dp))
            Text("Settings", style = Type.Hero.copy(fontSize = 36.sp, lineHeight = 40.sp))
        }

        // ── Look ──
        SectionLabel("Look")
        Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ThemeChoice.entries.forEach { choice ->
                ThemeCard(choice, selected = Prefs.theme == choice, modifier = Modifier.weight(1f)) { Prefs.saveTheme(choice) }
            }
        }

        // ── Glass ──
        SectionLabel("Glass")
        GlassSheet {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
                Text("Glass strength", style = Type.Row)
                Text("How much of the harbour shows through panels.", style = Type.Caption)
                Slider(
                    value = Prefs.glassStrength,
                    onValueChange = Prefs::saveGlassStrength,
                    enabled = !Prefs.reduceTransparency,
                    colors = SliderDefaults.colors(thumbColor = Ferry.Sunset, activeTrackColor = Ferry.Sunset, inactiveTrackColor = Ferry.Veil),
                )
                Row {
                    Text("Clear", style = Type.Caption, modifier = Modifier.weight(1f))
                    Text("Frosted", style = Type.Caption)
                }
            }
            SwitchRow("Reduce transparency", "Solid panels, nothing shows through", Prefs.reduceTransparency, Prefs::saveReduceTransparency, divider = false)
        }

        // ── Motion and feel ──
        SectionLabel("Motion and feel")
        GlassSheet {
            SwitchRow("Reduce motion", "Pip doesn't fly between phones; screens just fade", Prefs.reduceMotion, Prefs::saveReduceMotion)
            SwitchRow("Haptic feedback", "A light tap on buttons, and when a move finishes", Prefs.haptics, Prefs::saveHaptics, divider = false)
        }

        // ── About ──
        SectionLabel("About")
        GlassSheet {
            GlassRow(
                "Ferry ${BuildConfig.VERSION_NAME}",
                when {
                    Prefs.developerMode -> "Developer options are on"
                    versionTaps in 3..6 -> "${7 - versionTaps} more taps for developer options"
                    else -> if (BuildConfig.DEBUG) "Test build" else "Release ${BuildConfig.VERSION_CODE}"
                },
                tile = { IconTile(Ferry.Sky, icon = Icon.Box) },
                onClick = {
                    if (!Prefs.developerMode && ++versionTaps >= 7) Prefs.saveDeveloperMode(true)
                },
            )
            GlassRow(
                "Check for updates",
                when (val u = update) {
                    null -> if (checking) "Asking GitHub…" else "Asks GitHub. Nothing about you is sent."
                    is Updates.Result.UpToDate -> "You're on the newest version."
                    is Updates.Result.Available -> "Version ${u.version} is out. Tap to get it."
                    Updates.Result.NoReleases -> "No releases published yet."
                    is Updates.Result.Failed -> u.reason
                },
                tile = { IconTile(Ferry.SeaGreen, Ferry.OnSeaGreen, icon = Icon.Download) },
                onClick = {
                    val u = update
                    if (u is Updates.Result.Available) {
                        open(context, u.url)
                    } else if (!checking) {
                        checking = true
                        update = null
                        scope.launch { update = Updates.check(BuildConfig.VERSION_NAME); checking = false }
                    }
                },
            )
            GlassRow("Source code", "github.com/${Updates.REPO}", tile = { IconTile(Ferry.Blue, icon = Icon.Doc) }, onClick = { open(context, Updates.REPO_URL) }) {
                IconGlyph(Icon.Chevron, Ferry.TextMuted, Modifier.size(16.dp))
            }
            GlassRow("Made by ${Updates.DEVELOPER}", "Questions or bugs? Open an issue on GitHub", tile = { IconTile(Ferry.Sunset, Ferry.OnSunset, icon = Icon.Chat) }, onClick = { open(context, "${Updates.REPO_URL}/issues") }) {
                IconGlyph(Icon.Chevron, Ferry.TextMuted, Modifier.size(16.dp))
            }
            GlassRow("Privacy", "No account, no ads, no analytics, no server. Your chats only travel between your own phones and drives.", tile = { IconTile(Ferry.HarbourBlue, icon = Icon.Shield) })
            GlassRow("Licenses", if (showLicenses) "Tap to hide" else "The open-source parts Ferry is built from", tile = { IconTile(Ferry.Sand, Ferry.OnSand, icon = Icon.Doc) }, divider = false, onClick = { showLicenses = !showLicenses })
            if (showLicenses) {
                Column(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    LICENSES.forEach { (name, license) -> Text("$name: $license", style = Type.Caption) }
                }
            }
        }

        // ── Demo mode (test builds) ──
        if (BuildConfig.DEBUG) {
            SectionLabel("Demo mode (test build)")
            GlassSheet {
                SwitchRow("Demo mode", "Really move dummy data between two phones. Needs only Ferry, and never touches your chats.", Demo.on, Demo::turn, divider = Demo.on)
                if (Demo.on) {
                    GlassRow("Make dummy chats", Demo.status ?: "On the old phone, pick a size. The new phone's dummy chats are cleared when you tap Receive.", divider = false)
                    Row(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("250 MB" to 250L, "1 GB" to 1024L, "4 GB" to 4096L).forEach { (label, mb) ->
                            GlassButton(label, Modifier.weight(1f), height = 48.dp) { if (!Demo.making) Demo.make(mb shl 20) }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    GlassRow("Delete dummy chats", "Frees the space on this phone", divider = false, onClick = Demo::clear)
                }
            }
        }

        // ── Developer ──
        if (Prefs.developerMode) {
            SectionLabel("Developer")
            GlassSheet {
                GlassRow("Data connections", "Parallel encrypted connections the old phone opens", divider = true) {
                    Stepper(Prefs.dataStreams, 1..4, Prefs::saveDataStreams)
                }
                SwitchRow("Try same Wi‑Fi first", "Skip Wi‑Fi Direct when both phones share a network", Prefs.preferSameWifi, Prefs::savePreferSameWifi)
                GlassRow(
                    "Copy diagnostics",
                    if (copied) "Copied. Paste it into a GitHub issue." else "Phone model, Android version, Shizuku and Wi‑Fi Direct support",
                    onClick = {
                        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Ferry diagnostics", diagnostics(context, shizuku)))
                        copied = true
                    },
                )
                GlassRow("Turn off developer options", divider = false, onClick = { Prefs.saveDeveloperMode(false); versionTaps = 0 })
            }
        }
        Spacer(Modifier.height(32.dp))
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(text, style = Type.Section, modifier = Modifier.padding(start = 12.dp, top = 28.dp, bottom = 10.dp))
}

@Composable
private fun SwitchRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit, divider: Boolean = true) {
    GlassRow(title, subtitle, divider = divider, onClick = { onChange(!checked) }) {
        Switch(
            checked, onChange,
            colors = SwitchDefaults.colors(
                checkedTrackColor = Ferry.SeaGreen, checkedThumbColor = Color.White,
                uncheckedTrackColor = Ferry.Veil, uncheckedThumbColor = Ferry.TextMuted, uncheckedBorderColor = Ferry.GlassStroke,
            ),
        )
    }
}

@Composable
private fun Stepper(value: Int, range: IntRange, onChange: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        StepButton("−", enabled = value > range.first) { onChange(value - 1) }
        Text("$value", style = Type.Row, modifier = Modifier.width(32.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        StepButton("+", enabled = value < range.last) { onChange(value + 1) }
    }
}

@Composable
private fun StepButton(label: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(40.dp).clip(CircleShape).drawBehind { drawRect(Ferry.Veil) }.clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(label, style = Type.Row.copy(color = if (enabled) Ferry.Text else Ferry.TextMuted.copy(alpha = 0.5f))) }
}

/** A tiny picture of Ferry in that theme. Auto is split diagonally, dusk over dawn. */
@Composable
private fun ThemeCard(choice: ThemeChoice, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Column(modifier.selectable(selected, role = Role.RadioButton, onClick = onClick), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(0.62f)
                .clip(RoundedCornerShape(22.dp))
                .border(if (selected) 3.dp else 1.dp, if (selected) Ferry.Sunset else Ferry.GlassStroke, RoundedCornerShape(22.dp))
                .drawBehind {
                    fun scene(dark: Boolean) {
                        drawRect(if (dark) Color(0xFF04101A) else Color(0xFFEEF5F6))
                        drawRect(Brush.radialGradient(listOf(if (dark) Color(0x99FF8A4C) else Color(0x80FFB27A), Color.Transparent), Offset(size.width * 0.9f, 0f), size.width))
                        drawRect(Brush.radialGradient(listOf(if (dark) Color(0x801FB7A6) else Color(0x665FD3C0), Color.Transparent), Offset(0f, size.height), size.width * 1.1f))
                        val glass = if (dark) Color(0x990A222C) else Color(0xCCFFFFFF)
                        val text = if (dark) Color.White else Color(0xFF062530)
                        drawRoundRect(text.copy(alpha = 0.85f), Offset(size.width * 0.14f, size.height * 0.12f), Size(size.width * 0.5f, size.height * 0.05f), androidx.compose.ui.geometry.CornerRadius(8f))
                        drawRoundRect(glass, Offset(size.width * 0.12f, size.height * 0.26f), Size(size.width * 0.76f, size.height * 0.34f), androidx.compose.ui.geometry.CornerRadius(18f))
                        drawRoundRect(Color(0xFF3DDC97), Offset(size.width * 0.2f, size.height * 0.33f), Size(size.width * 0.24f, size.height * 0.14f), androidx.compose.ui.geometry.CornerRadius(10f))
                        drawRoundRect(Color(0xFFFF8A4C), Offset(size.width * 0.14f, size.height * 0.78f), Size(size.width * 0.72f, size.height * 0.09f), androidx.compose.ui.geometry.CornerRadius(40f))
                    }
                    when (choice) {
                        ThemeChoice.DARK -> scene(true)
                        ThemeChoice.LIGHT -> scene(false)
                        ThemeChoice.AUTO -> {
                            scene(false)
                            val half = Path().apply { moveTo(0f, 0f); lineTo(size.width, 0f); lineTo(0f, size.height); close() }
                            clipPath(half) { scene(true) }
                        }
                    }
                },
        )
        Spacer(Modifier.height(10.dp))
        Text(
            when (choice) { ThemeChoice.AUTO -> "Auto"; ThemeChoice.LIGHT -> "Light"; ThemeChoice.DARK -> "Dark" },
            style = Type.Row.copy(fontSize = 16.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium, color = if (selected) Ferry.Text else Ferry.TextMuted),
        )
    }
}

private val LICENSES = listOf(
    "Bricolage Grotesque" to "SIL Open Font License 1.1",
    "Shizuku API" to "Apache License 2.0",
    "Bouncy Castle" to "MIT-style Bouncy Castle License",
    "Apache Commons Compress" to "Apache License 2.0",
    "ZXing (QR codes)" to "Apache License 2.0",
    "Android Jetpack, Compose, CameraX" to "Apache License 2.0",
    "Kotlin, kotlinx.coroutines, kotlinx.serialization" to "Apache License 2.0",
)

private fun open(context: Context, url: String) {
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

private fun diagnostics(context: Context, shizuku: ShizukuState): String {
    val wifi = context.getSystemService(WifiManager::class.java)
    val display = if (Build.VERSION.SDK_INT >= 30) context.display else null
    return buildString {
        appendLine("Ferry ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}${if (BuildConfig.DEBUG) ", test build" else ""})")
        appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}")
        if (Build.VERSION.SDK_INT >= 31) appendLine("Chip: ${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}")
        appendLine("Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        appendLine("Shizuku: $shizuku")
        appendLine("Wi‑Fi Direct: ${context.packageManager.hasSystemFeature(PackageManager.FEATURE_WIFI_DIRECT)}, usable now: ${WifiDirect.available(context)}")
        appendLine("5 GHz Wi‑Fi: ${wifi.is5GHzBandSupported}")
        if (Build.VERSION.SDK_INT >= 30) display?.let { appendLine("Screen: ${it.refreshRate.toInt()} Hz") }
        appendLine("Data connections: ${Prefs.dataStreams}, same Wi‑Fi first: ${Prefs.preferSameWifi}")
        append("Theme: ${Prefs.theme}, glass ${"%.2f".format(Prefs.glassStrength)}, solid ${Prefs.reduceTransparency}, reduce motion ${Prefs.reduceMotion}")
    }
}
