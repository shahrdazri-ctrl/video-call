package com.aether.core.webrtc.group

import com.aether.core.common.log.SafeLogger
import com.aether.core.webrtc.e2ee.CallMediaKeyRing
import com.aether.core.webrtc.e2ee.KeyRingListener
import com.aether.core.webrtc.e2ee.ParticipantKey
import com.aether.core.webrtc.e2ee.SFrameCipher
import com.aether.core.webrtc.e2ee.SFrameException
import com.aether.core.webrtc.e2ee.SFrameHeader

/**
 * End-to-end protection of SFU data messages (reactions, raise-hand, floor control, watch-together): each message is
 * an SFrame (RFC 9605) sealed with the sender's media key, so the SFU only relays ciphertext. The key id is
 * `participantTag(id) << 4 | keyIndex`; on receipt the tag must match the participant LiveKit says sent it, so a
 * member cannot forge messages under another member's identity. Not thread-safe: confine to one dispatcher.
 */
class GroupDataSealer(private val keyRing: CallMediaKeyRing) : KeyRingListener {
    private val cipher = SFrameCipher()
    private val latestIndex = HashMap<String, Int>()

    init {
        keyRing.addListener(this)
    }

    override fun onKey(key: ParticipantKey) = synchronized(this) {
        cipher.addKey(CallMediaKeyRing.sframeKeyId(participantTag(key.participantId), key.keyIndex), key.material)
        latestIndex[key.participantId] = key.keyIndex
    }

    /** Seals [payload] for the room, or `null` when no local key exists yet. */
    fun seal(topic: String, payload: ByteArray): ByteArray? = synchronized(this) {
        val local = keyRing.localParticipantId
        val index = latestIndex[local] ?: return null
        cipher.encrypt(CallMediaKeyRing.sframeKeyId(participantTag(local), index), payload, topic.toByteArray())
    }

    /** Opens a message from [senderId]; `null` if forged, replayed, or sealed with an unknown key. */
    fun open(senderId: String, topic: String, frame: ByteArray): ByteArray? = synchronized(this) {
        try {
            val (header, _) = SFrameHeader.decode(frame)
            if (header.keyId ushr KEY_INDEX_BITS != participantTag(senderId).toLong()) return null
            cipher.decrypt(frame, topic.toByteArray())
        } catch (e: SFrameException) {
            SafeLogger.w(TAG, e) { "dropped unverifiable data message" }
            null
        }
    }

    fun close() {
        keyRing.removeListener(this)
        synchronized(this) { cipher.clear() }
    }

    companion object {
        private const val TAG = "GroupData"
        private const val KEY_INDEX_BITS = 4
        private const val TAG_MASK = 0x0FFF_FFFF

        /** Stable 28-bit tag of a participant id (FNV-1a), so key ids fit SFrame's compact encodings. */
        fun participantTag(participantId: String): Int {
            var h = FNV_OFFSET
            participantId.toByteArray().forEach { b ->
                h = h xor (b.toInt() and BYTE_MASK)
                h *= FNV_PRIME
            }
            return h and TAG_MASK
        }

        private const val FNV_OFFSET = -0x7ee3623b
        private const val FNV_PRIME = 0x01000193
        private const val BYTE_MASK = 0xFF
    }
}
