package app.ferry.core

import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.PushbackInputStream
import java.security.MessageDigest

/**
 * Extracts a Ferry tar (or tar.gz) into a hidden staging folder next to the target,
 * hashing every byte as it lands. Only if every file matches the manifest does the
 * staging folder replace the real one. A failed restore leaves nothing behind.
 */
object TarExtractor {

    private const val BUFFER = 256 * 1024

    /**
     * [commit] runs after every file checks out and before anything is moved into place.
     * On the phone it flushes everything to storage once, which is far faster than
     * syncing 12,000 files one by one and just as safe: nothing is visible until the move.
     */
    fun extract(
        app: WaApp,
        targetParent: File,
        input: InputStream,
        commit: () -> Unit = {},
        onProgress: (Long, Int) -> Unit,
    ): VerificationReport {
        targetParent.mkdirs()
        val staging = File(targetParent, ".ferry_staging_${System.currentTimeMillis()}")
        check(staging.mkdirs()) { "Couldn't create a staging folder" }
        val stagingCanon = staging.canonicalPath + File.separator

        try {
            val pushback = PushbackInputStream(BufferedInputStream(input, 1 shl 20), 2)
            val magic = ByteArray(2)
            val got = pushback.read(magic)
            if (got > 0) pushback.unread(magic, 0, got)
            val isGzip = got == 2 && magic[0] == 0x1f.toByte() && magic[1] == 0x8b.toByte()
            val source: InputStream = if (isGzip) GzipCompressorInputStream(pushback, true) else pushback

            var manifest: VerificationManifest? = null
            val actual = ArrayList<FileHashRecord>(16_384)
            val buf = ByteArray(BUFFER)
            val md = MessageDigest.getInstance("SHA-256")
            var bytes = 0L
            var lastReport = 0L

            TarArchiveInputStream(source).use { tar ->
                while (true) {
                    val entry = tar.nextEntry ?: break
                    val name = entry.name
                    if (name == Hashing.MANIFEST_ENTRY) {
                        manifest = FerryJson.decodeFromString(VerificationManifest.serializer(), tar.readBytes().decodeToString())
                        continue
                    }
                    if (name.startsWith("/") || name.split('/').any { it == ".." }) {
                        throw SecurityException("Unsafe path in archive: $name")
                    }
                    val dest = File(staging, name)
                    val canon = dest.canonicalPath
                    if (canon + File.separator != stagingCanon && !canon.startsWith(stagingCanon)) {
                        throw SecurityException("Unsafe path in archive: $name")
                    }

                    if (entry.isDirectory) {
                        dest.mkdirs()
                        continue
                    }
                    if (!entry.isFile) continue // skip links and devices
                    dest.parentFile?.mkdirs()
                    md.reset()
                    var size = 0L
                    FileOutputStream(dest).use { out ->
                        while (true) {
                            val n = tar.read(buf)
                            if (n < 0) break
                            md.update(buf, 0, n)
                            out.write(buf, 0, n)
                            size += n
                            bytes += n
                            if (bytes - lastReport >= 4L * 1024 * 1024) {
                                lastReport = bytes
                                onProgress(bytes, actual.size)
                            }
                        }
                    }
                    dest.setLastModified(entry.modTime.time)
                    actual += FileHashRecord(name.trimEnd('/'), size, Hashing.hex(md.digest()))
                }
            }
            onProgress(bytes, actual.size)

            val m = manifest
                ?: return fail(staging, VerificationReport(ok = false, error = "This archive has no Ferry manifest, so it can't be checked."))

            val expected = m.files.associateBy { it.path }
            val got2 = actual.associateBy { it.path }
            val mismatches = actual.filter { a -> expected[a.path]?.let { it.sha256 != a.sha256 || it.size != a.size } ?: false }.map { it.path }
            val missing = m.files.filter { it.path !in got2 }.map { it.path }
            val actualRoot = Hashing.rootHash(actual.filter { it.path in expected })
            val ok = mismatches.isEmpty() && missing.isEmpty() && actualRoot == m.rootHash
            val report = VerificationReport(
                ok = ok,
                expectedRoot = m.rootHash,
                actualRoot = actualRoot,
                verifiedFiles = actual.size - mismatches.size,
                totalFiles = m.fileCount,
                mismatches = mismatches.take(50),
                missing = missing.take(50),
            )
            if (!ok) return fail(staging, report)
            commit()

            val stagedRoot = File(staging, app.folderName)
            val finalRoot = File(targetParent, app.folderName)
            moveInto(stagedRoot, finalRoot)
            staging.deleteRecursively()
            return report
        } catch (t: Throwable) {
            staging.deleteRecursively()
            throw t
        }
    }

    private fun fail(staging: File, report: VerificationReport): VerificationReport {
        staging.deleteRecursively()
        return report
    }

    /** Rename when possible (same filesystem, instant); merge into an existing empty skeleton. */
    private fun moveInto(src: File, dst: File) {
        if (!dst.exists()) {
            dst.parentFile?.mkdirs()
            if (src.renameTo(dst)) return
        }
        dst.mkdirs()
        src.listFiles()?.forEach { child ->
            val target = File(dst, child.name)
            if (child.isDirectory) {
                moveInto(child, target)
            } else {
                if (target.exists()) target.delete()
                if (!child.renameTo(target)) {
                    child.copyTo(target, overwrite = true)
                    target.setLastModified(child.lastModified())
                    child.delete()
                }
            }
        }
        src.delete()
    }
}
