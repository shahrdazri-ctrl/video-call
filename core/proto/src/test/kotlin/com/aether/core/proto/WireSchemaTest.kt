package com.aether.core.proto

import com.aether.core.common.id.Ulid
import com.aether.core.common.id.UlidGenerator
import com.aether.core.common.time.FakeClock
import com.aether.core.proto.WireIds.toByteString
import com.aether.core.proto.WireIds.toUlid
import com.aether.core.proto.WireIds.toUlidOrNull
import com.aether.core.proto.wire.AckBatch
import com.aether.core.proto.wire.CallSignal
import com.aether.core.proto.wire.ClientFrame
import com.aether.core.proto.wire.Content
import com.aether.core.proto.wire.EncryptedMessage
import com.aether.core.proto.wire.GroupEvent
import com.aether.core.proto.wire.MediaAttachment
import com.aether.core.proto.wire.PreKeyBundle
import com.aether.core.proto.wire.PresenceUpdate
import com.aether.core.proto.wire.ServerFrame
import com.aether.core.proto.wire.StoryFrame
import com.aether.core.proto.wire.ackBatch
import com.aether.core.proto.wire.callSignal
import com.aether.core.proto.wire.checklistOp
import com.aether.core.proto.wire.clientFrame
import com.aether.core.proto.wire.content
import com.aether.core.proto.wire.encryptedMessage
import com.aether.core.proto.wire.groupEvent
import com.aether.core.proto.wire.location
import com.aether.core.proto.wire.mediaAttachment
import com.aether.core.proto.wire.mention
import com.aether.core.proto.wire.microPreviewRef
import com.aether.core.proto.wire.oneTimePreKey
import com.aether.core.proto.wire.poll
import com.aether.core.proto.wire.pollVote
import com.aether.core.proto.wire.pqPreKey
import com.aether.core.proto.wire.preKeyBundle
import com.aether.core.proto.wire.presenceUpdate
import com.aether.core.proto.wire.reaction
import com.aether.core.proto.wire.reply
import com.aether.core.proto.wire.serverFrame
import com.aether.core.proto.wire.serverReceipt
import com.aether.core.proto.wire.signedPreKey
import com.aether.core.proto.wire.storyFrame
import com.aether.core.proto.wire.syncCursor
import com.aether.core.proto.wire.turnCredentials
import com.google.protobuf.ByteString
import kotlin.random.Random
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class WireSchemaTest {
    private val ids = UlidGenerator(FakeClock())
    private val random = Random(7)

    private fun id(): ByteString = ids.next().toByteString()

    private fun bytes(n: Int): ByteString = ByteString.copyFrom(random.nextBytes(n))

    @Test
    fun `ulid ids are 16 raw bytes and round trip`() {
        val ulid = ids.next()
        val wire = ulid.toByteString()
        assertEquals(Ulid.BYTES, wire.size())
        assertEquals(ulid, wire.toUlid())
        assertNull(ByteString.EMPTY.toUlidOrNull())
        assertThrows<IllegalArgumentException> { ByteString.copyFrom(ByteArray(15)).toUlid() }
    }

    @Test
    fun `packed id lists carry no per-item overhead`() {
        val list = List(50) { ids.next() }
        val packed = WireIds.packIds(list)
        assertEquals(50 * Ulid.BYTES, packed.size())
        assertEquals(list, WireIds.unpackIds(packed))
        assertThrows<IllegalArgumentException> { WireIds.unpackIds(ByteString.copyFrom(ByteArray(17))) }

        val ack = ackBatch {
            kind = AckBatch.Kind.READ
            messageIds = packed
        }
        val frame = clientFrame {
            seq = 300
            this.ack = ack
        }.toByteArray()
        // 800 id bytes + kind(2) + ids key/len(3) + oneof key/len(3) + seq(3).
        assertTrue(frame.size <= 50 * Ulid.BYTES + 12, "ack frame was ${frame.size} bytes")
        assertEquals(list, WireIds.unpackIds(ClientFrame.parseFrom(frame).ack.messageIds))
    }

    @Test
    fun `text message client frame has tight envelope overhead`() {
        val ciphertext = bytes(64)
        val frame = clientFrame {
            seq = 42
            send = encryptedMessage {
                this.id = id()
                senderUser = id()
                senderDevice = 1
                recipient = id()
                type = EncryptedMessage.Type.CIPHERTEXT
                this.ciphertext = ciphertext
            }
        }
        val encoded = frame.toByteArray()
        val overhead = encoded.size - ciphertext.size()
        // 3 ids (54) + small varints/tags; must stay under 64 bytes of overhead on 2G.
        assertTrue(overhead <= 64, "overhead was $overhead bytes")
        val parsed = ClientFrame.parseFrom(encoded)
        assertEquals(ClientFrame.BodyCase.SEND, parsed.bodyCase)
        assertEquals(frame, parsed)
    }

    @Test
    fun `server frame deliver receipt and transport acks round trip`() {
        val messageId = id()
        val receipt = serverFrame {
            seq = 7
            this.receipt = serverReceipt {
                this.messageId = messageId
                serverTs = 1_765_000_000_000
                deliveredDevices = 2
                queuedDevices = 1
            }
            ackSeq += listOf(1, 2, 3, 4, 5)
        }
        val encoded = receipt.toByteArray()
        val parsed = ServerFrame.parseFrom(encoded)
        assertEquals(receipt, parsed)
        assertEquals(ServerFrame.BodyCase.RECEIPT, parsed.bodyCase)
        assertEquals(listOf(1, 2, 3, 4, 5), parsed.ackSeqList)
        // Packed repeated: 5 one-byte varints share a single key + length.
        val onlyAcks = serverFrame { ackSeq += listOf(1, 2, 3, 4, 5) }.toByteArray()
        assertEquals(7, onlyAcks.size)
    }

    @Test
    fun `media attachment with 25 byte thumbhash stays compact`() {
        val attachment = mediaAttachment {
            mediaId = id()
            kind = MediaAttachment.Kind.IMAGE
            mime = "image/webp"
            size = 184_233
            mediaKey = bytes(32)
            sha256 = bytes(32)
            thumbHash = bytes(25)
            width = 1280
            height = 960
            chunkCount = 3
            chunkSize = 65_536
            microPreview = microPreviewRef {
                mediaId = id()
                size = 8_192
                width = 96
                height = 72
                mediaKey = bytes(32)
                sha256 = bytes(32)
            }
        }
        val encoded = attachment.toByteArray()
        assertEquals(25, MediaAttachment.parseFrom(encoded).thumbHash.size())
        // Key material + digests + ids dominate (32+32+25+16 + micro 16+32+32 = 185); tags, lengths, mime and dims add < 60.
        assertTrue(encoded.size < 245, "attachment was ${encoded.size} bytes")
        assertEquals(attachment, MediaAttachment.parseFrom(encoded))
    }

    @Test
    fun `rich content round trips every feature field`() {
        val target = id()
        val c = content {
            text = "Running 5 min late, order me a flat white ☕"
            reply = reply {
                messageId = target
                author = id()
                quote = "where are you?"
                quotedKind = MediaAttachment.Kind.KIND_UNSPECIFIED
            }
            mentions += mention {
                start = 0
                length = 7
                userId = id()
            }
            reaction = reaction {
                targetId = target
                emoji = "❤️"
            }
            poll = poll {
                pollId = id()
                question = "Dinner?"
                options += listOf("Pizza", "Sushi", "Tacos")
                multipleChoice = true
            }
            pollVote = pollVote {
                pollId = target
                optionIndexes += listOf(0, 2)
            }
            checklist = checklistOp {
                checklistId = id()
                op = com.aether.core.proto.wire.ChecklistOp.Op.CHECK
                itemId = 3
                lamport = 17
            }
            location = location {
                latE7 = -337_688_000
                lonE7 = 1_509_500_000
                accuracyM = 12
                name = "Café"
            }
            expireTimerS = 86_400
            flags = Content.Flag.VIEW_ONCE_VALUE or Content.Flag.FORWARDED_VALUE
            threadRoot = target
            sentAt = 1_765_000_000_123
        }
        val parsed = Content.parseFrom(c.toByteArray())
        assertEquals(c, parsed)
        assertEquals(-337_688_000, parsed.location.latE7)
        assertEquals(listOf(0, 2), parsed.pollVote.optionIndexesList)
    }

    @Test
    fun `short text content is a handful of bytes`() {
        val c = content {
            text = "ok see you soon"
            sentAt = 1_765_000_000_123
        }
        // tag+len+15 chars + tag+6-byte varint.
        assertEquals(2 + 15 + 1 + 6, c.serializedSize)
    }

    @Test
    fun `prekey bundle carries ML-KEM-768 pq prekey and signatures`() {
        val bundle = preKeyBundle {
            userId = id()
            deviceId = 2
            registrationId = 12_345
            identityKey = bytes(32)
            signedPrekey = signedPreKey {
                keyId = 7
                publicKey = bytes(32)
                signature = bytes(64)
            }
            oneTimePrekey = oneTimePreKey {
                keyId = 99
                publicKey = bytes(32)
            }
            pqPrekey = pqPreKey {
                keyId = 5
                publicKey = bytes(1184)
                signature = bytes(64)
            }
        }
        val parsed = PreKeyBundle.parseFrom(bundle.toByteArray())
        assertEquals(1184, parsed.pqPrekey.publicKey.size())
        assertEquals(64, parsed.pqPrekey.signature.size())
        assertTrue(parsed.hasOneTimePrekey())
        assertEquals(bundle, parsed)
    }

    @Test
    fun `call signals cover offer answer ice restart hangup and turn credentials`() {
        val callId = id()
        val signals = listOf(
            callSignal {
                this.callId = callId
                offer = CallSignal.SdpOffer.newBuilder().setSdp("v=0 offer").setVideo(true).build()
            },
            callSignal {
                this.callId = callId
                answer = CallSignal.SdpAnswer.newBuilder().setSdp("v=0 answer").build()
            },
            callSignal {
                this.callId = callId
                ice = CallSignal.IceCandidates.newBuilder()
                    .addCandidates(
                        CallSignal.IceCandidate.newBuilder()
                            .setCandidate("candidate:1 1 udp 2122260223 10.0.0.2 54321 typ host")
                            .setSdpMid("0"),
                    ).build()
            },
            callSignal {
                this.callId = callId
                iceRestart = CallSignal.IceRestartOffer.newBuilder().setSdp("v=0 restart").build()
            },
            callSignal {
                this.callId = callId
                hangup = CallSignal.HangupDetail.newBuilder().setReason(CallSignal.HangupDetail.Reason.BUSY).build()
            },
            callSignal { turnRequest = CallSignal.TurnCredentialsRequest.getDefaultInstance() },
            callSignal {
                turnCredentials = turnCredentials {
                    username = "1765000000:01JABCDEF"
                    password = "c2VjcmV0"
                    ttlS = 3600
                    uris += "turns:turn.aether.local:443?transport=tcp"
                }
            },
        )
        val cases = signals.map { CallSignal.parseFrom(clientFrame { call = it }.call.toByteArray()).payloadCase }
        assertEquals(
            listOf(
                CallSignal.PayloadCase.OFFER,
                CallSignal.PayloadCase.ANSWER,
                CallSignal.PayloadCase.ICE,
                CallSignal.PayloadCase.ICE_RESTART,
                CallSignal.PayloadCase.HANGUP,
                CallSignal.PayloadCase.TURN_REQUEST,
                CallSignal.PayloadCase.TURN_CREDENTIALS,
            ),
            cases,
        )
    }

    @Test
    fun `group presence sync and story frames round trip`() {
        val frames = listOf(
            clientFrame {
                group = groupEvent {
                    groupId = id()
                    type = GroupEvent.Type.MEMBERS_ADDED
                    epoch = 4
                    members = WireIds.packIds(List(3) { ids.next() })
                    role = GroupEvent.Role.MEMBER
                }
            },
            clientFrame {
                presence = presenceUpdate {
                    state = PresenceUpdate.State.TYPING
                    chatId = id()
                }
            },
            clientFrame {
                sync = syncCursor {
                    afterId = id()
                    limit = 200
                }
            },
            clientFrame {
                story = storyFrame {
                    storyId = id()
                    author = id()
                    ttlS = 86_400
                    audience = StoryFrame.Audience.CLOSE_FRIENDS
                    ciphertext = bytes(48)
                    thumbHash = bytes(25)
                    mediaBytes = 300_000
                }
            },
        )
        frames.forEach { assertEquals(it, ClientFrame.parseFrom(it.toByteArray())) }
        assertEquals(3, WireIds.unpackIds(frames[0].group.members).size)
        // Typing indicator must be tiny: it is suppressed on 2G but frequent on 3G.
        assertTrue(frames[1].serializedSize <= 22, "typing frame was ${frames[1].serializedSize}")
    }

    @Test
    fun `encoding is byte identical to the Go backend golden frame`() {
        fun seq(start: Int, n: Int) = ByteString.copyFrom(ByteArray(n) { (start + it).toByte() })
        val frame = clientFrame {
            seq = 42
            send = encryptedMessage {
                id = seq(0x01, 16)
                senderUser = seq(0x20, 16)
                senderDevice = 1
                recipient = seq(0x40, 16)
                type = EncryptedMessage.Type.CIPHERTEXT
                ciphertext = ByteString.copyFromUtf8("sealed")
                flags = EncryptedMessage.Flag.SILENT_VALUE
            }
        }
        // Mirrors backend/internal/wire/wire_test.go goldenHex.
        val golden = "082a12440a100102030405060708090a0b0c0d0e0f101210202122232425262728292a2b2c2d2e2f" +
            "18012210404142434445464748494a4b4c4d4e4f30013a067365616c65644801"
        assertEquals(golden, frame.toByteArray().joinToString("") { "%02x".format(it) })
    }

    @Test
    fun `unknown fields from a newer schema are preserved`() {
        val newer = clientFrame { seq = 1 }.toByteArray() + byteArrayOf(0xF8.toByte(), 0x07, 0x01) // field 127 varint 1
        val parsed = ClientFrame.parseFrom(newer)
        assertEquals(1, parsed.seq)
        assertEquals(newer.toList(), parsed.toByteArray().toList())
    }
}
