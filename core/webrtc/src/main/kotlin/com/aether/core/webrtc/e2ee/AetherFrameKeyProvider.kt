package com.aether.core.webrtc.e2ee

import android.util.Base64
import io.livekit.android.e2ee.KeyProvider
import livekit.org.webrtc.FrameCryptorFactory
import livekit.org.webrtc.FrameCryptorKeyProvider

/**
 * Bridges [CallMediaKeyRing] into libwebrtc's native AES-GCM frame cryptor (SFrame-style insertable streams) for
 * both LiveKit rooms (as a LiveKit [KeyProvider]) and 1:1 PeerConnections. Keys are raw 256-bit material; LiveKit's
 * string-key API is supported by passing base64 material.
 */
class AetherFrameKeyProvider(private val keyRing: CallMediaKeyRing) : KeyProvider, KeyRingListener {
    private val native: FrameCryptorKeyProvider = FrameCryptorFactory.createFrameCryptorKeyProvider(
        false,
        RATCHET_SALT,
        RATCHET_WINDOW,
        UNENCRYPTED_MAGIC,
        FAILURE_TOLERANCE,
        CallMediaKeyRing.RING_SIZE,
        true,
    )

    override var enableSharedKey: Boolean = false

    init {
        keyRing.addListener(this)
    }

    override fun onKey(key: ParticipantKey) {
        native.setKey(key.participantId, key.keyIndex, key.material)
    }

    override fun setSharedKey(key: String, keyIndex: Int?): Boolean = native.setSharedKey(keyIndex ?: 0, Base64.decode(key, Base64.NO_WRAP))

    override fun ratchetSharedKey(keyIndex: Int?): ByteArray = native.ratchetSharedKey(keyIndex ?: 0)

    override fun exportSharedKey(keyIndex: Int?): ByteArray = native.exportSharedKey(keyIndex ?: 0)

    override fun setKey(key: String, participantId: String?, keyIndex: Int?) {
        val id = participantId ?: return
        native.setKey(id, keyIndex ?: 0, Base64.decode(key, Base64.NO_WRAP))
    }

    override fun ratchetKey(participantId: String, keyIndex: Int?): ByteArray = native.ratchetKey(participantId, keyIndex ?: 0)

    override fun exportKey(participantId: String, keyIndex: Int?): ByteArray = native.exportKey(participantId, keyIndex ?: 0)

    override fun setSifTrailer(trailer: ByteArray) = native.setSifTrailer(trailer)

    override val rtcKeyProvider: FrameCryptorKeyProvider get() = native

    fun dispose() {
        keyRing.removeListener(this)
        native.dispose()
    }

    private companion object {
        val RATCHET_SALT = "AetherFrameRatchet".toByteArray(Charsets.US_ASCII)
        const val RATCHET_WINDOW = 0
        val UNENCRYPTED_MAGIC = "AETHER-SIF".toByteArray(Charsets.US_ASCII)
        const val FAILURE_TOLERANCE = -1
    }
}
