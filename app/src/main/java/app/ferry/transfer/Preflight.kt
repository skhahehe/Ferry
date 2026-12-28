package app.ferry.transfer

import android.content.Context
import android.content.pm.PackageManager
import android.os.Environment
import android.os.StatFs
import app.ferry.core.FerryJson
import app.ferry.core.ScanResult
import app.ferry.core.TargetState
import app.ferry.core.WaApp
import app.ferry.shizuku.ShizukuGate
import app.ferry.shizuku.unwrap

/** Checks the new phone before anything is written. */
data class PreflightResult(
    val app: WaApp,
    val installed: Boolean,
    val freeBytes: Long,
    val neededBytes: Long?,
    val hasExistingChats: Boolean,
) {
    val enoughSpace: Boolean get() = neededBytes == null || freeBytes >= neededBytes
    val ready: Boolean get() = installed && enoughSpace && !hasExistingChats

    /** Plain words for the first thing that's wrong, or null if all good. */
    val problem: String?
        get() = when {
            !installed && (app == WaApp.DEMO || Demo.on) -> "One phone is in demo mode and the other isn't. Set both the same in Ferry's Settings."
            !installed -> "${app.label} isn't installed on this phone yet. Install it, but don't open it."
            hasExistingChats && app == WaApp.DEMO -> "This phone already has dummy chats. Delete them in Settings › Demo mode."
            hasExistingChats -> "${app.label} has already been opened here and started fresh. Clear its storage in Settings › Apps, then try again."
            !enoughSpace -> "This phone needs ${formatBytes(neededBytes!! - freeBytes)} more free space."
            else -> null
        }
}

object Preflight {
    const val HEADROOM = 512L * 1024 * 1024

    /** In demo mode the dummy data is the only thing Ferry will move, and only then: it never mixes with real chats. */
    fun isInstalled(context: Context, app: WaApp): Boolean = if (Demo.on || app == WaApp.DEMO) Demo.on && app == WaApp.DEMO else try {
        context.packageManager.getPackageInfo(app.packageName, 0); true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    fun freeBytes(): Long = StatFs(Environment.getExternalStorageDirectory().path).availableBytes

    suspend fun check(context: Context, app: WaApp, incomingBytes: Long?): PreflightResult {
        val installed = isInstalled(context, app)
        val target = if (installed) {
            FerryJson.decodeFromString(TargetState.serializer(), unwrap(ShizukuGate.service().inspectTarget(app.packageName)))
        } else TargetState(folderExists = false, hasExistingChats = false)
        return PreflightResult(
            app = app,
            installed = installed,
            freeBytes = freeBytes(),
            neededBytes = incomingBytes?.let { it + HEADROOM },
            hasExistingChats = target.hasExistingChats,
        )
    }

    suspend fun scan(app: WaApp): ScanResult =
        FerryJson.decodeFromString(ScanResult.serializer(), unwrap(ShizukuGate.service().scan(app.packageName)))
}
