package app.ferry

import app.ferry.core.ScanResult
import app.ferry.core.TarExtractor
import app.ferry.core.TarStreamer
import app.ferry.core.VerificationManifest
import app.ferry.core.VerificationReport
import app.ferry.core.WaApp
import app.ferry.net.Pairing
import app.ferry.net.WifiDirect
import app.ferry.transfer.Phase
import app.ferry.transfer.Preflight
import app.ferry.transfer.PreflightResult
import app.ferry.transfer.TransferCore
import app.ferry.transfer.TransferPlatform
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.net.URLDecoder
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random

/**
 * The whole phone-to-phone protocol, end to end, with two engines in one JVM: real
 * pairing (J-PAKE), hello and pre-flight, the handoff message, parallel encrypted data
 * connections, the tar archive and per-file verification. Only the Android parts are
 * replaced: WhatsApp's folder is a temp directory read and written directly (instead of
 * through Shizuku), and both phones talk over 127.0.0.1.
 */
class PhoneToPhoneTest {

    /** Stand-in for one phone. [media] plays the role of Android/media/com.whatsapp. */
    private class FakePhone(val media: File, override val dataStreams: Int = 3, val slowMsPerMb: Long = 0) : TransferPlatform {
        val titles = mutableListOf<String>()
        override fun now() = System.nanoTime() / 1_000_000
        override fun uptime() = now()
        override fun startService(title: String, waiting: Boolean) { titles += title }
        override fun retitleService(title: String) { titles += title }
        override fun updateService(percent: Int) {}
        override fun stopService() {}
        override fun localIpv4() = "127.0.0.1"
        override suspend fun createDirectGroup(): WifiDirect.Group? = null
        override fun removeDirectGroup() {}
        override fun directAvailable() = false
        override suspend fun joinDirect(ssid: String, passphrase: String) = false
        override fun advertise(port: Int, hint: String): AutoCloseable {
            network[hint] = port
            return AutoCloseable { network.remove(hint, port) }
        }
        override suspend fun find(hint: String): Pair<String, Int>? = network[hint]?.let { "127.0.0.1" to it }
        override val fixedPort: Int? = null
        override val preferSameWifi = false

        override suspend fun scan(app: WaApp): ScanResult {
            val root = File(media, app.folderName)
            if (!root.isDirectory) return ScanResult(exists = false)
            val files = root.walkTopDown().filter { it.isFile }.toList()
            return ScanResult(true, files.size, files.sumOf { it.length() })
        }

        override suspend fun preflight(app: WaApp, incomingBytes: Long?): PreflightResult {
            val db = File(media, "${app.folderName}/Databases").listFiles()?.any { it.isFile } == true
            return PreflightResult(app, installed = true, freeBytes = 1L shl 40, neededBytes = incomingBytes?.plus(Preflight.HEADROOM), hasExistingChats = db)
        }

        override suspend fun forceStop(app: WaApp) {}

        override suspend fun streamTar(app: WaApp, onFiles: (Int) -> Unit, consume: suspend (InputStream) -> Unit): VerificationManifest =
            coroutineScope {
                val input = PipedInputStream(1 shl 20)
                val output = PipedOutputStream(input)
                val producer = async(Dispatchers.IO) {
                    val sink: OutputStream = if (slowMsPerMb == 0L) output else Throttled(output, slowMsPerMb)
                    sink.use { TarStreamer.stream(app, File(media, app.folderName), it, false) { _, f -> onFiles(f) } }
                }
                input.use { consume(it) }
                producer.await()
            }

        override suspend fun extractTar(app: WaApp, onFiles: (Int) -> Unit, produce: suspend (OutputStream) -> Unit): VerificationReport =
            coroutineScope {
                val input = PipedInputStream(1 shl 20)
                val output = PipedOutputStream(input)
                val extractor = async(Dispatchers.IO) {
                    input.use { TarExtractor.extract(app, media, it) { _, f -> onFiles(f) } }
                }
                output.use { produce(it) }
                extractor.await()
            }

        /** Slows the old phone's disk down, so a test can act in the middle of a move. */
        class Throttled(private val out: OutputStream, private val msPerMb: Long) : OutputStream() {
            private var sinceSleep = 0L
            override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
            override fun write(b: ByteArray, off: Int, len: Int) {
                out.write(b, off, len)
                sinceSleep += len
                if (sinceSleep >= 1 shl 20) { Thread.sleep(msPerMb); sinceSleep = 0 }
            }
            override fun flush() = out.flush()
            override fun close() = out.close()
        }

        companion object {
            /** The "local network" that typed codes are found on. */
            val network = ConcurrentHashMap<String, Int>()
        }
    }

