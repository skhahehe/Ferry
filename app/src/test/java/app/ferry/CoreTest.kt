package app.ferry

import app.ferry.core.Hashing
import app.ferry.core.TarExtractor
import app.ferry.core.TarStreamer
import app.ferry.core.WaApp
import app.ferry.net.Frame
import app.ferry.net.HandshakeFailed
import app.ferry.net.PairMode
import app.ferry.net.Pairing
import app.ferry.net.SecureChannel
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import kotlin.concurrent.thread
import kotlin.random.Random

class CoreTest {

    private fun fakeWhatsApp(): File {
        val parent = Files.createTempDirectory("media").toFile()
        val root = File(parent, "WhatsApp").apply { mkdirs() }
        File(root, "Databases").mkdirs()
        File(root, "Databases/msgstore.db.crypt15").writeBytes(Random(1).nextBytes(300_000))
        File(root, "Media/WhatsApp Images").mkdirs()
        repeat(40) { File(root, "Media/WhatsApp Images/IMG-$it.jpg").writeBytes(Random(it).nextBytes(10_000 + it * 997)) }
        File(root, "Media/Ünïcödé name with a very long path segment that exceeds one hundred characters to force pax headers.opus").writeBytes(Random(9).nextBytes(5000))
        File(root, "Media/empty-dir").mkdirs()
        File(root, ".nomedia").writeBytes(ByteArray(0))
        return root
    }

    private fun roundTrip(gzip: Boolean, corrupt: Boolean = false) {
        val src = fakeWhatsApp()
        val out = ByteArrayOutputStream()
        val manifest = TarStreamer.stream(WaApp.WHATSAPP, src, out, gzip) { _, _ -> }
        assertEquals(43, manifest.fileCount)
        val bytes = out.toByteArray()
        if (corrupt) {
            // Flip one byte in the middle of the archive's file data.
            val i = bytes.size / 3
            bytes[i] = (bytes[i].toInt() xor 0x55).toByte()
        }
        val target = Files.createTempDirectory("restore").toFile()
        val report = try {
            TarExtractor.extract(WaApp.WHATSAPP, target, ByteArrayInputStream(bytes)) { _, _ -> }
        } catch (e: Exception) {
            if (corrupt) { assertFalse(File(target, "WhatsApp").exists()); return } else throw e
        }
        if (corrupt) {
            assertFalse(report.ok)
            assertFalse("nothing moved into place", File(target, "WhatsApp").exists())
        } else {
            assertTrue(report.error ?: "", report.ok)
            assertEquals(manifest.rootHash, report.actualRoot)
            assertEquals(43, report.verifiedFiles)
            val restored = File(target, "WhatsApp")
            src.walkTopDown().filter { it.isFile }.forEach { f ->
                val r = File(restored, f.relativeTo(src).path)
                assertArrayEquals(f.path, f.readBytes(), r.readBytes())
            }
            assertTrue(File(restored, "Media/empty-dir").isDirectory)
        }
        assertTrue("staging cleaned up", target.listFiles()!!.none { it.name.startsWith(".ferry_staging") })
    }

    @Test fun tarRoundTrip() = roundTrip(gzip = false)
    @Test fun tarGzRoundTrip() = roundTrip(gzip = true)
    @Test fun corruptedArchiveChangesNothing() = roundTrip(gzip = false, corrupt = true)

    @Test fun rootHashIgnoresOrder() {
        val a = listOf(app.ferry.core.FileHashRecord("b", 1, "x"), app.ferry.core.FileHashRecord("a", 2, "y"))
        assertEquals(Hashing.rootHash(a), Hashing.rootHash(a.reversed()))
    }

    @Test fun codesNormalize() {
        assertEquals("7Q4KM2XP", Pairing.normalizeCode("7q4k · m2xp"))
        assertEquals("01234567", Pairing.normalizeCode("oi234567"))
        assertNull(Pairing.normalizeCode("7Q4K"))
        assertNull(Pairing.normalizeCode("UUUUUUUU"))
        val c = Pairing.newTypedCode()
        assertEquals(8, c.length)
        assertEquals(c, Pairing.normalizeCode(Pairing.displayCode(c)))
    }

    private fun pair(senderPw: String, receiverPw: String): Pair<SecureChannel?, SecureChannel?> {
        val ss = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        var recv: SecureChannel? = null
        val t = thread { recv = runCatching { SecureChannel.accept(ss.accept()) { receiverPw } }.getOrNull() }
        val send = runCatching { SecureChannel.connect(Socket(InetAddress.getLoopbackAddress(), ss.localPort), PairMode.TYPED, senderPw) }.getOrNull()
        t.join(30_000)
        ss.close()
        return send to recv
    }

