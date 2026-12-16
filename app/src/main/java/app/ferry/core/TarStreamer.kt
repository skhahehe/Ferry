package app.ferry.core

import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream
import org.apache.commons.compress.compressors.gzip.GzipParameters
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.zip.Deflater

/**
 * Streams a folder as a tar straight into [out], hashing each file as it goes.
 * Nothing is staged on disk. The manifest is appended as the final entry.
 */
object TarStreamer {

    private const val BUFFER = 256 * 1024

    fun stream(
        app: WaApp,
        root: File,
        out: OutputStream,
        gzip: Boolean,
        onProgress: (bytes: Long, files: Int) -> Unit,
    ): VerificationManifest {
        require(root.isDirectory) { "${app.label} folder not found" }
        val base = root.parentFile!!.canonicalFile

        val buffered = BufferedOutputStream(out, 1 shl 20)
        val sink: OutputStream = if (gzip) {
            GzipCompressorOutputStream(buffered, GzipParameters().apply { compressionLevel = Deflater.BEST_SPEED })
        } else buffered

        val records = ArrayList<FileHashRecord>(16_384)
        var totalBytes = 0L
        var lastReport = 0L
        val buf = ByteArray(BUFFER)
        val md = MessageDigest.getInstance("SHA-256")

        TarArchiveOutputStream(sink).use { tar ->
            tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
            tar.setBigNumberMode(TarArchiveOutputStream.BIGNUMBER_POSIX)
            tar.setAddPaxHeadersForNonAsciiNames(true)

            root.walkTopDown()
                .onEnter { dir -> !isSymlink(dir) }
                .sortedBy { it.path }
                .forEach { f ->
                    if (isSymlink(f)) return@forEach
                    val rel = f.canonicalFile.relativeTo(base).invariantSeparatorsPath
                    if (f.isDirectory) {
                        val e = TarArchiveEntry("$rel/")
                        e.setModTime(f.lastModified())
                        tar.putArchiveEntry(e)
                        tar.closeArchiveEntry()
                        return@forEach
                    }
                    // Size is fixed when the entry is written. Copy exactly that many bytes
                    // so a file that changes mid-read can't corrupt the archive.
                    val size = f.length()
                    val e = TarArchiveEntry(rel)
                    e.size = size
                    e.setModTime(f.lastModified())
                    tar.putArchiveEntry(e)
                    md.reset()
                    var remaining = size
                    FileInputStream(f).use { input ->
                        while (remaining > 0) {
                            val n = input.read(buf, 0, minOf(buf.size.toLong(), remaining).toInt())
                            if (n < 0) break
                            md.update(buf, 0, n)
                            tar.write(buf, 0, n)
                            remaining -= n
                            totalBytes += n
                            if (totalBytes - lastReport >= 4L * 1024 * 1024) {
                                lastReport = totalBytes
                                onProgress(totalBytes, records.size)
                            }
                        }
                    }
                    if (remaining > 0) {
                        // File shrank while we read it: pad with zeros and record what we wrote.
                        val zeros = ByteArray(minOf(BUFFER.toLong(), remaining).toInt())
                        while (remaining > 0) {
                            val n = minOf(zeros.size.toLong(), remaining).toInt()
                            md.update(zeros, 0, n)
                            tar.write(zeros, 0, n)
                            remaining -= n
                        }
                    }
                    tar.closeArchiveEntry()
                    records += FileHashRecord(rel, size, Hashing.hex(md.digest()))
                }

            val manifest = VerificationManifest(
                packageName = app.packageName,
                createdAtMillis = System.currentTimeMillis(),
                fileCount = records.size,
                totalBytes = records.sumOf { it.size },
                files = records,
                rootHash = Hashing.rootHash(records),
            )
            val json = FerryJson.encodeToString(VerificationManifest.serializer(), manifest).toByteArray()
            val me = TarArchiveEntry(Hashing.MANIFEST_ENTRY)
            me.size = json.size.toLong()
            me.setModTime(System.currentTimeMillis())
            tar.putArchiveEntry(me)
            tar.write(json)
            tar.closeArchiveEntry()
            tar.finish()
            onProgress(totalBytes, records.size)
            return manifest
        }
    }

    private fun isSymlink(f: File): Boolean = try {
        java.nio.file.Files.isSymbolicLink(f.toPath())
    } catch (_: Throwable) {
        false
    }
}
