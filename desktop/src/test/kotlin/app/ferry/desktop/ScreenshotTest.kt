package app.ferry.desktop

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import org.jetbrains.skia.EncodedImageFormat
import org.junit.Test
import uniffi.ferry_core.ArchiveSummary
import uniffi.ferry_core.ExportResult
import uniffi.ferry_core.GraftReport
import uniffi.ferry_core.RestoreReport
import uniffi.ferry_core.WhatsAppApp
import java.io.File

/**
 * Renders each screen to build/screenshots/ without opening a window, so the UI can be
 * reviewed (and checked for crashes) on machines without a display.
 */
class ScreenshotTest {
    private val out = File("build/screenshots").apply { mkdirs() }

    private fun shoot(name: String, screen: Screen) {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val model = DesktopModel(scope)
        model.go(screen)
        val scene = ImageComposeScene(1040, 760, Density(1f)) { FerryTheme { App(model) } }
        try {
            var t = 0L
            repeat(30) { scene.render(t); t += 50_000_000L } // let transitions settle
            val png = scene.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes
            File(out, "$name.png").writeBytes(png)
        } finally {
            scene.close()
            scope.cancel()
        }
    }

    @Test fun home() = shoot("1-home", Screen.Home)
    @Test fun saveSource() = shoot("2-save-source", Screen.SaveSource)
    @Test fun working() = shoot("3-working", Screen.Working("Backing up Sarah's iPhone"))
    @Test fun saved() = shoot(
        "4-saved",
        Screen.Saved(ExportResult("/Users/you/Ferry/Ferry_iPhone_Backup_1766300000", 12410uL, 6_249_000_000uL, 2uL, "9f86d0…")),
    )
    @Test fun restoreArchive() = shoot("5-restore-archive", Screen.RestoreArchive())
    @Test fun restoreTarget() = shoot(
        "6-restore-target",
        Screen.RestoreTarget("/Volumes/USB/Ferry_iPhone_Backup_1766300000", ArchiveSummary(WhatsAppApp.MESSENGER, 12410uL, 6_249_000_000uL, 1766300000000uL, "Sarah's old iPhone", "18.2")),
    )
    @Test fun restored() = shoot(
        "7-restored",
        Screen.Restored(RestoreReport(GraftReport(12410uL, 6_249_000_000uL, 3uL, "9f86d0…"), "/Users/you/Ferry/work/1766/safety/00008110-…")),
    )
    @Test fun failed() = shoot("8-failed", Screen.Failed("Turn off Find My on this iPhone (Settings › your name › Find My), then try again. You can turn it back on afterwards."))
}
