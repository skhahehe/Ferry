package app.ferry.transfer

import android.content.Context
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import app.ferry.core.FerryJson
import app.ferry.core.VerificationManifest
import app.ferry.core.VerificationReport
import app.ferry.core.WaApp
import app.ferry.net.Frame
import app.ferry.net.HandshakeFailed
import app.ferry.net.LocalNetwork
import app.ferry.net.PairMode
import app.ferry.net.Pairing
import app.ferry.net.SecureChannel
import app.ferry.net.Striping
import app.ferry.settings.Prefs
import app.ferry.net.WifiDirect
import app.ferry.shizuku.IProgressListener
import app.ferry.shizuku.ShizukuGate
import app.ferry.shizuku.unwrap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException

/**
 * Runs one phone-to-phone or drive transfer at a time. Lives for the whole process;
 * [TransferService] keeps the process in the foreground while bytes are moving.
 */
object TransferEngine {

    /** How long Pip's exit takes on the old phone. Shared with the UI so both agree. */
    const val PIP_EXIT_MS = 900L


    const val DEBUG_PORT = 47000

    const val VIA_DIRECT = "Wi‑Fi Direct"
    const val VIA_LAN = "Same Wi‑Fi"

    private lateinit var appContext: Context
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _phase = MutableStateFlow<Phase>(Phase.Idle)
    val phase: StateFlow<Phase> = _phase

    /** Receiver only: SystemClock.uptimeMillis() at which Pip should start flying in. */
    private val _pipArrivalAt = MutableStateFlow<Long?>(null)
    val pipArrivalAt: StateFlow<Long?> = _pipArrivalAt

    private var job: Job? = null
    @Volatile private var channel: SecureChannel? = null
    @Volatile private var server: ServerSocket? = null
    private var advert: LocalNetwork.Advertisement? = null
    private var startSignal: CompletableDeferred<Unit>? = null
    private var rttMs = 0L
    @Volatile private var via = VIA_LAN

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    fun reset() {
        cancelQuietly()
        _phase.value = Phase.Idle
        _pipArrivalAt.value = null
    }

    fun cancel() {
        runCatching { channel?.send(Frame.CANCEL) }
        reset()
    }

    private fun cancelQuietly() {
        job?.cancel()
        job = null
        advert?.stop(); advert = null
        runCatching { server?.close() }; server = null
        runCatching { channel?.close() }; channel = null
        WifiDirect.removeGroup()
        TransferService.stop(appContext)
    }

    // ───────────────────────── Receiver (new phone) ─────────────────────────

    fun startReceiving() {
        cancelQuietly()
        _pipArrivalAt.value = null
        // Start now, while the app is on screen: Android 12+ won't allow it once the screen is off.
        TransferService.start(appContext, "Waiting for your old phone", waiting = true)
        job = scope.launch {
            try {
                val ip = LocalNetwork.localIpv4()
                // Our own private link first. Same Wi‑Fi stays as the fallback (and for typed codes).
                val group = WifiDirect.createGroup(appContext)
                if (ip == null && group == null) {
                    return@launch fail("Turn on Wi‑Fi on this phone. It doesn't need to be connected to a network.")
                }
                fun listen(port: Int) = ServerSocket().apply {
                    reuseAddress = true
                    receiveBufferSize = 4 shl 20
                    bind(InetSocketAddress(port))
                }
                // Test builds use a fixed port so one emulator can reach another through
                // `adb emu redir`. Real builds take any free port. (A failed bind closes the
                // socket, so the fallback makes a fresh one.)
                val ss = if (app.ferry.BuildConfig.DEBUG) {
                    try { listen(DEBUG_PORT) } catch (e: IOException) { listen(0) }
                } else listen(0)
                server = ss
                val secret = Pairing.newQrSecret()
                // Typed codes are found over the local network, so they need same Wi‑Fi.
                var code = if (ip != null) Pairing.newTypedCode() else ""
                var attemptsLeft = Pairing.MAX_CODE_ATTEMPTS
                if (ip != null) advert = LocalNetwork.advertise(appContext, ss.localPort, Pairing.codeHint(code))
                _phase.value = Phase.Listening(Pairing.qrPayload(ip, ss.localPort, secret, group), code, null)

                var ch: SecureChannel? = null
                while (isActive && ch == null) {
                    val socket = runInterruptible { ss.accept() }
                    var usedMode: PairMode? = null
                    try {
                        ch = SecureChannel.accept(socket) { mode ->
                            usedMode = mode
                            if (mode == PairMode.QR) secret else code.ifEmpty { null }
                        }
                        via = if (socket.localAddress.hostAddress == WifiDirect.OWNER_ADDRESS) VIA_DIRECT else VIA_LAN
                    } catch (e: IOException) {
                        runCatching { socket.close() }
                        if (usedMode == PairMode.TYPED && --attemptsLeft <= 0) {
                            // Too many wrong codes: make a new one so guessing can't continue.
                            code = Pairing.newTypedCode()
                            attemptsLeft = Pairing.MAX_CODE_ATTEMPTS
                            advert?.stop()
                            advert = LocalNetwork.advertise(appContext, ss.localPort, Pairing.codeHint(code))
                            _phase.value = Phase.Listening(Pairing.qrPayload(ip, ss.localPort, secret, group), code, null)
                        }
                    }
                }
                advert?.stop(); advert = null
                // The server stays open: the data connections arrive on it after START.
                channel = ch
                receiveLoop(ch!!)
            } catch (e: SocketException) {
                // Server closed by cancel(); nothing to report.
            } catch (e: Throwable) {
                fail(e.message ?: "The connection dropped.")
            }
        }
    }

