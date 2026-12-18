package com.aether.core.webrtc.session

/**
 * Tiny in-call state messages exchanged over the 1:1 data channel (DTLS-protected end to end): 1-byte type +
 * 1-byte flag. Kept separate from signaling so mute/camera indicators update without a server round trip.
 */
sealed interface CallControlMessage {
    data class Muted(val muted: Boolean) : CallControlMessage
    data class CameraOn(val on: Boolean) : CallControlMessage
    data class Presenting(val active: Boolean) : CallControlMessage
    data class Held(val held: Boolean) : CallControlMessage

    fun encode(): ByteArray = when (this) {
        is Muted -> byteArrayOf(TYPE_MUTED, flag(muted))
        is CameraOn -> byteArrayOf(TYPE_CAMERA, flag(on))
        is Presenting -> byteArrayOf(TYPE_PRESENTING, flag(active))
        is Held -> byteArrayOf(TYPE_HELD, flag(held))
    }

    companion object {
        private const val TYPE_MUTED: Byte = 1
        private const val TYPE_CAMERA: Byte = 2
        private const val TYPE_PRESENTING: Byte = 4
        private const val TYPE_HELD: Byte = 3

        /** Returns `null` for unknown/garbled messages (forward compatible). */
        fun decode(bytes: ByteArray): CallControlMessage? {
            if (bytes.size != 2) return null
            val on = bytes[1].toInt() != 0
            return when (bytes[0]) {
                TYPE_MUTED -> Muted(on)
                TYPE_CAMERA -> CameraOn(on)
                TYPE_PRESENTING -> Presenting(on)
                TYPE_HELD -> Held(on)
                else -> null
            }
        }

        private fun flag(value: Boolean): Byte = if (value) 1 else 0
    }
}
