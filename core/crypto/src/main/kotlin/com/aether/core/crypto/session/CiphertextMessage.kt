package com.aether.core.crypto.session

import com.aether.core.crypto.InvalidMessageException
import com.aether.core.crypto.MalformedDataException
import com.aether.core.crypto.pqxdh.PqxdhHeader
import com.aether.core.crypto.util.ByteReader
import com.aether.core.crypto.util.ByteWriter

/** Wire envelope produced by [SessionManager.encrypt]. */
sealed class CiphertextMessage {
    abstract val type: Int

    abstract fun serialize(): ByteArray

    /** First message(s) of a session: carries the PQXDH header so the responder can bootstrap offline. */
    class PreKey(val registrationId: Int, val header: PqxdhHeader, val ratchetMessage: ByteArray) : CiphertextMessage() {
        override val type = TYPE_PREKEY

        override fun serialize(): ByteArray =
            ByteWriter().byte(type).int(registrationId).bytes(header.serialize()).bytes(ratchetMessage).toByteArray()
    }

    /** Regular Double Ratchet message. */
    class Whisper(val ratchetMessage: ByteArray) : CiphertextMessage() {
        override val type = TYPE_WHISPER

        override fun serialize(): ByteArray = byteArrayOf(type.toByte()) + ratchetMessage
    }

    companion object {
        const val TYPE_WHISPER = 2
        const val TYPE_PREKEY = 3

        fun deserialize(bytes: ByteArray): CiphertextMessage {
            if (bytes.isEmpty()) throw InvalidMessageException("empty message")
            return try {
                when (bytes[0].toInt()) {
                    TYPE_WHISPER -> Whisper(bytes.copyOfRange(1, bytes.size))
                    TYPE_PREKEY -> ByteReader(bytes, 1).run {
                        val regId = int()
                        val header = PqxdhHeader.read(ByteReader(bytes()))
                        PreKey(regId, header, bytes()).also { expectEnd() }
                    }
                    else -> throw InvalidMessageException("unknown message type")
                }
            } catch (e: MalformedDataException) {
                throw InvalidMessageException("malformed message", e)
            }
        }
    }
}