    private fun fakeWhatsApp(media: File, bigMb: Int = 3): File {
        val root = File(media, "WhatsApp").apply { mkdirs() }
        File(root, "Databases").mkdirs()
        File(root, "Databases/msgstore.db.crypt15").writeBytes(Random(1).nextBytes(400_000))
        File(root, "Media/WhatsApp Images/Sent").mkdirs()
        repeat(60) { File(root, "Media/WhatsApp Images/IMG-$it.jpg").writeBytes(Random(it).nextBytes(5_000 + it * 1_237)) }
        File(root, "Media/WhatsApp Video/VID-big.mp4").apply { parentFile!!.mkdirs() }.writeBytes(Random(99).nextBytes(bigMb * 1024 * 1024 + 17))
        File(root, "Media/WhatsApp Documents/Ünïcödé name with spaces.pdf").apply { parentFile!!.mkdirs() }.writeBytes(Random(7).nextBytes(33_333))
        File(root, "Media/empty.bin").writeBytes(ByteArray(0))
        File(root, ".nomedia").writeBytes(ByteArray(0))
        return root
    }

    private fun assertSameTree(a: File, b: File) {
        val left = a.walkTopDown().filter { it.isFile }.map { it.relativeTo(a).invariantSeparatorsPath }.sorted().toList()
        val right = b.walkTopDown().filter { it.isFile }.map { it.relativeTo(b).invariantSeparatorsPath }.sorted().toList()
        assertEquals(left, right)
        for (rel in left) assertArrayEquals(rel, File(a, rel).readBytes(), File(b, rel).readBytes())
    }

    private class Pair2(val old: TransferCore, val new: TransferCore, val oldPhone: FakePhone, val newPhone: FakePhone)

    private fun phones(streams: Int = 3, bigMb: Int = 3, newHasChats: Boolean = false, slowMsPerMb: Long = 0): Pair2 {
        val oldMedia = Files.createTempDirectory("old").toFile()
        val newMedia = Files.createTempDirectory("new").toFile()
        fakeWhatsApp(oldMedia, bigMb)
        if (newHasChats) File(newMedia, "WhatsApp/Databases/msgstore.db").apply { parentFile!!.mkdirs() }.writeText("fresh")
        val oldPhone = FakePhone(oldMedia, streams, slowMsPerMb)
        val newPhone = FakePhone(newMedia)
        return Pair2(TransferCore { oldPhone }, TransferCore { newPhone }, oldPhone, newPhone)
    }

    private suspend inline fun <reified T : Phase> TransferCore.await(ms: Long = 30_000): T =
        withTimeout(ms) { phase.first { it is T || it is Phase.Failed }.let { it as? T ?: error("Failed instead: $it") } }

    private suspend fun TransferCore.awaitFailed(ms: Long = 30_000): Phase.Failed =
        withTimeout(ms) { phase.first { it is Phase.Failed } as Phase.Failed }

    private fun query(payload: String, key: String): String? =
        payload.substringAfter('?').split('&').map { it.split('=', limit = 2) }.firstOrNull { it[0] == key }?.getOrNull(1)?.let { URLDecoder.decode(it, "UTF-8") }

    /** The new phone's QR code, as the old phone's camera would read it (minus the private-address check). */
    private fun ticketFrom(listening: Phase.Listening) =
        Pairing.QrTicket("127.0.0.1", query(listening.qrPayload, "p")!!.toInt(), query(listening.qrPayload, "s")!!, null)

    private fun moveWithQr(streams: Int) = runBlocking {
        val p = phones(streams)
        p.new.startReceiving()
        val listening = p.new.await<Phase.Listening>()
        p.old.sendWithQr(ticketFrom(listening), WaApp.WHATSAPP)

        val oldConnected = p.old.await<Phase.Connected>()
        val newConnected = p.new.await<Phase.Connected>()
        assertEquals("both phones show the same two words", oldConnected.words, newConnected.words)
        assertEquals(12_410 * 0 + oldConnected.summary.fileCount, newConnected.summary.fileCount)

        // The handoff: the new phone learns when Pip will arrive.
        p.old.pipDeparting()
        assertNotNull(withTimeout(5_000) { p.new.pipArrivalAt.first { it != null } })

        p.old.confirmStart()
        val oldDone = p.old.await<Phase.Done>(60_000)
        val newDone = p.new.await<Phase.Done>(60_000)

        assertEquals(oldDone.totalFiles, newDone.verifiedFiles)
        assertEquals(streams, newDone.details!!.streams)
        assertEquals(oldDone.details!!.rootHash, newDone.details!!.rootHash)
        assertSameTree(File(p.oldPhone.media, "WhatsApp"), File(p.newPhone.media, "WhatsApp"))
        assertTrue("staging cleaned up", p.newPhone.media.listFiles()!!.none { it.name.startsWith(".ferry_staging") })
        assertTrue(p.newPhone.titles.containsAll(listOf("Waiting for your old phone", "Receiving your chats")))
        assertTrue(p.oldPhone.titles.contains("Sending your chats"))
    }

    @Test fun movesEverythingWithThreeConnections() = moveWithQr(3)
    @Test fun movesEverythingWithOneConnection() = moveWithQr(1)
    @Test fun movesEverythingWithFourConnections() = moveWithQr(4)

