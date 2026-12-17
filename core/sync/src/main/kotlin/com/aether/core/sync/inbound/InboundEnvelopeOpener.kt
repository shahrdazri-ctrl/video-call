package com.aether.core.sync.inbound

import com.aether.core.crypto.CryptoException
import com.aether.core.crypto.identity.ProtocolAddress
import com.aether.core.crypto.session.SessionManager
import com.aether.core.network.codec.FrameCodecException
import com.aether.core.network.codec.ZstdDictionaryCompressor
import com.aether.core.proto.WireIds.toByteString
import com.aether.core.proto.WireIds.toUlidOrNull
import com.aether.core.proto.wire.Content
import com.aether.core.proto.wire.EncryptedMessage
import com.aether.core.sync.outbox.EnvelopeBurst
import com.google.protobuf.InvalidProtocolBufferException
import java.io.IOException

/** A received envelope after decryption. */
sealed interface Opened {
    val envelope: EncryptedMessage

    class Decrypted(
        override val envelope: EncryptedMessage,
        val senderUser: String,
        val senderDevice: Int,
        val content: Content,
    ) : Opened

    /** Several messages sealed together ([com.aether.core.sync.outbox.EnvelopeBurst]); each item has its own id. */
    class Burst(override val envelope: EncryptedMessage, val items: List<Decrypted>) : Opened

    /** Could not be opened; [reason] is a machine-readable code (never content). The envelope is still acknowledged. */
    class Failed(override val envelope: EncryptedMessage, val reason: String) : Opened
}

fun interface InboundEnvelopeOpener {
    suspend fun open(envelope: EncryptedMessage): Opened
}

/**
 * Production opener for pairwise envelopes (`PREKEY` / `CIPHERTEXT`, as produced by `SessionEnvelopeSealer`):
 * ratchet-decrypts, then inflates the chat_v1-dictionary frame and parses `Content`.
 */
class SessionEnvelopeOpener(
    private val sessions: SessionManager,
    private val compressor: ZstdDictionaryCompressor,
) : InboundEnvelopeOpener {
    override suspend fun open(envelope: EncryptedMessage): Opened {
        val sender = try {
            envelope.senderUser.toUlidOrNull()
        } catch (_: IllegalArgumentException) {
            null
        } ?: return Opened.Failed(envelope, "NO_SENDER")
        if (envelope.type != EncryptedMessage.Type.PREKEY && envelope.type != EncryptedMessage.Type.CIPHERTEXT) {
            return Opened.Failed(envelope, "UNSUPPORTED_TYPE_${envelope.type.number}")
        }
        if (envelope.senderDevice !in 1..ProtocolAddress.MAX_DEVICE_ID) return Opened.Failed(envelope, "BAD_DEVICE")
        return try {
            val plaintext = sessions.decrypt(ProtocolAddress(sender.toString(), envelope.senderDevice), envelope.ciphertext.toByteArray())
            decodeOpened(envelope, sender.toString(), envelope.senderDevice, compressor.decode(plaintext))
        } catch (e: CryptoException) {
            Opened.Failed(envelope, "DECRYPT_${e.javaClass.simpleName}")
        } catch (_: FrameCodecException) {
            Opened.Failed(envelope, "CODEC")
        } catch (_: InvalidProtocolBufferException) {
            Opened.Failed(envelope, "CONTENT")
        } catch (_: IOException) {
            Opened.Failed(envelope, "BURST")
        }
    }
}

/**
 * Turns the decompressed plaintext of one envelope into [Opened]: a single `Content`, or the items of an
 * [EnvelopeBurst] (each re-stamped with its own id). Shared by the pairwise and the Sender-Key openers.
 * Throws [InvalidProtocolBufferException] / [IOException] for malformed plaintext.
 */
internal fun decodeOpened(envelope: EncryptedMessage, sender: String, senderDevice: Int, decoded: ByteArray): Opened =
    if (EnvelopeBurst.isBurst(decoded)) {
        val items = EnvelopeBurst.decode(decoded).map { item ->
            val single = envelope.toBuilder().setId(item.id.toByteString()).build()
            Opened.Decrypted(single, sender, senderDevice, Content.parseFrom(item.content))
        }
        Opened.Burst(envelope, items)
    } else {
        Opened.Decrypted(envelope, sender, senderDevice, Content.parseFrom(decoded))
    }
