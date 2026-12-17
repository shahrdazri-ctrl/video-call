package com.aether.core.media.qr

import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.aether.core.common.log.SafeLogger
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Live camera QR scanner (CameraX preview + ZXing on a background analyzer). [onScanned] is called on the main thread
 * for each distinct decoded payload until it returns true (accepted), after which scanning stops. The caller owns the
 * camera permission.
 */
@Composable
fun QrScanner(onScanned: (String) -> Boolean, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val callback by rememberUpdatedState(onScanned)
    val previewView = remember { PreviewView(context).apply { scaleType = PreviewView.ScaleType.FILL_CENTER } }
    DisposableEffect(lifecycleOwner) {
        val executor = Executors.newSingleThreadExecutor()
        val done = AtomicBoolean(false)
        val main = ContextCompat.getMainExecutor(context)
        var last: String? = null
        val analysis = ImageAnalysis.Builder()
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .build()
            .apply {
                setAnalyzer(executor) { image ->
                    val text = if (done.get()) null else image.use(::decode)
                    if (text != null && text != last) {
                        last = text
                        main.execute { if (!done.get() && callback(text)) done.set(true) }
                    }
                }
            }
        val future = ProcessCameraProvider.getInstance(context)
        var provider: ProcessCameraProvider? = null
        future.addListener({
            try {
                val cameras = future.get()
                provider = cameras
                val preview = Preview.Builder().build().also { it.surfaceProvider = previewView.surfaceProvider }
                cameras.unbindAll()
                cameras.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
            } catch (e: IllegalStateException) {
                SafeLogger.e(TAG, e) { "camera unavailable" }
            } catch (e: IllegalArgumentException) {
                SafeLogger.e(TAG, e) { "no back camera" }
            } catch (e: ExecutionException) {
                SafeLogger.e(TAG, e) { "camera provider failed" }
            }
        }, main)
        onDispose {
            done.set(true)
            provider?.unbindAll()
            analysis.clearAnalyzer()
            executor.shutdown()
        }
    }
    AndroidView(factory = { previewView }, modifier = modifier)
}

private fun decode(image: ImageProxy): String? {
    val plane = image.planes.firstOrNull() ?: return null
    val buffer = plane.buffer.duplicate()
    val bytes = ByteArray(buffer.remaining()).also(buffer::get)
    return QrCodes.decode(bytes, image.width, image.height, plane.rowStride)
}

private const val TAG = "QrScanner"
