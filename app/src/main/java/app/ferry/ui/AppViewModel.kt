package app.ferry.ui

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.ferry.core.ScanResult
import app.ferry.core.WaApp
import app.ferry.net.Pairing
import app.ferry.shizuku.ShizukuGate
import app.ferry.shizuku.ShizukuState
import app.ferry.transfer.Demo
import app.ferry.transfer.DriveBackupInfo
import app.ferry.transfer.DriveEngine
import app.ferry.transfer.Phase
import app.ferry.transfer.Preflight
import app.ferry.transfer.PreflightResult
import app.ferry.transfer.TransferEngine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

enum class Screen { WELCOME, SETUP, HOME, SCAN, RECEIVE, SAVE_DRIVE, RESTORE, SETTINGS }

data class DriveChoice(val uri: Uri, val label: String, val freeBytes: Long?)
data class BackupChoice(val dir: DocumentFile, val info: DriveBackupInfo, val preflight: PreflightResult?)

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("ferry", Context.MODE_PRIVATE)

    val shizuku: StateFlow<ShizukuState> = ShizukuGate.state
    val phase: StateFlow<Phase> = TransferEngine.phase
    val pipArrivalAt: StateFlow<Long?> = TransferEngine.pipArrivalAt

    val screen = MutableStateFlow(
        when {
            !prefs.getBoolean("onboarded", false) -> Screen.WELCOME
            else -> Screen.HOME
        },
    )
    val selectedApp = MutableStateFlow(WaApp.WHATSAPP)
    val installedApps = MutableStateFlow<List<WaApp>>(emptyList())
    val localScan = MutableStateFlow<ScanResult?>(null)
    val receivePreflight = MutableStateFlow<PreflightResult?>(null)
    val driveChoice = MutableStateFlow<DriveChoice?>(null)
    val backupChoice = MutableStateFlow<BackupChoice?>(null)
    val gzip = MutableStateFlow(false)
    val message = MutableStateFlow<String?>(null)

    init {
        refreshApps()
    }

    fun go(s: Screen) {
        screen.value = s
        when (s) {
            Screen.HOME -> refreshHome()
            Screen.RECEIVE -> startReceive()
            else -> {}
        }
    }

    fun finishOnboarding() {
        prefs.edit().putBoolean("onboarded", true).apply()
        go(if (shizuku.value == ShizukuState.READY) Screen.HOME else Screen.SETUP)
    }

    fun selectApp(app: WaApp) {
        selectedApp.value = app
        refreshHome()
    }

    private fun refreshApps() {
        val ctx = getApplication<Application>()
        val found = WaApp.entries.filter { Preflight.isInstalled(ctx, it) }
        installedApps.value = found
        if (found.isNotEmpty() && selectedApp.value !in found) selectedApp.value = found.first()
    }

    fun refreshHome() {
        refreshApps()
        ShizukuGate.refresh()
        if (shizuku.value != ShizukuState.READY) return
        viewModelScope.launch {
            localScan.value = runCatching { Preflight.scan(selectedApp.value) }.getOrNull()
        }
    }

    // ── Phone to phone ──

    private fun startReceive() {
        receivePreflight.value = null
        if (Demo.on) Demo.clear() // each demo run starts with an empty new phone
        viewModelScope.launch {
            receivePreflight.value = runCatching { Preflight.check(getApplication(), selectedApp.value, null) }.getOrNull()
        }
        TransferEngine.startReceiving()
    }

    /** Returns true if this was a Ferry code (so the camera can stop). */
    fun onScanned(text: String): Boolean {
        var ticket = Pairing.parseQr(text) ?: return false
        // Test builds on emulators: every emulator calls itself 10.0.2.15 and reaches your
        // computer at 10.0.2.2, where `adb emu redir` forwards to the other emulator.
        if (app.ferry.BuildConfig.DEBUG && isEmulator() && ticket.host == "10.0.2.15") {
            ticket = ticket.copy(host = "10.0.2.2")
        }
        TransferEngine.sendWithQr(ticket, selectedApp.value)
        return true
    }

    private fun isEmulator(): Boolean =
        android.os.Build.HARDWARE.contains("ranchu") || android.os.Build.HARDWARE.contains("goldfish") ||
            android.os.Build.FINGERPRINT.contains("generic") || android.os.Build.PRODUCT.contains("sdk")

    fun onTypedCode(input: String): Boolean {
        // Test builds also accept the whole pairing link, pasted, in place of scanning the QR.
        if (app.ferry.BuildConfig.DEBUG && input.trim().startsWith("ferry://")) return onScanned(input.trim())
        val code = Pairing.normalizeCode(input) ?: return false
        TransferEngine.sendWithCode(code, selectedApp.value)
        return true
    }

    fun pipDeparting() = TransferEngine.pipDeparting()
    fun confirmStart() = TransferEngine.confirmStart()

    fun leaveTransfer() {
        TransferEngine.reset()
        go(Screen.HOME)
    }

    fun cancelTransfer() {
        TransferEngine.cancel()
        go(Screen.HOME)
    }

    // ── Drive ──

    fun onDrivePicked(uri: Uri) {
        val ctx = getApplication<Application>()
        runCatching {
            ctx.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }
        val label = DocumentFile.fromTreeUri(ctx, uri)?.name ?: "Chosen folder"
        driveChoice.value = DriveChoice(uri, label, freeBytesFor(ctx, uri))
    }

    fun saveToDrive() {
        val choice = driveChoice.value ?: return
        DriveEngine.save(getApplication(), choice.uri, selectedApp.value, gzip.value)
    }

    fun onBackupFolderPicked(uri: Uri) {
        val ctx = getApplication<Application>()
        runCatching { ctx.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        val found = runCatching { DriveEngine.readInfo(ctx, uri) }.getOrNull()
        if (found == null) {
            message.value = "That folder isn't a Ferry backup. Pick the folder named Ferry_Backup_…"
            return
        }
        backupChoice.value = BackupChoice(found.first, found.second, null)
        viewModelScope.launch {
            val app = runCatching { WaApp.fromPackage(found.second.appPackage) }.getOrNull() ?: return@launch
            val pf = runCatching { Preflight.check(ctx, app, found.second.totalBytes) }.getOrNull()
            backupChoice.value = BackupChoice(found.first, found.second, pf)
        }
    }

    fun restore() {
        val c = backupChoice.value ?: return
        DriveEngine.restore(getApplication(), c.dir, c.info)
    }

    private fun freeBytesFor(ctx: Context, uri: Uri): Long? = runCatching {
        val doc = android.provider.DocumentsContract.buildDocumentUriUsingTree(uri, android.provider.DocumentsContract.getTreeDocumentId(uri))
        ctx.contentResolver.openFileDescriptor(doc, "r")?.use { pfd ->
            val st = android.system.Os.fstatvfs(pfd.fileDescriptor)
            st.f_bavail * st.f_bsize
        }
    }.getOrNull()
}
