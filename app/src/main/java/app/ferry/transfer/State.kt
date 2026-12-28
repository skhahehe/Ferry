package app.ferry.transfer

import app.ferry.core.WaApp
import kotlinx.serialization.Serializable

enum class Side { SENDER, RECEIVER }
enum class Kind { PHONE, DRIVE_SAVE, DRIVE_RESTORE }

/** Everything the UI needs to draw the current step. */
sealed interface Phase {
    data object Idle : Phase

    /** New phone: QR and typed code are showing. */
    data class Listening(val qrPayload: String, val typedCode: String, val app: WaApp?) : Phase

    data class Connecting(val note: String) : Phase

    data class Connected(val side: Side, val words: Pair<String, String>, val summary: Summary) : Phase

    data class Moving(
        val kind: Kind,
        val side: Side,
        val bytes: Long,
        val totalBytes: Long,
        val files: Int,
        val totalFiles: Int,
        val bytesPerSecond: Double,
        val viaLabel: String,
    ) : Phase {
        val fraction: Float get() = if (totalBytes <= 0) 0f else (bytes.toDouble() / totalBytes).toFloat().coerceIn(0f, 1f)
    }

    data class Done(
        val kind: Kind,
        val side: Side,
        val verifiedFiles: Int,
        val totalFiles: Int,
        val app: WaApp,
        val savedTo: String? = null,
        val details: TransferDetails? = null,
    ) : Phase

    data class Failed(val message: String, val detail: String? = null) : Phase
}

data class Summary(val app: WaApp, val totalBytes: Long, val fileCount: Int)

/** What "Check details" shows once a move is finished. */
data class TransferDetails(
    val via: String,
    val streams: Int,
    val bytes: Long,
    val files: Int,
    val durationMs: Long,
    val rootHash: String,
    val encrypted: Boolean,
    val parts: Int = 1,
) {
    val bytesPerSecond: Double get() = if (durationMs <= 0) 0.0 else bytes * 1000.0 / durationMs
}

@Serializable
data class Start(val streams: Int)

@Serializable
data class Hello(val appPackage: String, val totalBytes: Long, val fileCount: Int)

@Serializable
data class HelloAck(val ok: Boolean, val reason: String? = null)

@Serializable
data class Depart(val arriveInMs: Long)

@Serializable
data class EndOfData(val rootHash: String, val fileCount: Int, val totalBytes: Long)

fun formatBytes(b: Long): String = when {
    b >= 1L shl 30 -> "%.2f GB".format(b / 1073741824.0)
    b >= 1L shl 20 -> "%.0f MB".format(b / 1048576.0)
    b >= 1L shl 10 -> "%.0f KB".format(b / 1024.0)
    else -> "$b bytes"
}

fun formatCount(n: Int): String = "%,d".format(n)