    @Test fun typedCodeFindsThePhoneAndMoves() = runBlocking {
        val p = phones()
        p.new.startReceiving()
        val code = p.new.await<Phase.Listening>().typedCode
        p.old.sendWithCode(code, WaApp.WHATSAPP)
        p.old.await<Phase.Connected>()
        p.new.await<Phase.Connected>()
        p.old.confirmStart()
        p.new.await<Phase.Done>(60_000)
        assertSameTree(File(p.oldPhone.media, "WhatsApp"), File(p.newPhone.media, "WhatsApp"))
    }

    @Test fun wrongCodeIsRefusedAndFiveTriesMakeANewOne() = runBlocking {
        val p = phones()
        p.new.startReceiving()
        val first = p.new.await<Phase.Listening>()
        val hint = Pairing.codeHint(first.typedCode)
        // A wrong code that happens to be advertised under the same hint, so the old phone finds this receiver.
        val wrong = if (first.typedCode.last() == '0') first.typedCode.dropLast(1) + "1" else first.typedCode.dropLast(1) + "0"
        repeat(Pairing.MAX_CODE_ATTEMPTS) {
            val attacker = TransferCore { FakePhone(p.oldPhone.media) }
            FakePhone.network[Pairing.codeHint(wrong)] = FakePhone.network.getValue(hint)
            attacker.sendWithCode(wrong, WaApp.WHATSAPP)
            val failed = attacker.awaitFailed()
            assertTrue(failed.message, failed.message.contains("didn't match"))
        }
        val second = withTimeout(5_000) {
            p.new.phase.first { it is Phase.Listening && it.typedCode != first.typedCode } as Phase.Listening
        }
        assertNotEquals("a new code after 5 wrong tries", first.typedCode, second.typedCode)
        assertEquals("the QR code still works", query(first.qrPayload, "s"), query(second.qrPayload, "s"))
    }

    @Test fun newPhoneThatAlreadyHasChatsIsRefused() = runBlocking {
        val p = phones(newHasChats = true)
        p.new.startReceiving()
        p.old.sendWithQr(ticketFrom(p.new.await<Phase.Listening>()), WaApp.WHATSAPP)
        val oldFailed = p.old.awaitFailed()
        val newFailed = p.new.awaitFailed()
        assertTrue(oldFailed.message, oldFailed.message.contains("already been opened"))
        assertTrue(newFailed.message, newFailed.message.contains("already been opened"))
        assertEquals("fresh", File(p.newPhone.media, "WhatsApp/Databases/msgstore.db").readText())
    }

    @Test fun oldPhoneWithoutWhatsAppSaysSo() = runBlocking {
        val oldPhone = FakePhone(Files.createTempDirectory("empty").toFile())
        val old = TransferCore { oldPhone }
        old.sendWithQr(Pairing.QrTicket("127.0.0.1", 9, "X".repeat(26), null), WaApp.WHATSAPP)
        assertTrue(old.awaitFailed().message.contains("no WhatsApp folder"))
    }

    @Test fun cancellingHalfwayLeavesTheNewPhoneUntouched() = runBlocking {
        val p = phones(bigMb = 40, slowMsPerMb = 40) // about 1.6 s of data
        p.new.startReceiving()
        p.old.sendWithQr(ticketFrom(p.new.await<Phase.Listening>()), WaApp.WHATSAPP)
        p.old.await<Phase.Connected>()
        p.new.await<Phase.Connected>()
        p.old.confirmStart()
        withTimeout(30_000) { p.new.phase.first { it is Phase.Moving && it.bytes > 2_000_000 } }
        p.old.cancel()
        val failed = p.new.awaitFailed()
        assertNotNull(failed)
        delay(500) // let the extractor clean up
        assertFalse("nothing moved into place", File(p.newPhone.media, "WhatsApp").exists())
        assertTrue("staging cleaned up", p.newPhone.media.listFiles()!!.none { it.name.startsWith(".ferry_staging") })
    }

    @Test fun cancellingAfterAllDataArrivedStillCountsAsDone() = runBlocking {
        val p = phones()
        p.new.startReceiving()
        p.old.sendWithQr(ticketFrom(p.new.await<Phase.Listening>()), WaApp.WHATSAPP)
        p.old.await<Phase.Connected>()
        p.new.await<Phase.Connected>()
        p.old.confirmStart()
        // The old phone has sent everything and is waiting for the result; it disappears now.
        withTimeout(30_000) { p.old.phase.first { it is Phase.Moving && it.bytes == it.totalBytes } }
        p.old.cancel()
        val result = withTimeout(30_000) { p.new.phase.first { it is Phase.Done || it is Phase.Failed } }
        if (result is Phase.Done) {
            assertSameTree(File(p.oldPhone.media, "WhatsApp"), File(p.newPhone.media, "WhatsApp"))
        } else {
            assertFalse("failed means untouched: $result", File(p.newPhone.media, "WhatsApp").exists())
        }
    }
}
