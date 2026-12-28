package app.ferry.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.security.MessageDigest

/** Which WhatsApp we're working with, and where Android keeps its files. */
enum class WaApp(val packageName: String, val folderName: String, val label: String) {
    WHATSAPP("com.whatsapp", "WhatsApp", "WhatsApp"),
    BUSINESS("com.whatsapp.w4b", "WhatsApp Business", "WA Business"),
    /** Dummy data in Ferry's own storage, for demo mode in test builds. Not a real app. */
    DEMO("app.ferry.demo", "Demo", "Demo");

    /** Parent of the WhatsApp folder, e.g. /storage/emulated/0/Android/media/com.whatsapp */
    val mediaParent: String get() =
        if (this == DEMO) "/storage/emulated/0/Android/data/app.ferry/files/demo" else "/storage/emulated/0/Android/media/$packageName"
    val rootPath: String get() = "$mediaParent/$folderName"

    companion object {
        fun fromPackage(pkg: String): WaApp =
            entries.firstOrNull { it.packageName == pkg } ?: throw IllegalArgumentException("Unsupported package")
    }
}

@Serializable
data class FileHashRecord(val path: String, val size: Long, val sha256: String)

@Serializable
data class VerificationManifest(
    val format: Int = 1,
    val packageName: String,
    val createdAtMillis: Long,
    val fileCount: Int,
    val totalBytes: Long,
    val files: List<FileHashRecord>,
    val rootHash: String,
)

@Serializable
data class VerificationReport(
    val ok: Boolean,
    val expectedRoot: String? = null,
    val actualRoot: String = "",
    val verifiedFiles: Int = 0,
    val totalFiles: Int = 0,
    val mismatches: List<String> = emptyList(),
    val missing: List<String> = emptyList(),
    val error: String? = null,
)

@Serializable
data class ScanResult(
    val exists: Boolean,
    val fileCount: Int = 0,
    val totalBytes: Long = 0,
    val dbName: String? = null,
    val dbBytes: Long = 0,
)

@Serializable
data class TargetState(
    val folderExists: Boolean,
    /** True if WhatsApp has already been opened and made its own Databases. */
    val hasExistingChats: Boolean,
)

/** Envelope for every service reply, so errors survive the Binder boundary. */
@Serializable
data class Envelope(val ok: Boolean, val data: String? = null, val error: String? = null)

val FerryJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

object Hashing {
    const val MANIFEST_ENTRY = ".ferry_manifest.json"

    /** One hash over every file, in path order, so both sides agree on a single value. */
    fun rootHash(records: List<FileHashRecord>): String {
        val md = MessageDigest.getInstance("SHA-256")
        for (r in records.sortedBy { it.path }) {
            md.update("${r.path}\u0000${r.size}\u0000${r.sha256}\n".toByteArray(Charsets.UTF_8))
        }
        return hex(md.digest())
    }

    fun hex(bytes: ByteArray): String {
        val chars = CharArray(bytes.size * 2)
        val digits = "0123456789abcdef"
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xff
            chars[i * 2] = digits[v ushr 4]
            chars[i * 2 + 1] = digits[v and 0x0f]
        }
        return String(chars)
    }
}
