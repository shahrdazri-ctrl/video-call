package com.aether.core.crypto.secure

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.aether.core.common.dispatchers.AetherDispatchers
import com.aether.core.crypto.InvalidMessageException
import com.aether.core.crypto.primitives.AesGcm
import com.aether.core.crypto.primitives.wipeAll
import kotlinx.coroutines.withContext

/**
 * Phase 055 — view-once images are decrypted into memory and decoded straight from the byte array:
 * no temp file, no cache, no MediaStore, so nothing persists after the viewer closes. The decrypted
 * buffer is zeroized right after decoding; callers `recycle()` the bitmap on close.
 */
class ViewOnceMediaDecoder(private val dispatchers: AetherDispatchers) {
    /**
     * @param sealed `nonce || ciphertext || tag` as produced by [AesGcm.seal].
     * @param maxDimension downsampling bound to keep memory predictable.
     */
    suspend fun decode(sealed: ByteArray, key: ByteArray, associatedData: ByteArray, maxDimension: Int = 2048): Bitmap =
        withContext(dispatchers.default) {
            val plaintext = AesGcm.open(key, sealed, associatedData)
            try {
                decodeInMemory(plaintext, maxDimension)
            } finally {
                wipeAll(plaintext)
            }
        }

    companion object {
        fun decodeInMemory(bytes: ByteArray, maxDimension: Int): Bitmap {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw InvalidMessageException("not a decodable image")
            val options = BitmapFactory.Options().apply { inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, maxDimension) }
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: throw InvalidMessageException("image decode failed")
        }

        fun sampleSize(width: Int, height: Int, maxDimension: Int): Int {
            var sample = 1
            while (width / sample > maxDimension || height / sample > maxDimension) sample *= 2
            return sample
        }
    }
}