    private suspend fun receiveLoop(ch: SecureChannel) {
        var hello: Hello? = null
        while (true) {
            val f = ch.receive()
            when (f.type) {
                Frame.PING -> ch.send(Frame.PONG)
                Frame.HELLO -> {
                    val h = FerryJson.decodeFromString(Hello.serializer(), f.text())
                    hello = h
                    val app = runCatching { WaApp.fromPackage(h.appPackage) }.getOrNull()
                    if (app == null) {
                        ch.send(Frame.HELLO_ACK, json(HelloAck.serializer(), HelloAck(false, "Unsupported app")))
                        return fail("The other phone is sending an app Ferry doesn't support.")
                    }
                    val pf = Preflight.check(appContext, app, h.totalBytes)
                    if (!pf.ready) {
                        ch.send(Frame.HELLO_ACK, json(HelloAck.serializer(), HelloAck(false, pf.problem)))
                        return fail(pf.problem ?: "This phone isn't ready.")
                    }
                    ch.send(Frame.HELLO_ACK, json(HelloAck.serializer(), HelloAck(true)))
                    _phase.value = Phase.Connected(Side.RECEIVER, ch.sasWords, Summary(app, h.totalBytes, h.fileCount))
                }
                Frame.DEPART -> {
                    val d = FerryJson.decodeFromString(Depart.serializer(), f.text())
                    _pipArrivalAt.value = SystemClock.uptimeMillis() + d.arriveInMs.coerceIn(0, 2_000)
                }
                Frame.START -> {
                    // Older senders sent START with no payload: that meant 3 connections.
                    val streams = if (f.length == 0) 3 else FerryJson.decodeFromString(Start.serializer(), f.text()).streams
                    return receiveData(ch, hello ?: return fail("The other phone skipped a step."), streams.coerceIn(1, SecureChannel.MAX_STREAMS))
                }
                Frame.CANCEL -> return fail("The old phone cancelled.")
            }
        }
    }

