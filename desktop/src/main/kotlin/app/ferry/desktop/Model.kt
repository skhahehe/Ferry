package app.ferry.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.ferry_core.ArchiveSummary
import uniffi.ferry_core.BackupInfo
import uniffi.ferry_core.BackupSession
import uniffi.ferry_core.DeviceInfo
import uniffi.ferry_core.ExportResult
import uniffi.ferry_core.FerryException
import uniffi.ferry_core.ProgressListener
import uniffi.ferry_core.RestoreReport
import uniffi.ferry_core.WhatsAppApp
import uniffi.ferry_core.WhatsAppSize
import java.io.File

sealed interface Screen {
    data object Home : Screen
    /** Save: pick a connected iPhone, or a backup already on this computer. */
    data object SaveSource : Screen
    data class Unlock(val session: BackupSession, val error: String? = null) : Screen
    data class SaveWhere(val session: BackupSession, val sizes: Map<WhatsAppApp, WhatsAppSize>) : Screen
    data class Saved(val result: ExportResult) : Screen
    /** Restore: pick the archive folder. */
    data class RestoreArchive(val error: String? = null) : Screen
    data class RestoreTarget(val folder: String, val archive: ArchiveSummary) : Screen
    data class Restored(val report: RestoreReport) : Screen
    data class Working(val title: String) : Screen
    data class Failed(val message: String) : Screen
}

/** Where Ferry keeps its own iPhone backups and working copies on this computer. */
val ferryHome: File = File(System.getProperty("user.home"), "Ferry").apply { mkdirs() }

class DesktopModel(private val scope: CoroutineScope) {
    var screen by mutableStateOf<Screen>(Screen.Home)
        private set
    var step by mutableStateOf("")
        private set
    var progress by mutableStateOf<Float?>(null)
        private set
    var devices by mutableStateOf<List<DeviceInfo>>(emptyList())
        private set
    var deviceProblem by mutableStateOf<String?>(null)
        private set
    var existingBackups by mutableStateOf<List<BackupInfo>>(emptyList())
        private set

    private var polling: Job? = null

    private val listener = object : ProgressListener {
        override fun onStep(step: String) {
            scope.launch { this@DesktopModel.step = step; progress = null }
        }
        override fun onProgress(done: ULong, total: ULong) {
            val f = if (total > 0uL) (done.toDouble() / total.toDouble()).toFloat() else null
            scope.launch { progress = f }
        }
    }

    fun go(s: Screen) {
        screen = s
        if (s == Screen.SaveSource || s is Screen.RestoreTarget) startPolling() else stopPolling()
        if (s == Screen.SaveSource) {
            existingBackups = runCatching { uniffi.ferry_core.findBackups(uniffi.ferry_core.defaultBackupRoot()) }.getOrDefault(emptyList()) +
                runCatching { uniffi.ferry_core.findBackups(File(ferryHome, "iPhone backups").path) }.getOrDefault(emptyList())
        }
    }

    private fun startPolling() {
        if (polling?.isActive == true) return
        polling = scope.launch {
            while (isActive) {
                try {
                    devices = uniffi.ferry_core.listDevices()
                    deviceProblem = null
                } catch (e: FerryException) {
                    devices = emptyList()
                    deviceProblem = e.message
                }
                delay(2_000)
            }
        }
    }

    private fun stopPolling() {
        polling?.cancel(); polling = null
    }

    private fun work(title: String, block: suspend () -> Unit) {
        step = ""; progress = null
        go(Screen.Working(title))
        scope.launch {
            try {
                block()
            } catch (e: FerryException) {
                go(Screen.Failed(e.message ?: "Something went wrong."))
            } catch (e: Exception) {
                go(Screen.Failed(e.message ?: e.javaClass.simpleName))
            }
        }
    }

    // ───────── Save from an iPhone ─────────

    fun backUpDevice(device: DeviceInfo) = work("Backing up ${device.name}") {
        val root = File(ferryHome, "iPhone backups").apply { mkdirs() }
        val dir = uniffi.ferry_core.makeBackup(device.udid, root.path, listener)
        openBackup(dir)
    }

    fun openBackup(path: String) = work("Opening the backup") {
        val session = withContext(Dispatchers.IO) { BackupSession.open(path) }
        if (session.needsPassword()) go(Screen.Unlock(session)) else showSizes(session)
    }

    fun unlock(session: BackupSession, password: String) = work("Unlocking the backup") {
        step = "This takes a few seconds on purpose: Apple makes backup passwords slow to guess."
        try {
            withContext(Dispatchers.IO) { session.unlock(password) }
            showSizes(session)
        } catch (e: FerryException.WrongPassword) {
            go(Screen.Unlock(session, e.message))
        }
    }

    private suspend fun showSizes(session: BackupSession) {
        val sizes = withContext(Dispatchers.IO) {
            WhatsAppApp.entries.associateWith { session.whatsappSize(it) }.filterValues { it.files > 0uL }
        }
        if (sizes.isEmpty()) go(Screen.Failed("This backup has no WhatsApp chats in it.")) else go(Screen.SaveWhere(session, sizes))
    }

    fun export(session: BackupSession, app: WhatsAppApp, folder: String) = work("Saving your chats") {
        val result = withContext(Dispatchers.IO) { session.exportWhatsapp(app, folder, listener) }
        go(Screen.Saved(result))
    }

    // ───────── Put on an iPhone ─────────

    fun pickArchive(folder: String) {
        try {
            go(Screen.RestoreTarget(folder, uniffi.ferry_core.readArchive(folder)))
        } catch (e: FerryException) {
            go(Screen.RestoreArchive(e.message))
        }
    }

    fun restore(folder: String, device: DeviceInfo, password: String?) = work("Putting your chats on ${device.name}") {
        val workDir = File(ferryHome, "work/${System.currentTimeMillis()}").apply { mkdirs() }
        val report = uniffi.ferry_core.restoreWhatsapp(folder, device.udid, password?.takeIf { it.isNotEmpty() }, workDir.path, listener)
        go(Screen.Restored(report))
    }
}

fun formatBytes(b: ULong): String = formatBytes(b.toLong())

fun formatBytes(b: Long): String = when {
    b >= 1L shl 30 -> "%.2f GB".format(b / 1073741824.0)
    b >= 1L shl 20 -> "%.0f MB".format(b / 1048576.0)
    b >= 1L shl 10 -> "%.0f KB".format(b / 1024.0)
    else -> "$b bytes"
}

fun appLabel(app: WhatsAppApp) = if (app == WhatsAppApp.BUSINESS) "WhatsApp Business" else "WhatsApp"