    @Test fun handshakeAndEncryptedFrames() {
        val (s, r) = pair("7Q4KM2XP", "7Q4KM2XP")
        assertTrue(s != null && r != null)
        assertEquals("both phones show the same words", s!!.sasWords, r!!.sasWords)
        val payload = Random(3).nextBytes(SecureChannel.MAX_FRAME)
        val t = thread { repeat(20) { s.send(Frame.DATA, payload) }; s.send(Frame.END, "done".toByteArray()) }
        repeat(20) {
            val f = r.receive()
            assertEquals(Frame.DATA, f.type)
            assertArrayEquals(payload, f.bytes())
        }
        val end = r.receive()
        assertEquals(Frame.END, end.type)
        assertEquals("done", end.text())
        r.send(Frame.RESULT, "ok".toByteArray())
        assertEquals("ok", s.receive().text())
        t.join()
    }

    @Test fun wrongCodeFailsHandshake() {
        val (s, r) = pair("7Q4KM2XP", "7Q4KM2XQ")
        assertNull(s)
        assertNull(r)
    }

    /** Control channel plus [n] data channels over loopback, as the engine sets them up. */
    private fun dataLinks(n: Int): Pair<List<SecureChannel>, List<SecureChannel>> {
        val ss = ServerSocket(0, 16, InetAddress.getLoopbackAddress())
        var recvControl: SecureChannel? = null
        val t = thread { recvControl = SecureChannel.accept(ss.accept()) { "7Q4KM2XP" } }
        val sendControl = SecureChannel.connect(Socket(InetAddress.getLoopbackAddress(), ss.localPort), PairMode.TYPED, "7Q4KM2XP")
        t.join()
        val received = arrayOfNulls<SecureChannel>(n)
        val acceptor = thread {
            var got = 0
            while (got < n) {
                val sock = ss.accept()
                try { val (i, c) = recvControl!!.acceptData(sock); received[i] = c; got++ } catch (e: Exception) { sock.close() }
            }
        }
        // A stranger connecting first must be turned away without breaking anything.
        Socket(InetAddress.getLoopbackAddress(), ss.localPort).use { it.getOutputStream().write(ByteArray(21) { 7 }) }
        val sent = (0 until n).map { sendControl.openData(Socket(InetAddress.getLoopbackAddress(), ss.localPort), it) }
        acceptor.join(20_000)
        ss.close()
        return sent to received.map { it!! }
    }

    private fun stripeRoundTrip(size: Int) {
        val (send, recv) = dataLinks(3)
        val data = Random(size).nextBytes(size)
        val out = ByteArrayOutputStream()
        val r = thread { app.ferry.net.Striping.receive(out, recv) {} }
        app.ferry.net.Striping.send(ByteArrayInputStream(data), send) {}
        r.join(60_000)
        assertArrayEquals("size $size", data, out.toByteArray())
    }

    @Test fun stripingKeepsOrder() {
        val c = app.ferry.net.Striping.CHUNK
        listOf(0, 1, c - 1, c, c + 1, 3 * c, 7 * c + 12345).forEach { stripeRoundTrip(it) }
    }

    @Test fun stripingThroughput() {
        val (send, recv) = dataLinks(3)
        val total = 512L * 1024 * 1024
        val chunk = ByteArray(1 shl 20) { it.toByte() }
        val input = object : java.io.InputStream() {
            var left = total
            override fun read(): Int = throw UnsupportedOperationException()
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (left == 0L) return -1
                val n = minOf(len.toLong(), left, chunk.size.toLong()).toInt()
                System.arraycopy(chunk, 0, b, off, n); left -= n; return n
            }
        }
        var got = 0L
        val sink = object : java.io.OutputStream() {
            override fun write(b: Int) {}
            override fun write(b: ByteArray, off: Int, len: Int) { got += len }
        }
        val t0 = System.nanoTime()
        val r = thread { app.ferry.net.Striping.receive(sink, recv) {} }
        app.ferry.net.Striping.send(input, send) {}
        r.join()
        val mbps = total / 1048576.0 / ((System.nanoTime() - t0) / 1e9)
        println("Encrypted striping over loopback: %.0f MB/s".format(mbps))
        assertEquals(total, got)
    }

    @Suppress("unused") private val keep = HandshakeFailed::class
}