    private suspend fun receiveData(ch: SecureChannel, hello: Hello, streams: Int): Unit = withContext(Dispatchers.IO) {
        val app = WaApp.fromPackage(hello.appPackage)
        TransferService.retitle(appContext, "Receiving your chats")
        val startedAt = SystemClock.elapsedRealtime()
        val service = ShizukuGate.service()
        val pipe = bigPipe()
        val progress = ProgressTracker(Kind.PHONE, Side.RECEIVER, hello.totalBytes, hello.fileCount, via)
        val started = CompletableDeferred<Unit>()
        val extraction = async {
            try {
                FerryJson.decodeFromString(
                    VerificationReport.serializer(),
                    unwrap(service.extractTar(app.packageName, pipe[0], listener { _, files -> started.complete(Unit); progress.files = files })),
                )
            } finally {
                started.complete(Unit)
            }
        }
        started.await()
        pipe[0].close() // the service now holds its own copy
        val data = acceptDataChannels(server ?: throw IOException("The connection closed."), ch, streams)
        try {
            ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]).use { out ->
                Striping.receive(out, data) { progress.add(it.toLong()) }
            }
        } finally {
            data.forEach { runCatching { it.close() } }
            runCatching { server?.close() }
        }
        var end: EndOfData? = null
        while (end == null) {
            val f = ch.receive()
            when (f.type) {
                Frame.END -> end = FerryJson.decodeFromString(EndOfData.serializer(), f.text())
                Frame.CANCEL -> throw IOException("The old phone cancelled.")
                Frame.PING -> ch.send(Frame.PONG)
            }
        }
        _phase.value = Phase.Moving(Kind.PHONE, Side.RECEIVER, hello.totalBytes, hello.totalBytes, hello.fileCount, hello.fileCount, 0.0, "Checking the last files")
        val report = extraction.await()
        val finalReport = if (report.ok && report.expectedRoot != end?.rootHash) {
            report.copy(ok = false, error = "The archive didn't match what the old phone sent.")
        } else report
        ch.send(Frame.RESULT, json(VerificationReport.serializer(), finalReport.copy(mismatches = emptyList(), missing = emptyList())))
        TransferService.stop(appContext)
        if (finalReport.ok) {
            WifiDirect.removeGroup()
            _phase.value = Phase.Done(
                Kind.PHONE, Side.RECEIVER, finalReport.verifiedFiles, finalReport.totalFiles, app,
                details = TransferDetails(via, streams, hello.totalBytes, finalReport.verifiedFiles, SystemClock.elapsedRealtime() - startedAt, finalReport.actualRoot, encrypted = true),
            )
        } else {
            fail("Some files didn't arrive intact, so nothing was changed on this phone.", finalReport.error ?: "${finalReport.mismatches.size + finalReport.missing.size} files didn't match.")
        }
        runCatching { ch.close() }
        Unit
    }

    /** Waits for the sender's data connections, ignoring anything that isn't part of this session. */
    private fun acceptDataChannels(ss: ServerSocket, control: SecureChannel, count: Int): List<SecureChannel> {
        ss.soTimeout = 15_000
        val found = HashMap<Int, SecureChannel>()
        while (found.size < count) {
            val socket = ss.accept()
            try {
                val (i, c) = control.acceptData(socket)
                if (i < count && i !in found) found[i] = c else socket.close()
            } catch (e: IOException) {
                runCatching { socket.close() }
            }
        }
        return (0 until count).map { found.getValue(it) }
    }

    // ───────────────────────── Sender (old phone) ─────────────────────────

    fun sendWithQr(ticket: Pairing.QrTicket, app: WaApp) = connectAndHello(app, "Connecting…") {
        var socket: Socket? = null
        val direct = ticket.direct
        if (Prefs.preferSameWifi && ticket.host != null) {
            _phase.value = Phase.Connecting("Connecting over Wi‑Fi…")
            socket = tryConnect(ticket.host, ticket.port)
            if (socket != null) via = VIA_LAN
        }
        if (socket == null && direct != null && WifiDirect.available(appContext)) {
            _phase.value = Phase.Connecting("Making a direct link…")
            if (WifiDirect.join(appContext, direct.ssid, direct.passphrase)) {
                socket = tryConnect(WifiDirect.OWNER_ADDRESS, ticket.port)
                if (socket != null) via = VIA_DIRECT
            }
        }
        if (socket == null && ticket.host != null) {
            WifiDirect.removeGroup()
            _phase.value = Phase.Connecting("Connecting over Wi‑Fi…")
            socket = tryConnect(ticket.host, ticket.port)
            if (socket != null) via = VIA_LAN
        }
        (socket ?: throw IOException(
            if (ticket.host == null) "Couldn't make a direct link. Turn on Wi‑Fi on both phones and keep them close."
            else "Couldn't reach the new phone. Check both phones are on the same Wi‑Fi.",
        )) to (PairMode.QR to ticket.secret)
    }

    private fun tryConnect(host: String, port: Int): Socket? {
        repeat(3) { attempt ->
            val s = Socket()
            try {
                s.receiveBufferSize = 4 shl 20
                s.connect(InetSocketAddress(host, port), 5_000)
                return s
            } catch (e: IOException) {
                runCatching { s.close() }
                Thread.sleep(400L * (attempt + 1)) // the direct link's address can take a moment to settle
            }
        }
        return null
    }

    fun sendWithCode(code: String, app: WaApp) = connectAndHello(app, "Looking for your new phone…") {
        val (host, port) = LocalNetwork.find(appContext, Pairing.codeHint(code))
            ?: throw IOException("Couldn't find a phone showing that code. Check both phones are on the same Wi‑Fi.")
        via = VIA_LAN
        (tryConnect(host, port) ?: throw IOException("Couldn't reach the new phone.")) to (PairMode.TYPED to code)
    }

    private fun connectAndHello(app: WaApp, note: String, open: suspend () -> Pair<Socket, Pair<PairMode, String>>) {
        cancelQuietly()
        _phase.value = Phase.Connecting(note)
        job = scope.launch {
            try {
                val scan = Preflight.scan(app)
                if (!scan.exists) return@launch fail("There's no ${app.label} folder on this phone to send.")
                val (socket, secret) = open()
                val ch = try {
                    SecureChannel.connect(socket, secret.first, secret.second)
                } catch (e: HandshakeFailed) {
                    runCatching { socket.close() }
                    return@launch fail("That code didn't match. Check it on the new phone and try again.")
                }
                channel = ch
                // Measure the round trip so Pip lands on time on the other screen.
                val samples = LongArray(3) {
                    val t0 = SystemClock.elapsedRealtime()
                    ch.send(Frame.PING)
                    while (ch.receive().type != Frame.PONG) { /* ignore */ }
                    SystemClock.elapsedRealtime() - t0
                }
                rttMs = samples.sorted()[1]
                ch.send(Frame.HELLO, json(Hello.serializer(), Hello(app.packageName, scan.totalBytes, scan.fileCount)))
                val ack = ch.receive()
                if (ack.type != Frame.HELLO_ACK) return@launch fail("The new phone answered oddly.")
                val a = FerryJson.decodeFromString(HelloAck.serializer(), ack.text())
                if (!a.ok) return@launch fail(a.reason ?: "The new phone isn't ready.")
                startSignal = CompletableDeferred()
                _phase.value = Phase.Connected(Side.SENDER, ch.sasWords, Summary(app, scan.totalBytes, scan.fileCount))
                startSignal!!.await()
                sendData(ch, app, scan.totalBytes, scan.fileCount)
            } catch (e: Throwable) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                fail(e.message ?: "The connection dropped.")
            }
        }
    }

    /** Old phone: called the moment Pip starts leaving the screen. */
    fun pipDeparting() {
        val ch = channel ?: return
        scope.launch {
            runCatching { ch.send(Frame.DEPART, json(Depart.serializer(), Depart(PIP_EXIT_MS - rttMs / 2))) }
        }
    }

    /** Old phone: the person confirmed the words match. */
    fun confirmStart() {
        startSignal?.complete(Unit)
    }

    private suspend fun sendData(ch: SecureChannel, app: WaApp, totalBytes: Long, totalFiles: Int): Unit = withContext(Dispatchers.IO) {
        val service = ShizukuGate.service()
        service.forceStop(app.packageName) // a closed WhatsApp means a consistent database
        val streams = Prefs.dataStreams
        ch.send(Frame.START, json(Start.serializer(), Start(streams)))
        TransferService.start(appContext, "Sending your chats")
        val startedAt = SystemClock.elapsedRealtime()
        val progress = ProgressTracker(Kind.PHONE, Side.SENDER, totalBytes, totalFiles, via)
        val pipe = bigPipe()
        val started = CompletableDeferred<Unit>()
        val streaming = async {
            try {
                FerryJson.decodeFromString(
                    VerificationManifest.serializer(),
                    unwrap(service.streamTar(app.packageName, pipe[1], false, listener { _, files -> started.complete(Unit); progress.files = files })),
                )
            } finally {
                started.complete(Unit)
            }
        }
        // Only close our write end once the service has its own, or the reader never sees the end.
        started.await()
        pipe[1].close()
        // Open the extra data connections to the same address the control connection uses.
        val peer = InetSocketAddress(ch.remoteAddress, ch.remotePort)
        val data = (0 until streams).map { i ->
            val s = Socket().apply { sendBufferSize = 4 shl 20; connect(peer, 8_000) }
            ch.openData(s, i)
        }
        try {
            ParcelFileDescriptor.AutoCloseInputStream(pipe[0]).use { input ->
                Striping.send(input, data) { progress.add(it.toLong()) }
            }
        } finally {
            data.forEach { runCatching { it.close() } }
        }
        val manifest = streaming.await()
        ch.send(Frame.END, json(EndOfData.serializer(), EndOfData(manifest.rootHash, manifest.fileCount, manifest.totalBytes)))
        _phase.value = Phase.Moving(Kind.PHONE, Side.SENDER, totalBytes, totalBytes, totalFiles, totalFiles, 0.0, "The new phone is checking every file")
        var result: VerificationReport? = null
        while (result == null) {
            val f = ch.receive()
            if (f.type == Frame.RESULT) result = FerryJson.decodeFromString(VerificationReport.serializer(), f.text())
        }
        val r = result!!
        TransferService.stop(appContext)
        if (r.ok) {
            WifiDirect.removeGroup()
            _phase.value = Phase.Done(
                Kind.PHONE, Side.SENDER, r.verifiedFiles, r.totalFiles, app,
                details = TransferDetails(via, streams, manifest.totalBytes, r.verifiedFiles, SystemClock.elapsedRealtime() - startedAt, manifest.rootHash, encrypted = true),
            )
        } else {
            fail("The new phone found files that didn't arrive intact, so it changed nothing. Try again.", r.error)
        }
        runCatching { ch.close() }
        Unit
    }

    // ───────────────────────── Shared ─────────────────────────

    /** Called by the drive engine so both kinds of move share one screen. */
    internal fun publish(phase: Phase) {
        _phase.value = phase
    }

    internal fun fail(message: String, detail: String? = null) {
        TransferService.stop(appContext)
        _phase.value = Phase.Failed(message, detail)
        WifiDirect.removeGroup()
        advert?.stop(); advert = null
        runCatching { server?.close() }
        runCatching { channel?.close() }
    }

    /** A pipe with a 1 MB buffer instead of 64 KB, so the shell service and this process wait on each other less. */
    internal fun bigPipe(): Array<ParcelFileDescriptor> {
        val p = ParcelFileDescriptor.createPipe()
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            runCatching { android.system.Os.fcntlInt(p[1].fileDescriptor, F_SETPIPE_SZ, 1 shl 20) }
        }
        return p
    }

    private const val F_SETPIPE_SZ = 1031

    internal fun <T> json(ser: kotlinx.serialization.KSerializer<T>, v: T): ByteArray =
        FerryJson.encodeToString(ser, v).toByteArray()

    internal fun listener(block: (Long, Int) -> Unit) = object : IProgressListener.Stub() {
        override fun onProgress(bytes: Long, files: Int) = block(bytes, files)
    }

    /** Publishes progress about 8 times a second, however fast bytes arrive. */
    internal class ProgressTracker(
        private val kind: Kind,
        private val side: Side,
        private val total: Long,
        private val totalFiles: Int,
        private val via: String,
    ) {
        @Volatile var files = 0
        private var bytes = 0L
        private var lastEmit = 0L
        private var lastBytes = 0L
        private var lastTime = SystemClock.elapsedRealtime()
        private var speed = 0.0

        /** For sources that report a running total instead of chunks. */
        fun setAbsolute(total: Long) = add(total - bytes)

        fun add(n: Long) {
            bytes += n
            val now = SystemClock.elapsedRealtime()
            if (now - lastEmit < 120 && bytes < total) return
            val dt = (now - lastTime).coerceAtLeast(1)
            val instant = (bytes - lastBytes) * 1000.0 / dt
            speed = if (speed == 0.0) instant else speed * 0.8 + instant * 0.2
            lastBytes = bytes; lastTime = now; lastEmit = now
            _phase.value = Phase.Moving(kind, side, bytes, total, files, totalFiles, speed, via)
            TransferService.update(appContext, if (total > 0) (bytes * 100 / total).toInt() else 0)
        }
    }
}
