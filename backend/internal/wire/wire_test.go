package wire

import (
	"bytes"
	"encoding/hex"
	"testing"

	"google.golang.org/protobuf/proto"
)

func seqBytes(start byte, n int) []byte {
	b := make([]byte, n)
	for i := range b {
		b[i] = start + byte(i)
	}
	return b
}

// goldenFrame is mirrored byte-for-byte in core/proto WireSchemaTest (cross-language compatibility).
func goldenFrame() *ClientFrame {
	return &ClientFrame{
		Seq: 42,
		Body: &ClientFrame_Send{Send: &EncryptedMessage{
			Id:           seqBytes(0x01, 16),
			SenderUser:   seqBytes(0x20, 16),
			SenderDevice: 1,
			Recipient:    seqBytes(0x40, 16),
			Type:         EncryptedMessage_CIPHERTEXT,
			Ciphertext:   []byte("sealed"),
			Flags:        uint32(EncryptedMessage_SILENT),
		}},
	}
}

const goldenHex = "082a12440a100102030405060708090a0b0c0d0e0f101210202122232425262728292a2b2c2d2e2f" +
	"18012210404142434445464748494a4b4c4d4e4f30013a067365616c65644801"

func TestGoldenEncodingMatchesKotlin(t *testing.T) {
	got, err := proto.MarshalOptions{Deterministic: true}.Marshal(goldenFrame())
	if err != nil {
		t.Fatal(err)
	}
	if hex.EncodeToString(got) != goldenHex {
		t.Fatalf("golden mismatch:\n got %x\nwant %s", got, goldenHex)
	}
}

func TestRoundTripAllFrames(t *testing.T) {
	frames := []proto.Message{
		goldenFrame(),
		&ServerFrame{Seq: 9, AckSeq: []uint32{1, 2, 3}, Body: &ServerFrame_Receipt{Receipt: &ServerReceipt{MessageId: seqBytes(1, 16), ServerTs: 1765000000000}}},
		&AckBatch{Kind: AckBatch_READ, MessageIds: seqBytes(0, 32)},
		&PreKeyBundle{UserId: seqBytes(1, 16), DeviceId: 1, IdentityKey: seqBytes(0, 32),
			SignedPrekey: &SignedPreKey{KeyId: 1, PublicKey: seqBytes(0, 32), Signature: seqBytes(0, 64)},
			PqPrekey:     &PqPreKey{KeyId: 2, PublicKey: bytes.Repeat([]byte{7}, 1184), Signature: seqBytes(0, 64)}},
		&CallSignal{CallId: seqBytes(5, 16), Payload: &CallSignal_IceRestart{IceRestart: &CallSignal_IceRestartOffer{Sdp: "v=0"}}},
		&Content{Text: "hi", PollVote: &PollVote{PollId: seqBytes(1, 16), OptionIndexes: []uint32{0, 3}},
			Attachments: []*MediaAttachment{{MediaId: seqBytes(2, 16), ThumbHash: seqBytes(0, 25), ChunkSize: 65536, ChunkCount: 2}}},
		&StoryFrame{StoryId: seqBytes(3, 16), Audience: StoryFrame_CLOSE_FRIENDS, TtlS: 86400},
		&GroupEvent{GroupId: seqBytes(4, 16), Type: GroupEvent_MEMBERS_ADDED, Members: seqBytes(0, 48), Epoch: 3},
		&PresenceUpdate{State: PresenceUpdate_TYPING, ChatId: seqBytes(1, 16)},
		&SyncCursor{AfterId: seqBytes(1, 16), Limit: 100, StreamPos: "1-0"},
	}
	for _, m := range frames {
		b, err := proto.Marshal(m)
		if err != nil {
			t.Fatal(err)
		}
		out := m.ProtoReflect().New().Interface()
		if err := proto.Unmarshal(b, out); err != nil {
			t.Fatal(err)
		}
		if !proto.Equal(m, out) {
			t.Fatalf("round trip mismatch for %T", m)
		}
	}
}

func TestAckBatchIsCompact(t *testing.T) {
	ack := &ClientFrame{Seq: 1, Body: &ClientFrame_Ack{Ack: &AckBatch{Kind: AckBatch_SERVER_DELIVERY, MessageIds: make([]byte, 16*50)}}}
	b, _ := proto.Marshal(ack)
	if len(b) > 16*50+12 {
		t.Fatalf("ack frame too big: %d", len(b))
	}
}
