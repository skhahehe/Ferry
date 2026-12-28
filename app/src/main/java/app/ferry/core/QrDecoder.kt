package app.ferry.core

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader

/**
 * Reads a QR code from a camera frame's brightness (Y) plane with ZXing, which is open
 * source (Apache-2.0), unlike Google's ML Kit. Not thread-safe: use one per camera.
 */
class QrDecoder {
    private val reader = QRCodeReader()
    private val hints = mapOf(
        DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
        DecodeHintType.CHARACTER_SET to "UTF-8",
    )

    /**
     * [luma] holds [height] rows of [rowStride] bytes, of which the first [width] are pixels
     * (camera buffers often pad each row). Tries the centre square first, where the
     * viewfinder is, then the whole frame. Rotation doesn't matter: QR codes read at any angle.
     */
    fun decode(luma: ByteArray, rowStride: Int, width: Int, height: Int): String? {
        val side = minOf(width, height)
        return read(luma, rowStride, height, (width - side) / 2, (height - side) / 2, side, side)
            ?: read(luma, rowStride, height, 0, 0, width, height)
    }

    private fun read(luma: ByteArray, rowStride: Int, rows: Int, left: Int, top: Int, w: Int, h: Int): String? = try {
        val source = PlanarYUVLuminanceSource(luma, rowStride, rows, left, top, w, h, false)
        reader.decode(BinaryBitmap(HybridBinarizer(source)), hints).text
    } catch (e: ReaderException) {
        null // no code in this frame (or not readable yet): try the next one
    } finally {
        reader.reset()
    }
}
