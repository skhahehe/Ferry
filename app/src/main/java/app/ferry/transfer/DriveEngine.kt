package app.ferry.transfer

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.OsConstants
import androidx.documentfile.provider.DocumentFile
import app.ferry.core.FerryJson
import app.ferry.core.VerificationManifest
import app.ferry.core.VerificationReport
import app.ferry.core.WaApp
import app.ferry.shizuku.ShizukuGate
import app.ferry.shizuku.unwrap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Sidecar describing a saved backup, so restore can check space before reading anything. */
@Serializable
data class DriveBackupInfo(
    val format: Int = 1,
    val appPackage: String,
    val createdAtMillis: Long,
    val totalBytes: Long,
    val fileCount: Int,
    val rootHash: String,
    val gzip: Boolean,
    val parts: List<String>,
)

/**
 * Saves a self-contained backup folder to any place the person picks (USB drive,
 * SD card, internal storage), and restores from one. The tar stream is produced and
 * consumed by the Shizuku service; this process only moves bytes to and from the drive.
 */
object DriveEngine {
    /** Just under 4 GiB, so FAT32 drives work without the person needing to know about it. */
    private const val PART_LIMIT = 3_900L * 1024 * 1024
    private const val INFO_FILE = "ferry.json"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun save(context: Context, treeUri: Uri, app: WaApp, gzip: Boolean) {
        TransferEngine.reset()
        TransferEngine.publish(Phase.Connecting("Getting ready…"))
        scope.launch {
            try {
                val service = ShizukuGate.service()
                val scan = Preflight.scan(app)
                if (!scan.exists) return@launch TransferEngine.fail("There's no ${app.label} folder on this phone to save.")
                val root = DocumentFile.fromTreeUri(context, treeUri) ?: return@launch TransferEngine.fail("Couldn't open that folder.")
                val stamp = SimpleDateFormat("yyyy-MM-dd_HHmm", Locale.US).format(Date())
                val dir = root.createDirectory("Ferry_Backup_$stamp") ?: return@launch TransferEngine.fail("Couldn't create a folder there. Is the drive read-only?")
                val baseName = if (gzip) "whatsapp_backup.tar.gz" else "whatsapp_backup.tar"

                service.forceStop(app.packageName)
                TransferService.start(context, "Saving to your drive")
                val startedAt = android.os.SystemClock.elapsedRealtime()
                val progress = TransferEngine.ProgressTracker(Kind.DRIVE_SAVE, Side.SENDER, scan.totalBytes, scan.fileCount, "To your drive")
                val pipe = TransferEngine.bigPipe()
                val started = CompletableDeferred<Unit>()
                val streaming = async {
                    try {
                        FerryJson.decodeFromString(
                            VerificationManifest.serializer(),
                            unwrap(service.streamTar(app.packageName, pipe[1], gzip, TransferEngine.listener { bytes, files ->
                                started.complete(Unit)
                                progress.files = files
                                if (gzip && bytes > 0) progress.setAbsolute(bytes)
                            })),
                        )
                    } finally {
                        started.complete(Unit)
                    }
                }
                started.await()
                pipe[1].close()

                val splitter = SplitWriter(context, dir, baseName)
                try {
                    ParcelFileDescriptor.AutoCloseInputStream(pipe[0]).use { input ->
                        val buf = ByteArray(1 shl 20)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            splitter.write(buf, 0, n)
                            if (!gzip) progress.add(n.toLong())
                        }
                    }
                } finally {
                    splitter.close()
                }
                val manifest = streaming.await()

                TransferEngine.publish(Phase.Moving(Kind.DRIVE_SAVE, Side.SENDER, scan.totalBytes, scan.totalBytes, scan.fileCount, scan.fileCount, 0.0, "Adding the restore guide"))
                writeText(context, dir, "manifest.sha256", sha256Listing(manifest))
                writeText(
                    context, dir, INFO_FILE,
                    FerryJson.encodeToString(
                        DriveBackupInfo.serializer(),
                        DriveBackupInfo(1, app.packageName, manifest.createdAtMillis, manifest.totalBytes, manifest.fileCount, manifest.rootHash, gzip, splitter.partNames),
                    ),
                )
                copyOwnApk(context, dir)
                writeText(context, dir, "RESTORE_INSTRUCTIONS.txt", RestoreGuide.text(app, splitter.partNames, gzip))

                TransferService.stop(context)
                TransferEngine.publish(
                    Phase.Done(
                        Kind.DRIVE_SAVE, Side.SENDER, manifest.fileCount, manifest.fileCount, app, dir.name,
                        TransferDetails("To your drive", 1, manifest.totalBytes, manifest.fileCount, android.os.SystemClock.elapsedRealtime() - startedAt, manifest.rootHash, encrypted = false, parts = splitter.partNames.size),
                    ),
                )
            } catch (e: Throwable) {
                TransferEngine.fail(driveMessage(e), e.message)
            }
        }
    }

    fun readInfo(context: Context, treeUri: Uri): Pair<DocumentFile, DriveBackupInfo>? {
        val dir = DocumentFile.fromTreeUri(context, treeUri) ?: return null
        val info = dir.findFile(INFO_FILE) ?: return null
        val text = context.contentResolver.openInputStream(info.uri)?.use { it.readBytes().decodeToString() } ?: return null
        return dir to FerryJson.decodeFromString(DriveBackupInfo.serializer(), text)
    }

    fun restore(context: Context, dir: DocumentFile, info: DriveBackupInfo) {
        TransferEngine.reset()
        TransferEngine.publish(Phase.Connecting("Checking this phone…"))
        scope.launch {
            try {
                val app = WaApp.fromPackage(info.appPackage)
                val pf = Preflight.check(context, app, info.totalBytes)
                if (!pf.ready) return@launch TransferEngine.fail(pf.problem ?: "This phone isn't ready.")
                val parts = info.parts.map { name -> dir.findFile(name) ?: return@launch TransferEngine.fail("Part \"$name\" is missing from the backup folder.") }

                val service = ShizukuGate.service()
                TransferService.start(context, "Restoring your chats")
                val startedAt = android.os.SystemClock.elapsedRealtime()
                val progress = TransferEngine.ProgressTracker(Kind.DRIVE_RESTORE, Side.RECEIVER, info.totalBytes, info.fileCount, "From your drive")
                val pipe = TransferEngine.bigPipe()
                val started = CompletableDeferred<Unit>()
                val extraction = async {
                    try {
                        FerryJson.decodeFromString(
                            VerificationReport.serializer(),
                            unwrap(service.extractTar(app.packageName, pipe[0], TransferEngine.listener { bytes, files ->
                                started.complete(Unit)
                                progress.files = files
                                if (bytes > 0) progress.setAbsolute(bytes)
                            })),
                        )
                    } finally {
                        started.complete(Unit)
                    }
                }
                started.await()
                pipe[0].close()
                ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]).use { out ->
                    val buf = ByteArray(1 shl 20)
                    for (part in parts) {
                        context.contentResolver.openInputStream(part.uri)!!.use { input ->
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                            }
                        }
                    }
                }
                TransferEngine.publish(Phase.Moving(Kind.DRIVE_RESTORE, Side.RECEIVER, info.totalBytes, info.totalBytes, info.fileCount, info.fileCount, 0.0, "Checking the last files"))
                val report = extraction.await()
                TransferService.stop(context)
                if (report.ok && report.expectedRoot == info.rootHash) {
                    TransferEngine.publish(
                        Phase.Done(
                            Kind.DRIVE_RESTORE, Side.RECEIVER, report.verifiedFiles, report.totalFiles, app,
                            details = TransferDetails("From your drive", 1, info.totalBytes, report.verifiedFiles, android.os.SystemClock.elapsedRealtime() - startedAt, report.actualRoot, encrypted = false, parts = info.parts.size),
                        ),
                    )
                } else {
                    TransferEngine.fail("Some files in the backup are damaged, so nothing was changed on this phone.", report.error)
                }
            } catch (e: Throwable) {
                TransferEngine.fail(driveMessage(e), e.message)
            }
        }
    }

    private fun driveMessage(e: Throwable): String {
        val errno = generateSequence(e) { it.cause }.filterIsInstance<ErrnoException>().firstOrNull()?.errno
        return when (errno) {
            OsConstants.EFBIG -> "This drive can't hold files that big. Format it as exFAT, or save to the phone's storage first."
            OsConstants.ENOSPC -> "The drive is full."
            else -> e.message ?: "Something went wrong with the drive."
        }
    }

    private fun sha256Listing(m: VerificationManifest): String = buildString {
        append("# Ferry backup of ").append(m.packageName).append('\n')
        append("# ROOT_HASH ").append(m.rootHash).append('\n')
        append("# Check after extracting: sha256sum -c manifest.sha256\n")
        for (f in m.files) append(f.sha256).append("  ").append(f.path).append('\n')
    }

    private fun writeText(context: Context, dir: DocumentFile, name: String, text: String) {
        val f = dir.createFile("application/octet-stream", name) ?: throw IOException("Couldn't write $name")
        context.contentResolver.openOutputStream(f.uri, "w")!!.use { it.write(text.toByteArray()) }
    }

    private fun copyOwnApk(context: Context, dir: DocumentFile) {
        val src = File(context.applicationInfo.sourceDir)
        val f = dir.createFile("application/vnd.android.package-archive", "Ferry.apk") ?: return
        context.contentResolver.openOutputStream(f.uri, "w")!!.use { out -> FileInputStream(src).use { it.copyTo(out, 1 shl 20) } }
    }

    /** Writes parts of at most [PART_LIMIT] bytes: name.001, name.002… only when the backup needs more than one. */
    private class SplitWriter(val context: Context, val dir: DocumentFile, val baseName: String) {
        val partNames = mutableListOf<String>()
        private var current: OutputStream? = null
        private var written = 0L
        private var firstFile: DocumentFile? = null

        fun write(b: ByteArray, off: Int, len: Int) {
            var o = off
            var l = len
            while (l > 0) {
                if (current == null || written >= PART_LIMIT) next()
                val n = minOf(l.toLong(), PART_LIMIT - written).toInt()
                current!!.write(b, o, n)
                written += n; o += n; l -= n
            }
        }

        private fun next() {
            current?.close()
            if (partNames.size == 1) {
                // A second part is needed: rename the first one to .001.
                firstFile?.renameTo("$baseName.001")
                partNames[0] = "$baseName.001"
            }
            val name = if (partNames.isEmpty()) baseName else "$baseName.%03d".format(partNames.size + 1)
            val f = dir.createFile("application/octet-stream", name) ?: throw IOException("Couldn't create $name")
            if (partNames.isEmpty()) firstFile = f
            partNames += name
            current = BufferedOutputStream(context.contentResolver.openOutputStream(f.uri, "w")!!, 1 shl 20)
            written = 0
        }

        fun close() {
            current?.close()
            current = null
        }
    }
}
