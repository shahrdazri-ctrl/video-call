package com.aether.core.media.qr

import androidx.compose.runtime.Immutable
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.ChecksumException
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.FormatException
import com.google.zxing.NotFoundException
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/** A QR code's module grid (true = dark), row-major, without quiet zone. */
@Immutable
class QrMatrix(val size: Int, private val modules: BooleanArray) {
    operator fun get(x: Int, y: Int): Boolean = modules[y * size + x]
}

/** On-device QR encode/decode (ZXing); used for contact codes (Phase 084) and device linking (Phase 164). */
object QrCodes {
    fun encode(text: String, level: ErrorCorrectionLevel = ErrorCorrectionLevel.M): QrMatrix {
        val hints = mapOf(EncodeHintType.ERROR_CORRECTION to level, EncodeHintType.MARGIN to 0, EncodeHintType.CHARACTER_SET to "UTF-8")
        val bits = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, hints)
        val size = bits.width
        return QrMatrix(size, BooleanArray(size * size) { bits[it % size, it / size] })
    }

    /**
     * Decodes a QR code from the luminance (Y) plane of a camera frame; null when none is readable. Inverted codes
     * (light on dark) are tried too.
     */
    fun decode(luminance: ByteArray, width: Int, height: Int, rowStride: Int = width): String? {
        val source = PlanarYUVLuminanceSource(luminance, rowStride, height, 0, 0, width, height, false)
        val hints = mapOf(DecodeHintType.TRY_HARDER to true, DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE))
        val reader = QRCodeReader()
        return sequenceOf(source, source.invert()).firstNotNullOfOrNull { candidate ->
            try {
                reader.decode(BinaryBitmap(HybridBinarizer(candidate)), hints).text
            } catch (_: NotFoundException) {
                null
            } catch (_: ChecksumException) {
                null
            } catch (_: FormatException) {
                null
            } finally {
                reader.reset()
            }
        }
    }
}
