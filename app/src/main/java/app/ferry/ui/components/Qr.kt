package app.ferry.ui.components

import android.annotation.SuppressLint
import android.util.Size as AndroidSize
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import app.ferry.core.QrDecoder
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import java.util.concurrent.Executors

/** Draws a QR code as one path, built once. */
@Composable
fun QrCode(payload: String, modifier: Modifier = Modifier, color: Color = Color(0xFF0B0A14)) {
    val matrix = remember(payload) {
        QRCodeWriter().encode(
            payload, BarcodeFormat.QR_CODE, 0, 0,
            mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M, EncodeHintType.MARGIN to 0),
        )
    }
    Box(
        modifier
            .semantics { contentDescription = "Pairing code. Scan it with Ferry on your old phone." }
            .drawWithCache {
                val n = matrix.width
                val cell = size.minDimension / n
                val path = Path()
                for (y in 0 until n) for (x in 0 until n) {
                    if (matrix[x, y]) path.addRect(androidx.compose.ui.geometry.Rect(Offset(x * cell, y * cell), Size(cell + 0.5f, cell + 0.5f)))
                }
                onDrawBehind { drawPath(path, color) }
            },
    )
}

/** Camera preview that reports the first Ferry QR it sees. */
@SuppressLint("UnsafeOptInUsageError")
@Composable
fun QrScanner(onScanned: (String) -> Boolean, torch: Boolean, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current
    val callback by rememberUpdatedState(onScanned)
    val previewView = remember { PreviewView(context).apply { scaleType = PreviewView.ScaleType.FILL_CENTER; implementationMode = PreviewView.ImplementationMode.PERFORMANCE } }
    val executor = remember { Executors.newSingleThreadExecutor() }
    val cameraHolder = remember { arrayOfNulls<androidx.camera.core.Camera>(1) }

    DisposableEffect(lifecycle) {
        val providerFuture = ProcessCameraProvider.getInstance(context)
        val decoder = QrDecoder()
        val done = java.util.concurrent.atomic.AtomicBoolean(false)
        val main = ContextCompat.getMainExecutor(context)
        var luma = ByteArray(0)
        providerFuture.addListener({
            val provider = providerFuture.get()
            val preview = Preview.Builder().build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
            val analysis = ImageAnalysis.Builder()
                .setResolutionSelector(
                    ResolutionSelector.Builder()
                        .setResolutionStrategy(ResolutionStrategy(AndroidSize(1280, 720), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER))
                        .build(),
                )
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
            analysis.setAnalyzer(executor) { proxy ->
                try {
                    if (done.get()) return@setAnalyzer
                    // The Y (brightness) plane is all a QR reader needs.
                    val plane = proxy.planes[0]
                    val buffer = plane.buffer.duplicate().apply { rewind() }
                    if (luma.size != buffer.remaining()) luma = ByteArray(buffer.remaining())
                    buffer.get(luma)
                    val rows = luma.size / plane.rowStride.coerceAtLeast(1)
                    val text = decoder.decode(luma, plane.rowStride, proxy.width, minOf(proxy.height, rows))
                    if (text != null) main.execute { if (!done.get() && callback(text)) done.set(true) }
                } finally {
                    proxy.close()
                }
            }
            provider.unbindAll()
            cameraHolder[0] = provider.bindToLifecycle(lifecycle, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
        }, ContextCompat.getMainExecutor(context))
        onDispose {
            runCatching { providerFuture.get().unbindAll() }
        }
    }
    DisposableEffect(torch) {
        cameraHolder[0]?.cameraControl?.enableTorch(torch)
        onDispose { }
    }
    AndroidView({ previewView }, modifier.fillMaxSize())
}
