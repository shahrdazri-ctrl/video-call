package com.aether.core.webrtc.e2ee

import livekit.org.webrtc.FrameCryptor
import livekit.org.webrtc.FrameCryptorAlgorithm
import livekit.org.webrtc.FrameCryptorFactory
import livekit.org.webrtc.PeerConnectionFactory
import livekit.org.webrtc.RtpReceiver
import livekit.org.webrtc.RtpSender

/** Attaches native AES-GCM frame cryptors to the senders/receivers of a 1:1 PeerConnection. */
class PeerFrameCryptors(
    private val factory: PeerConnectionFactory,
    private val keyProvider: AetherFrameKeyProvider,
) {
    private val cryptors = ArrayList<FrameCryptor>()
    private val senderCryptors = ArrayList<FrameCryptor>()

    fun encryptSender(sender: RtpSender, localParticipantId: String, keyIndex: Int) {
        val cryptor = FrameCryptorFactory.createFrameCryptorForRtpSender(
            factory,
            sender,
            localParticipantId,
            FrameCryptorAlgorithm.AES_GCM,
            keyProvider.rtcKeyProvider,
        )
        cryptor.setKeyIndex(keyIndex)
        cryptor.setEnabled(true)
        synchronized(cryptors) {
            cryptors += cryptor
            senderCryptors += cryptor
        }
    }

    fun decryptReceiver(receiver: RtpReceiver, remoteParticipantId: String) {
        val cryptor = FrameCryptorFactory.createFrameCryptorForRtpReceiver(
            factory,
            receiver,
            remoteParticipantId,
            FrameCryptorAlgorithm.AES_GCM,
            keyProvider.rtcKeyProvider,
        )
        cryptor.setEnabled(true)
        synchronized(cryptors) { cryptors += cryptor }
    }

    /** Switches every sender cryptor to a new local key index after rotation. */
    fun useSenderKeyIndex(keyIndex: Int) = synchronized(cryptors) { senderCryptors.forEach { it.setKeyIndex(keyIndex) } }

    fun dispose() = synchronized(cryptors) {
        cryptors.forEach(FrameCryptor::dispose)
        cryptors.clear()
        senderCryptors.clear()
    }
}
