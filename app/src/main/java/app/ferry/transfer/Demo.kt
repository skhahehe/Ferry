package app.ferry.transfer

import android.os.ParcelFileDescriptor
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.ferry.BuildConfig
import app.ferry.core.WaApp
import app.ferry.settings.Prefs
import app.ferry.shizuku.BackupUserService
import app.ferry.shizuku.IProgressListener
import app.ferry.shizuku.ShizukuGate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import java.io.File

/**
 * Demo mode, in test builds only: a real move of dummy files, needing nothing but Ferry on
 * both phones. Only the folder is different: [WaApp.DEMO] lives in Ferry's own storage, so
 * no Shizuku is needed and WhatsApp's folder is never touched. Pairing, Wi‑Fi Direct,
 * encryption, file checks and speeds are the real ones.
 */
object Demo {
    val on: Boolean get() = BuildConfig.DEBUG && Prefs.demoMode

    /** What the dummy chats are doing right now, for Settings. Null when there's nothing to say. */
    var status by mutableStateOf<String?>(null)
        private set
    var making by mutableStateOf(false)
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private val home get() = File(WaApp.DEMO.mediaParent)

    fun turn(on: Boolean) {
        Prefs.saveDemoMode(on)
        ShizukuGate.refresh()
    }

    /** Replaces this phone's dummy chats with [bytes] of new ones. */
    fun make(bytes: Long) {
        clear()
        val needed = bytes + Preflight.HEADROOM - Preflight.freeBytes()
        if (needed > 0) {
            status = "This phone needs ${formatBytes(needed)} more free space."
            return
        }
        status = "Making dummy chats…"
        val previous = job
        job = scope.launch {
            previous?.join() // a cancelled one may still be tidying up
            making = true
            // Made under another name, so a half-made set can never be sent.
            val draft = File(home, "making")
            try {
                fill(draft, bytes) { done ->
                    ensureActive()
                    status = "Making dummy chats… ${done * 100 / bytes}%"
                }
                check(draft.renameTo(File(WaApp.DEMO.rootPath))) { "Couldn't save the dummy chats." }
                status = "${formatBytes(bytes)} ready to send from this phone."
            } catch (e: java.io.IOException) {
                draft.deleteRecursively()
                status = "Couldn't make dummy chats: ${e.message}"
            } catch (e: IllegalStateException) {
                if (e !is kotlinx.coroutines.CancellationException) status = e.message
                draft.deleteRecursively()
            } finally {
                making = false
            }
        }
    }

    /** Deletes the dummy chats. They're renamed first, so they're gone at once however many there are. */
    fun clear() {
        job?.cancel()
        status = null
        home.renameTo(File(home.path + "_old_" + System.nanoTime()))
        scope.launch {
            home.parentFile?.listFiles { f -> f.name.startsWith(home.name + "_old_") }?.forEach { it.deleteRecursively() }
        }
    }

    /**
     * Writes exactly [bytes] of files into [root], mixed like a real WhatsApp folder: one
     * database, many photos and voice notes, and videos for about half the size. Random
     * content, so nothing along the way can compress it and flatter the speed.
     */
    fun fill(root: File, bytes: Long, onProgress: (Long) -> Unit = {}) {
        val random = java.security.SecureRandom() // native code: Kotlin's Random makes only ~4 MB/s in a debug build
        val buffer = ByteArray(1 shl 20)
        var left = bytes
        fun write(path: String, size: Int) {
            val file = File(root, path).apply { parentFile!!.mkdirs() }
            var todo = minOf(size.toLong(), left).toInt()
            left -= todo
            file.outputStream().use { out ->
                while (todo > 0) {
                    random.nextBytes(buffer)
                    val n = minOf(todo, buffer.size)
                    out.write(buffer, 0, n)
                    todo -= n
                }
            }
            onProgress(bytes - left)
        }
        write("Databases/msgstore.db.crypt15", minOf(8L shl 20, bytes / 10).toInt())
        write("Media/WhatsApp Documents/Ünïcödé file name with spaces.pdf", 300_000)
        var i = 0
        while (left > 0) {
            when {
                i % 60 == 59 -> write("Media/WhatsApp Video/VID-DEMO-$i.mp4", 12 shl 20)
                i % 4 == 0 -> write("Media/WhatsApp Voice Notes/PTT-DEMO-$i.opus", 20_000 + random.nextInt(30_000))
                else -> write("Media/WhatsApp Images/IMG-DEMO-$i.jpg", 200_000 + random.nextInt(130_000))
            }
            i++
        }
    }
}

/**
 * The code that normally runs inside Shizuku, run in Ferry's own process on Ferry's own
 * folder. Callers close their end of the pipe once the service has "its own copy": across
 * processes that copy is automatic, here it has to be made.
 */
class DemoService : BackupUserService() {
    override fun forceStop(packageName: String) {}

    /** The real service quits its own (shell) process here. This one runs in Ferry's: never exit it. */
    override fun destroy() {}

    override fun streamTar(packageName: String, output: ParcelFileDescriptor, gzip: Boolean, listener: IProgressListener?) =
        super.streamTar(packageName, output.dup(), gzip, listener)

    override fun extractTar(packageName: String, input: ParcelFileDescriptor, listener: IProgressListener?) =
        super.extractTar(packageName, input.dup(), listener)
}
