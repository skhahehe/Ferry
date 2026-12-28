package app.ferry

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import app.ferry.core.ScanResult
import app.ferry.core.WaApp
import app.ferry.settings.Prefs
import app.ferry.settings.ThemeChoice
import app.ferry.shizuku.ShizukuState
import app.ferry.transfer.Kind
import app.ferry.transfer.Phase
import app.ferry.transfer.Side
import app.ferry.transfer.TransferDetails
import app.ferry.transfer.TransferEngine
import app.ferry.ui.components.HarbourBackground
import app.ferry.ui.components.warmBackdrop
import app.ferry.ui.screens.DoneScreen
import app.ferry.ui.screens.HomeScreen
import app.ferry.ui.screens.MovingScreen
import app.ferry.ui.screens.SettingsScreen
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

/**
 * Renders real screens on the JVM, in both themes, into docs/android/. Lets the UI be
 * reviewed (and checked for crashes) without a phone or emulator.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-xhdpi")
class ScreenshotTest {
    @get:Rule val rule = createComposeRule()

    @Before fun setUp() {
        Prefs.init(RuntimeEnvironment.getApplication())
        Prefs.saveDeveloperMode(false)
        Prefs.saveGlassStrength(0.5f)
        Prefs.saveReduceTransparency(false)
    }

    private fun shoot(name: String, dark: Boolean, then: () -> Unit = {}, content: @Composable () -> Unit) {
        Prefs.saveTheme(if (dark) ThemeChoice.DARK else ThemeChoice.LIGHT)
        warmBackdrop(780, 1688, dark)
        rule.mainClock.autoAdvance = false // Pip rocks forever; step the clock by hand
        rule.setContent { FerryTheme { HarbourBackground { content() } } }
        rule.mainClock.advanceTimeBy(1_500)
        then()
        rule.mainClock.advanceTimeBy(800)
        val dir = File(System.getProperty("roborazzi.output.dir") ?: "build/screens")
        rule.onRoot().captureRoboImage(File(dir, "$name-${if (dark) "dark" else "light"}.png").path)
    }

    private val scan = ScanResult(exists = true, fileCount = 12410, totalBytes = 6_249_000_000, dbName = "crypt15", dbBytes = 184_000_000)

    @Composable private fun home() = HomeScreen(
        ShizukuState.READY, listOf(WaApp.WHATSAPP, WaApp.BUSINESS), WaApp.WHATSAPP, scan,
        onSelect = {}, onSend = {}, onReceive = {}, onSave = {}, onRestore = {}, onFixShizuku = {}, onSettings = {},
    )

    @Test fun homeDark() = shoot("home", dark = true) { home() }
    @Test fun homeLight() = shoot("home", dark = false) { home() }

    @Test fun settingsDark() = shoot("settings", dark = true) { SettingsScreen(ShizukuState.READY) {} }
    @Test fun settingsLight() = shoot("settings", dark = false) { SettingsScreen(ShizukuState.READY) {} }

    @Test fun settingsSolidLight() {
        Prefs.saveReduceTransparency(true)
        shoot("settings-solid", dark = false) { SettingsScreen(ShizukuState.READY) {} }
    }

    private val moving = Phase.Moving(Kind.PHONE, Side.SENDER, 4_020_000_000, 6_249_000_000, 7942, 12410, 46_000_000.0, TransferEngine.VIA_DIRECT)
    @Test fun movingDark() = shoot("moving", dark = true) { MovingScreen(moving) {} }
    @Test fun movingLight() = shoot("moving", dark = false) { MovingScreen(moving) {} }

    private val done = Phase.Done(
        Kind.PHONE, Side.RECEIVER, 12410, 12410, WaApp.WHATSAPP,
        details = TransferDetails(TransferEngine.VIA_DIRECT, 3, 6_249_000_000, 12410, 143_000, "9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08", encrypted = true),
    )
    @Test fun doneDetailsDark() = shoot("done-details", dark = true, then = { rule.onNodeWithText("Check details").performClick() }) { DoneScreen(done) {} }
    @Test fun doneDetailsLight() = shoot("done-details", dark = false, then = { rule.onNodeWithText("Check details").performClick() }) { DoneScreen(done) {} }
}
