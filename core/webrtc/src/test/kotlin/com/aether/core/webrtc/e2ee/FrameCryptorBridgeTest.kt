package com.aether.core.webrtc.e2ee

import android.util.Base64
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import io.mockk.verify
import livekit.org.webrtc.FrameCryptor
import livekit.org.webrtc.FrameCryptorAlgorithm
import livekit.org.webrtc.FrameCryptorFactory
import livekit.org.webrtc.FrameCryptorKeyProvider
import livekit.org.webrtc.PeerConnectionFactory
import livekit.org.webrtc.RtpReceiver
import livekit.org.webrtc.RtpSender
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The native libwebrtc frame cryptor is replaced by MockK stand-ins: these tests pin the bridging logic (which key
 * goes to which participant/index, sender re-keying, disposal), not the AES-GCM transform itself.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FrameCryptorBridgeTest {

    private val native = mockk<FrameCryptorKeyProvider>(relaxed = true)
    private val keyRing = CallMediaKeyRing("me")

    @Before
    fun setUp() {
        mockkStatic(FrameCryptorFactory::class)
        every {
            FrameCryptorFactory.createFrameCryptorKeyProvider(any(), any(), any(), any(), any(), any(), any())
        } returns native
    }

    @After
    fun tearDown() = unmockkAll()

    @Test
    fun keyRingChangesAreForwardedToTheNativeProvider() {
        val provider = AetherFrameKeyProvider(keyRing)
        val local = keyRing.rotateLocal()
        verify { native.setKey("me", local.keyIndex, local.material) }
        keyRing.installRemote("peer", 2, ByteArray(32) { 7 })
        verify { native.setKey("peer", 2, ByteArray(32) { 7 }) }

        provider.dispose()
        keyRing.rotateLocal()
        verify(exactly = 1) { native.setKey("me", any(), any()) }
        verify { native.dispose() }
    }

    @Test
    fun liveKitStringKeyApiDecodesBase64AndDefaultsIndexes() {
        val provider = AetherFrameKeyProvider(keyRing)
        val material = ByteArray(32) { it.toByte() }
        val b64 = Base64.encodeToString(material, Base64.NO_WRAP)
        every { native.setSharedKey(0, material) } returns true
        every { native.ratchetSharedKey(0) } returns byteArrayOf(1)
        every { native.exportSharedKey(3) } returns byteArrayOf(2)
        every { native.ratchetKey("p", 0) } returns byteArrayOf(3)
        every { native.exportKey("p", 1) } returns byteArrayOf(4)

        assertTrue(provider.setSharedKey(b64, null))
        assertArrayEquals(byteArrayOf(1), provider.ratchetSharedKey(null))
        assertArrayEquals(byteArrayOf(2), provider.exportSharedKey(3))
        assertArrayEquals(byteArrayOf(3), provider.ratchetKey("p", null))
        assertArrayEquals(byteArrayOf(4), provider.exportKey("p", 1))
        provider.setKey(b64, "p", null)
        provider.setKey(b64, null, 4)
        provider.setSifTrailer(byteArrayOf(9))
        provider.enableSharedKey = true

        verify { native.setKey("p", 0, material) }
        verify(exactly = 1) { native.setKey(any(), any(), any()) }
        verify { native.setSifTrailer(byteArrayOf(9)) }
        assertSame(native, provider.rtcKeyProvider)
        assertTrue(provider.enableSharedKey)
    }

    @Test
    fun peerCryptorsEncryptSendersDecryptReceiversAndRekey() {
        val provider = AetherFrameKeyProvider(keyRing)
        val factory = mockk<PeerConnectionFactory>()
        val sender = mockk<RtpSender>()
        val receiver = mockk<RtpReceiver>()
        val senderCryptor = mockk<FrameCryptor>(relaxed = true)
        val receiverCryptor = mockk<FrameCryptor>(relaxed = true)
        every {
            FrameCryptorFactory.createFrameCryptorForRtpSender(factory, sender, "me", FrameCryptorAlgorithm.AES_GCM, native)
        } returns senderCryptor
        every {
            FrameCryptorFactory.createFrameCryptorForRtpReceiver(factory, receiver, "peer", FrameCryptorAlgorithm.AES_GCM, native)
        } returns receiverCryptor

        val cryptors = PeerFrameCryptors(factory, provider)
        cryptors.encryptSender(sender, "me", keyIndex = 1)
        cryptors.decryptReceiver(receiver, "peer")
        cryptors.useSenderKeyIndex(2)
        cryptors.dispose()
        cryptors.useSenderKeyIndex(3)

        verify { senderCryptor.setKeyIndex(1) }
        verify { senderCryptor.setKeyIndex(2) }
        verify(exactly = 0) { senderCryptor.setKeyIndex(3) }
        verify(exactly = 0) { receiverCryptor.setKeyIndex(any()) }
        verify { senderCryptor.setEnabled(true) }
        verify { receiverCryptor.setEnabled(true) }
        verify { senderCryptor.dispose() }
        verify { receiverCryptor.dispose() }
    }
}
