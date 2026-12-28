package app.ferry.shizuku

import android.content.Context
import android.os.ParcelFileDescriptor
import androidx.annotation.Keep
import app.ferry.core.Envelope
import app.ferry.core.FerryJson
import app.ferry.core.ScanResult
import app.ferry.core.TarExtractor
import app.ferry.core.TarStreamer
import app.ferry.core.TargetState
import app.ferry.core.VerificationManifest
import app.ferry.core.VerificationReport
import app.ferry.core.WaApp
import java.io.File
import kotlin.system.exitProcess

/**
 * Runs in a separate process started by Shizuku as the shell user (UID 2000).
 * Only this process touches WhatsApp's folder. All bulk data moves through file
 * descriptors handed over by the app, so USB drives and sockets never need shell access.
 */
@Keep
open class BackupUserService() : IBackupService.Stub() {

    @Keep
    constructor(@Suppress("UNUSED_PARAMETER") context: Context) : this()

    override fun destroy() {
        exitProcess(0)
    }

    override fun scan(packageName: String): String = envelope {
        val app = WaApp.fromPackage(packageName)
        val root = File(app.rootPath)
        if (!root.isDirectory) {
            FerryJson.encodeToString(ScanResult.serializer(), ScanResult(exists = false))
        } else {
            var count = 0
            var bytes = 0L
            root.walkTopDown().filter { it.isFile }.forEach { count++; bytes += it.length() }
            val db = File(root, "Databases").listFiles()
                ?.filter { it.isFile && it.name.startsWith("msgstore.db.crypt") }
                ?.maxByOrNull { it.lastModified() }
            FerryJson.encodeToString(
                ScanResult.serializer(),
                ScanResult(true, count, bytes, db?.name?.substringAfterLast('.'), db?.length() ?: 0),
            )
        }
    }

    override fun inspectTarget(packageName: String): String = envelope {
        val app = WaApp.fromPackage(packageName)
        val root = File(app.rootPath)
        val dbFiles = File(root, "Databases").listFiles()?.any { it.isFile } == true
        FerryJson.encodeToString(TargetState.serializer(), TargetState(root.exists(), dbFiles))
    }

    override fun forceStop(packageName: String) {
        WaApp.fromPackage(packageName) // validates
        runCatching {
            Runtime.getRuntime().exec(arrayOf("am", "force-stop", packageName)).waitFor()
        }
    }

    override fun streamTar(packageName: String, output: ParcelFileDescriptor, gzip: Boolean, listener: IProgressListener?): String =
        envelope {
            val app = WaApp.fromPackage(packageName)
            runCatching { listener?.onProgress(0, 0) } // tells the app it can close its copy of the pipe
            val manifest = ParcelFileDescriptor.AutoCloseOutputStream(output).use { os ->
                TarStreamer.stream(app, File(app.rootPath), os, gzip) { b, f -> runCatching { listener?.onProgress(b, f) } }
            }
            FerryJson.encodeToString(VerificationManifest.serializer(), manifest)
        }

    override fun extractTar(packageName: String, input: ParcelFileDescriptor, listener: IProgressListener?): String =
        envelope {
            val app = WaApp.fromPackage(packageName)
            runCatching { listener?.onProgress(0, 0) }
            val report = ParcelFileDescriptor.AutoCloseInputStream(input).use { ins ->
                TarExtractor.extract(
                    app, File(app.mediaParent), ins,
                    commit = { runCatching { Runtime.getRuntime().exec(arrayOf("sync")).waitFor() } },
                ) { b, f -> runCatching { listener?.onProgress(b, f) } }
            }
            FerryJson.encodeToString(VerificationReport.serializer(), report)
        }

    private inline fun envelope(block: () -> String): String {
        val env = try {
            Envelope(ok = true, data = block())
        } catch (t: Throwable) {
            Envelope(ok = false, error = friendly(t))
        }
        return FerryJson.encodeToString(Envelope.serializer(), env)
    }

    private fun friendly(t: Throwable): String {
        val msg = t.message ?: t.javaClass.simpleName
        return when {
            msg.contains("EPIPE") || msg.contains("Broken pipe") -> "The other side stopped reading."
            msg.contains("ENOSPC") -> "This phone ran out of space."
            else -> msg
        }
    }
}
