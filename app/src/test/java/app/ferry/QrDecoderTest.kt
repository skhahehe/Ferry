package app.ferry

import app.ferry.core.QrDecoder
import app.ferry.net.Pairing
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.random.Random

/** Feeds the QR reader frames shaped like a phone camera's, with a real Ferry pairing code. */
class QrDecoderTest {
    private val payload = Pairing.qrPayload("192.168.1.23", 47000, "7Q4KM2XP7Q4KM2XP7Q4KM2XP7Q", null)

    /**
     * A grey 1280×720 frame (rows padded to [rowStride], like camera buffers) with the code
     * drawn [module] pixels per square at ([x], [y]), optionally turned 90° and with noise.
     */
    private fun frame(text: String, x: Int, y: Int, module: Int, rotate: Boolean = false, rowStride: Int = 1344, noise: Int = 0): ByteArray {
        val w = 1280
        val h = 720
        val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M, EncodeHintType.MARGIN to 0))
        val luma = ByteArray(rowStride * h) { 150.toByte() } // a grey table, not white
        val n = m.width
        val quiet = 4 * module
        val rnd = Random(3)
        for (py in y - quiet until y + n * module + quiet) for (px in x - quiet until x + n * module + quiet) {
            if (px !in 0 until w || py !in 0 until h) continue
            val mx = (px - x).floorDiv(module)
            val my = (py - y).floorDiv(module)
            val inCode = mx in 0 until n && my in 0 until n
            val dark = inCode && (if (rotate) m[my, n - 1 - mx] else m[mx, my])
            val base = if (dark) 30 else 235
            val v = (base + if (noise > 0) rnd.nextInt(-noise, noise + 1) else 0).coerceIn(0, 255)
            luma[py * rowStride + px] = v.toByte()
        }
        return luma
    }

    @Test fun readsACentredCode() {
        assertEquals(payload, QrDecoder().decode(frame(payload, 470, 190, 6), 1344, 1280, 720))
    }

    @Test fun readsARotatedCode() {
        assertEquals(payload, QrDecoder().decode(frame(payload, 470, 190, 6, rotate = true), 1344, 1280, 720))
    }

    @Test fun readsACodeOutsideTheCentre() {
        // Held off to the side: the centre square misses it, the full-frame pass finds it.
        assertEquals(payload, QrDecoder().decode(frame(payload, 30, 200, 5), 1344, 1280, 720))
    }

    @Test fun readsASmallNoisyCode() {
        assertEquals(payload, QrDecoder().decode(frame(payload, 520, 240, 4, noise = 25), 1344, 1280, 720))
    }

    @Test fun unpaddedRowsWorkToo() {
        assertEquals(payload, QrDecoder().decode(frame(payload, 470, 190, 6, rowStride = 1280), 1280, 1280, 720))
    }

    @Test fun noCodeMeansNull() {
        val noise = ByteArray(1344 * 720).also { Random(5).nextBytes(it) }
        assertNull(QrDecoder().decode(noise, 1344, 1280, 720))
    }

    @Test fun oneDecoderReadsManyFrames() {
        val d = QrDecoder()
        repeat(5) {
            assertNull(d.decode(ByteArray(1344 * 720) { 150.toByte() }, 1344, 1280, 720))
            assertEquals(payload, d.decode(frame(payload, 470, 190, 6), 1344, 1280, 720))
        }
    }
}
