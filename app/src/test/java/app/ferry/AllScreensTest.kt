package app.ferry

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.documentfile.provider.DocumentFile
import app.ferry.core.ScanResult
import app.ferry.core.WaApp
import app.ferry.net.Pairing
import app.ferry.settings.Prefs
import app.ferry.settings.ThemeChoice
import app.ferry.shizuku.ShizukuState
import app.ferry.transfer.DriveBackupInfo
import app.ferry.transfer.Phase
import app.ferry.transfer.PreflightResult
import app.ferry.transfer.Side
import app.ferry.transfer.Summary
import app.ferry.ui.BackupChoice
import app.ferry.ui.DriveChoice
import app.ferry.ui.components.HarbourBackground
import app.ferry.ui.components.warmBackdrop
import app.ferry.ui.screens.ConnectedScreen
import app.ferry.ui.screens.ConnectingScreen
import app.ferry.ui.screens.FailedScreen
import app.ferry.ui.screens.OnboardingScreen
import app.ferry.ui.screens.ReceiveScreen
import app.ferry.ui.screens.RestoreScreen
import app.ferry.ui.screens.SaveDriveScreen
import app.ferry.ui.screens.ScanScreen
import app.ferry.ui.screens.SettingsScreen
import app.ferry.ui.screens.SetupScreen
import app.ferry.ui.theme.FerryTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.nio.file.Files

