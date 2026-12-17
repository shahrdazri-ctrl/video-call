package com.aether.core.webrtc.e2ee

import java.nio.ByteBuffer
import kotlinx.coroutines.flow.Flow

/**
 * A media key travelling inside a Signal-encrypted message. Compact binary: version(1) ‖ keyIndex(1) ‖ callIdLen(1)
 * ‖ callId ‖ key(32).
 */
class CallKeyEnvelope(val callId: ByteArray, val keyIndex: Int, val material: ByteArray) {
    init {
        require(callId.size in 1..MAX_CALL_ID) { "call id length" }
        require(keyIndex in 0 until CallMediaKeyRing.RING_SIZE) { "key index" }
        require(material.size == CallMediaKeyRing.KEY_BYTES) { "key length" }
    }

    fun encode(): ByteArray = ByteBuffer.allocate(3 + callId.size + material.size)
        .put(VERSION).put(keyIndex.toByte()).put(callId.size.toByte()).put(callId).put(material).array()

    override fun toString(): String = "CallKeyEnvelope(index=$keyIndex, material=[REDACTED])"

    companion object {
        private const val VERSION: Byte = 1
        private const val MAX_CALL_ID = 64

        fun decode(bytes: ByteArray): CallKeyEnvelope {
            if (bytes.size < 3 || bytes[0] != VERSION) throw SFrameException("unsupported call key envelope")
            val idLen = bytes[2].toInt() and 0xFF
            if (bytes.size != 3 + idLen + CallMediaKeyRing.KEY_BYTES) throw SFrameException("malformed call key envelope")
            return CallKeyEnvelope(bytes.copyOfRange(3, 3 + idLen), bytes[1].toInt() and 0xFF, bytes.copyOfRange(3 + idLen, bytes.size))
        }
    }
}

/** A key envelope received from [fromParticipant] (already Signal-decrypted and authenticated by `:app`). */
class IncomingCallKey(val fromParticipant: String, val envelope: CallKeyEnvelope)

/**
 * Signal-protected key channel, bound in `:app`: [send] encrypts the envelope with the Double Ratchet session of
 * each recipient (1:1) or the group's Sender Key (group calls) and delivers it as an ephemeral message; [incoming]
 * yields authenticated envelopes from peers.
 */
interface CallKeyDistributor {
    suspend fun send(callId: ByteArray, recipients: List<String>, envelope: CallKeyEnvelope)

    val incoming: Flow<IncomingCallKey>
}
