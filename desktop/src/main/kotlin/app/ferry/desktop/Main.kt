package app.ferry.desktop

import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import java.awt.Desktop
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import javax.swing.JFileChooser

fun main() = application {
    Window(
        onCloseRequest = ::exitApplication,
        title = "Ferry",
        state = rememberWindowState(size = DpSize(1040.dp, 760.dp)),
    ) {
        val scope = rememberCoroutineScope()
        val model = remember { DesktopModel(scope) }
        FerryTheme { App(model) }
    }
}

private val isMac = System.getProperty("os.name").lowercase().contains("mac")

/** Native folder picker on macOS, Swing's elsewhere. Returns null if cancelled. */
fun pickFolder(title: String): String? {
    if (isMac) {
        System.setProperty("apple.awt.fileDialogForDirectories", "true")
        try {
            val d = FileDialog(null as Frame?, title, FileDialog.LOAD)
            d.isVisible = true
            return d.file?.let { File(d.directory, it).path }
        } finally {
            System.setProperty("apple.awt.fileDialogForDirectories", "false")
        }
    }
    val c = JFileChooser().apply {
        dialogTitle = title
        fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
        isAcceptAllFileFilterUsed = false
    }
    return if (c.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) c.selectedFile.path else null
}

fun openFolder(path: String) {
    runCatching { Desktop.getDesktop().open(File(path)) }
}
