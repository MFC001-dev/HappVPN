package app.happ.vpn.ui.screens

import android.os.Handler
import android.os.Looper
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import java.nio.ByteBuffer
import java.util.EnumMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * CameraX analyzer that pipes the Y plane of every frame through ZXing.
 *
 * Only the first successful decode is delivered: once the screen has a payload it stops
 * decoding (and closes frames as usual) so the scanner cannot fire twice.
 */
internal class ZxingImageAnalyzer(private val onResult: (String) -> Unit) : ImageAnalysis.Analyzer {

    private val delivered = AtomicBoolean(false)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val reader = MultiFormatReader().apply {
        setHints(
            EnumMap<DecodeHintType, Any>(DecodeHintType::class.java).apply {
                put(
                    DecodeHintType.POSSIBLE_FORMATS,
                    listOf(
                        BarcodeFormat.QR_CODE,
                        BarcodeFormat.DATA_MATRIX,
                        BarcodeFormat.AZTEC,
                        BarcodeFormat.PDF_417
                    )
                )
                put(DecodeHintType.TRY_HARDER, true)
            }
        )
    }

    override fun analyze(image: ImageProxy) {
        try {
            if (delivered.get()) return
            val plane = image.planes.firstOrNull() ?: return
            val width = image.width
            val height = image.height
            var source: LuminanceSource = PlanarYUVLuminanceSource(
                copyLuminancePlane(plane.buffer, width, height, plane.rowStride, plane.pixelStride),
                width,
                height,
                0,
                0,
                width,
                height,
                false
            )
            val rotation = ((image.imageInfo.rotationDegrees % 360) + 360) % 360
            val quarterTurns = when (rotation) {
                90 -> 3
                180 -> 2
                270 -> 1
                else -> 0
            }
            repeat(quarterTurns) { source = source.rotateCounterClockwise() }
            val result = reader.decodeWithState(BinaryBitmap(HybridBinarizer(source)))
            if (delivered.compareAndSet(false, true)) {
                mainHandler.post { onResult(result.text) }
            }
        } catch (e: Exception) {
            // No code in this frame / unreadable frame: CameraX keeps feeding us more.
        } finally {
            image.close()
        }
    }

    private fun copyLuminancePlane(
        source: ByteBuffer,
        width: Int,
        height: Int,
        rowStride: Int,
        pixelStride: Int
    ): ByteArray {
        val buffer = source.duplicate()
        val position = buffer.position()
        val bytes = ByteArray(width * height)
        for (row in 0 until height) {
            val rowStart = row * rowStride + position
            val outputStart = row * width
            for (column in 0 until width) {
                bytes[outputStart + column] = buffer.get(rowStart + column * pixelStride)
            }
        }
        return bytes
    }
}