/**
 * Every screen that ScreenshotTest doesn't cover, in both themes, into docs/android/screens/.
 * Doubles as a smoke test: a screen that crashes when composed fails here.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-xhdpi")
class AllScreensTest {
    @get:Rule val rule = createComposeRule()

    @Before fun setUp() {
        Prefs.init(RuntimeEnvironment.getApplication())
        Prefs.saveDeveloperMode(false)
        Prefs.saveGlassStrength(0.5f)
        Prefs.saveReduceTransparency(false)
        Prefs.saveReduceMotion(false)
    }

    private fun shoot(name: String, dark: Boolean, heightPx: Int = 1688, settleMs: Long = 1_500, content: @Composable () -> Unit) {
        Prefs.saveTheme(if (dark) ThemeChoice.DARK else ThemeChoice.LIGHT)
        warmBackdrop(780, heightPx, dark)
        rule.mainClock.autoAdvance = false
        rule.setContent { FerryTheme { HarbourBackground { content() } } }
        rule.mainClock.advanceTimeBy(settleMs)
        val dir = File(System.getProperty("roborazzi.output.dir") ?: "build/screens", "screens").apply { mkdirs() }
        rule.onRoot().captureRoboImage(File(dir, "$name-${if (dark) "dark" else "light"}.png").path)
    }

    // ── Onboarding and setup ──
    @Test fun onboardingDark() = shoot("onboarding", true) { OnboardingScreen(ShizukuState.NOT_RUNNING) {} }
    @Test fun onboardingLight() = shoot("onboarding", false) { OnboardingScreen(ShizukuState.NOT_RUNNING) {} }
    @Test fun setupNeedsPermissionDark() = shoot("setup", true) { SetupScreen(ShizukuState.NEEDS_PERMISSION) {} }
    @Test fun setupNeedsPermissionLight() = shoot("setup", false) { SetupScreen(ShizukuState.NEEDS_PERMISSION) {} }

    // ── Old phone ──
    @Test fun scanDark() = shoot("scan", true) { ScanScreen({}, { false }, { false }) }
    @Test fun scanLight() = shoot("scan", false) { ScanScreen({}, { false }, { false }) }
    @Test fun connectingLight() = shoot("connecting", false) { ConnectingScreen("Making a direct link…") {} }

    private val summary = Summary(WaApp.WHATSAPP, 6_249_000_000, 12410)
    @Test fun connectedSenderDark() = shoot("connected-sender", true, settleMs = 4_500) {
        ConnectedScreen(Phase.Connected(Side.SENDER, "lantern" to "harbour", summary), null, {}, {}, {})
    }
    @Test fun connectedSenderLight() = shoot("connected-sender", false, settleMs = 4_500) {
        ConnectedScreen(Phase.Connected(Side.SENDER, "lantern" to "harbour", summary), null, {}, {}, {})
    }

    // ── New phone ──
    private val listening = Phase.Listening(
        Pairing.qrPayload("192.168.1.23", 47000, "7Q4KM2XP7Q4KM2XP7Q4KM2XP7Q", null),
        "7Q4KM2XP",
        null,
    )
    private val ready = PreflightResult(WaApp.WHATSAPP, installed = true, freeBytes = 42_600_000_000, neededBytes = null, hasExistingChats = false)
    private val opened = ready.copy(hasExistingChats = true)
    @Test fun receiveDark() = shoot("receive", true) { ReceiveScreen(listening, ready) {} }
    @Test fun receiveLight() = shoot("receive", false) { ReceiveScreen(listening, ready) {} }
    @Test fun receiveProblemLight() = shoot("receive-problem", false) { ReceiveScreen(listening, opened) {} }
    @Test fun connectedReceiverDark() = shoot("connected-receiver", true, settleMs = 5_000) {
        ConnectedScreen(Phase.Connected(Side.RECEIVER, "lantern" to "harbour", summary), null, {}, {}, {})
    }

    // ── Drives ──
    private val scan = ScanResult(true, 12410, 6_249_000_000, "crypt15", 184_000_000)
    private val drive = DriveChoice(Uri.parse("content://drive"), "SanDisk USB", 58_100_000_000)
    @Test fun saveDriveDark() = shoot("save-drive", true, heightPx = 2000) { SaveDriveScreen(WaApp.WHATSAPP, scan, drive, false, {}, {}, {}, {}) }
    @Test fun saveDriveLight() = shoot("save-drive", false, heightPx = 2000) { SaveDriveScreen(WaApp.WHATSAPP, scan, drive, false, {}, {}, {}, {}) }

    private fun backupChoice(): BackupChoice {
        val dir = DocumentFile.fromFile(Files.createTempDirectory("backup").toFile())
        val info = DriveBackupInfo(1, "com.whatsapp", 1_766_300_000_000, 6_249_000_000, 12410, "9f86d0", false, listOf("whatsapp_backup.tar.001", "whatsapp_backup.tar.002"))
        return BackupChoice(dir, info, PreflightResult(WaApp.WHATSAPP, true, 42_600_000_000, 6_249_000_000 + 512L * 1024 * 1024, false))
    }
    @Test fun restoreEmptyLight() = shoot("restore-pick", false) { RestoreScreen(null, {}, {}, {}, null) }
    @Test fun restoreFoundDark() = shoot("restore-found", true, heightPx = 2000) { RestoreScreen(backupChoice(), {}, {}, {}, null) }
    @Test fun restoreFoundLight() = shoot("restore-found", false, heightPx = 2000) { RestoreScreen(backupChoice(), {}, {}, {}, null) }

    // ── Errors and settings ──
    private val failed = Phase.Failed("Some files didn't arrive intact, so nothing was changed on this phone.", "3 of 12,410 files didn't match.")
    @Test fun failedDark() = shoot("failed", true) { FailedScreen(failed) {} }
    @Test fun failedLight() = shoot("failed", false) { FailedScreen(failed) {} }

    @Test @Config(qualifiers = "w390dp-h2500dp-xhdpi")
    fun settingsAllDark() {
        Prefs.saveDeveloperMode(true)
        shoot("settings-full", true, heightPx = 5000) { SettingsScreen(ShizukuState.READY) {} }
    }

    @Test @Config(qualifiers = "w390dp-h2500dp-xhdpi")
    fun settingsAllLight() {
        Prefs.saveDeveloperMode(true)
        shoot("settings-full", false, heightPx = 5000) { SettingsScreen(ShizukuState.READY) {} }
    }
}
