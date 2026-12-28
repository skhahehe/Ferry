package app.ferry.transfer

import android.content.Context
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import app.ferry.core.FerryJson
import app.ferry.core.ScanResult
import app.ferry.core.VerificationManifest
import app.ferry.core.VerificationReport
import app.ferry.core.WaApp
import app.ferry.net.LocalNetwork
import app.ferry.net.WifiDirect
import app.ferry.settings.Prefs
import app.ferry.shizuku.IProgressListener
import app.ferry.shizuku.ShizukuGate
import app.ferry.shizuku.unwrap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import java.io.InputStream
import java.io.OutputStream

/** Everything the transfer protocol needs from the phone it runs on. */
interface TransferPlatform {
    /** Milliseconds, for durations (elapsedRealtime on Android). */
    fun now(): Long
    /** Milliseconds on the clock the UI animates with (uptimeMillis on Android). */
    fun uptime(): Long

    fun startService(title: String, waiting: Boolean = false)
    fun retitleService(title: String)
    fun updateService(percent: Int)
    fun stopService()

    fun localIpv4(): String?
    suspend fun createDirectGroup(): WifiDirect.Group?
    fun removeDirectGroup()
    fun directAvailable(): Boolean
    suspend fun joinDirect(ssid: String, passphrase: String): Boolean
    fun advertise(port: Int, hint: String): AutoCloseable?
    suspend fun find(hint: String): Pair<String, Int>?

    /** A fixed listening port (test builds), or null for any free port. */
    val fixedPort: Int?
    val dataStreams: Int
    val preferSameWifi: Boolean

    suspend fun scan(app: WaApp): ScanResult
    suspend fun preflight(app: WaApp, incomingBytes: Long?): PreflightResult
    suspend fun forceStop(app: WaApp)

    /** Produces WhatsApp's folder as a tar for [consume] to read; returns its manifest. */
    suspend fun streamTar(app: WaApp, onFiles: (Int) -> Unit, consume: suspend (InputStream) -> Unit): VerificationManifest

    /** Extracts the tar that [produce] writes, checks every file, returns the result. */
    suspend fun extractTar(app: WaApp, onFiles: (Int) -> Unit, produce: suspend (OutputStream) -> Unit): VerificationReport
}

/** The real phone: Shizuku for WhatsApp's folder, Wi‑Fi Direct, NSD, the foreground service. */
object AndroidTransferPlatform : TransferPlatform {
    lateinit var context: Context

    override fun now() = SystemClock.elapsedRealtime()
    override fun uptime() = SystemClock.uptimeMillis()

    override fun startService(title: String, waiting: Boolean) = TransferService.start(context, title, waiting)
    override fun retitleService(title: String) = TransferService.retitle(context, title)
    override fun updateService(percent: Int) = TransferService.update(context, percent)
    override fun stopService() = TransferService.stop(context)

    override fun localIpv4() = LocalNetwork.localIpv4()
    override suspend fun createDirectGroup() = WifiDirect.createGroup(context)
    override fun removeDirectGroup() = WifiDirect.removeGroup()
    override fun directAvailable() = WifiDirect.available(context)
    override suspend fun joinDirect(ssid: String, passphrase: String) = WifiDirect.join(context, ssid, passphrase)
    override fun advertise(port: Int, hint: String): AutoCloseable {
        val ad = LocalNetwork.advertise(context, port, hint)
        return AutoCloseable { ad.stop() }
    }
    override suspend fun find(hint: String) = LocalNetwork.find(context, hint)

    override val fixedPort: Int? get() = if (app.ferry.BuildConfig.DEBUG) TransferEngine.DEBUG_PORT else null
    override val dataStreams: Int get() = Prefs.dataStreams
    override val preferSameWifi: Boolean get() = Prefs.preferSameWifi

    override suspend fun scan(app: WaApp) = Preflight.scan(app)
    override suspend fun preflight(app: WaApp, incomingBytes: Long?) = Preflight.check(context, app, incomingBytes)
    override suspend fun forceStop(app: WaApp) = ShizukuGate.service().forceStop(app.packageName)

    override suspend fun streamTar(app: WaApp, onFiles: (Int) -> Unit, consume: suspend (InputStream) -> Unit): VerificationManifest =
        coroutineScope {
            val service = ShizukuGate.service()
            val pipe = TransferEngine.bigPipe()
            val started = CompletableDeferred<Unit>()
            val streaming = async(Dispatchers.IO) {
                try {
                    FerryJson.decodeFromString(
                        VerificationManifest.serializer(),
                        unwrap(service.streamTar(app.packageName, pipe[1], false, TransferEngine.listener { _, f -> started.complete(Unit); onFiles(f) })),
                    )
                } finally {
                    started.complete(Unit)
                }
            }
            // Only close our write end once the service has its own, or the reader never sees the end.
            started.await()
            pipe[1].close()
            ParcelFileDescriptor.AutoCloseInputStream(pipe[0]).use { consume(it) }
            streaming.await()
        }

    override suspend fun extractTar(app: WaApp, onFiles: (Int) -> Unit, produce: suspend (OutputStream) -> Unit): VerificationReport =
        coroutineScope {
            val service = ShizukuGate.service()
            val pipe = TransferEngine.bigPipe()
            val started = CompletableDeferred<Unit>()
            val extraction = async(Dispatchers.IO) {
                try {
                    FerryJson.decodeFromString(
                        VerificationReport.serializer(),
                        unwrap(service.extractTar(app.packageName, pipe[0], TransferEngine.listener { _, f -> started.complete(Unit); onFiles(f) })),
                    )
                } finally {
                    started.complete(Unit)
                }
            }
            started.await()
            pipe[0].close() // the service now holds its own copy
            ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]).use { produce(it) }
            extraction.await()
        }
}

/** The app's one transfer engine, on the real phone. */
object TransferEngine : TransferCore({ AndroidTransferPlatform }) {
    /** How long Pip's exit takes on the old phone. Shared with the UI so both agree. */
    const val PIP_EXIT_MS = 900L
    const val DEBUG_PORT = 47000
    const val VIA_DIRECT = "Wi‑Fi Direct"
    const val VIA_LAN = "Same Wi‑Fi"
    private const val F_SETPIPE_SZ = 1031

    fun init(context: Context) {
        AndroidTransferPlatform.context = context.applicationContext
    }

    /** A pipe with a 1 MB buffer instead of 64 KB, so the shell service and this process wait on each other less. */
    internal fun bigPipe(): Array<ParcelFileDescriptor> {
        val p = ParcelFileDescriptor.createPipe()
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            runCatching { android.system.Os.fcntlInt(p[1].fileDescriptor, F_SETPIPE_SZ, 1 shl 20) }
        }
        return p
    }

    internal fun listener(block: (Long, Int) -> Unit) = object : IProgressListener.Stub() {
        override fun onProgress(bytes: Long, files: Int) = block(bytes, files)
    }
}
