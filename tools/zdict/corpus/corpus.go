// Package corpus synthesizes a deterministic training corpus of representative Aether wire payloads:
// serialized plaintext Content messages (the payload compressed before encryption), coalesced Content bursts,
// unencrypted control frames (presence, acks, sync cursors, call signalling with SDP/ICE, TURN credentials,
// group events) and raw UTF-8 chat lines.
//
// Every byte is derived from a fixed seed through a self-contained SplitMix64 generator, so the corpus — and
// therefore the trained dictionary — is identical on every machine and Go version.
package corpus

import (
	"fmt"
	"strings"

	"google.golang.org/protobuf/encoding/protowire"
	"google.golang.org/protobuf/proto"

	"github.com/aether/tools/zdict/internal/wire"
)

// DefaultSeed is the seed used to train chat_v1.zdict.
const DefaultSeed uint64 = 0xAE7E_C4A7_0001

// baseTime is 2025-01-01T00:00:00Z in unix milliseconds; message clocks advance from here.
const baseTime uint64 = 1_735_689_600_000

// Rand is SplitMix64: tiny, fast and — unlike library generators — guaranteed never to change.
type Rand struct{ state uint64 }

// NewRand returns a generator seeded with seed.
func NewRand(seed uint64) *Rand { return &Rand{state: seed} }

// Uint64 returns the next pseudo-random value.
func (r *Rand) Uint64() uint64 {
	r.state += 0x9E3779B97F4A7C15
	z := r.state
	z = (z ^ (z >> 30)) * 0xBF58476D1CE4E5B9
	z = (z ^ (z >> 27)) * 0x94D049BB133111EB
	return z ^ (z >> 31)
}

// Intn returns a value in [0, n).
func (r *Rand) Intn(n int) int { return int(r.Uint64() % uint64(n)) }

// Chance reports true with probability pct/100.
func (r *Rand) Chance(pct int) bool { return r.Intn(100) < pct }

// Bytes returns n pseudo-random bytes.
func (r *Rand) Bytes(n int) []byte {
	b := make([]byte, n)
	for i := 0; i < n; i += 8 {
		v := r.Uint64()
		for j := 0; j < 8 && i+j < n; j++ {
			b[i+j] = byte(v >> (8 * j))
		}
	}
	return b
}

func pick[T any](r *Rand, s []T) T { return s[r.Intn(len(s))] }

// zipf picks from s with probability proportional to 1/(rank+1): chat vocabulary is heavily Zipfian ("ok",
// "haha", "thanks" dominate), and the phrase lists are ordered roughly by how common each phrase is.
// Integer-only arithmetic keeps it exactly reproducible.
func zipf[T any](r *Rand, s []T) T {
	const scale = 1 << 20
	var total uint64
	for i := range s {
		total += scale / uint64(i+1)
	}
	x := r.Uint64() % total
	for i := range s {
		w := scale / uint64(i+1)
		if x < w {
			return s[i]
		}
		x -= w
	}
	return s[len(s)-1]
}

// Generator produces samples from one deterministic stream.
type Generator struct {
	r      *Rand
	clock  uint64
	users  [][]byte
	recent [][]byte
	// lang is the language of the current speaker, or -1 to pick per phrase.
	lang int
}

// NewGenerator creates a generator for seed.
func NewGenerator(seed uint64) *Generator {
	g := &Generator{r: NewRand(seed), clock: baseTime, lang: -1}
	for range 24 {
		g.users = append(g.users, g.ulid())
	}
	return g
}

func (g *Generator) tick() uint64 {
	g.clock += uint64(200 + g.r.Intn(90_000))
	return g.clock
}

// ulid returns a 16-byte ULID: 48-bit ms timestamp + 80 random bits.
func (g *Generator) ulid() []byte {
	ts := g.clock
	b := make([]byte, 16)
	for i := range 6 {
		b[i] = byte(ts >> (40 - 8*i))
	}
	copy(b[6:], g.r.Bytes(10))
	return b
}

func (g *Generator) messageID() []byte {
	id := g.ulid()
	g.recent = append(g.recent, id)
	if len(g.recent) > 64 {
		g.recent = g.recent[1:]
	}
	return id
}

func (g *Generator) recentID() []byte {
	if len(g.recent) == 0 {
		return g.messageID()
	}
	return pick(g.r, g.recent)
}

var languages = [][]string{phrasesEN, phrasesES, phrasesPT, phrasesHI, phrasesAR, phrasesID, phrasesFR, phrasesDE}

// languageWeights are per-mille shares of speakers per language (sum 1000).
var languageWeights = []int{660, 70, 60, 60, 50, 40, 30, 30}

func (g *Generator) pickLanguage() int {
	x := g.r.Intn(1000)
	for i, w := range languageWeights {
		if x < w {
			return i
		}
		x -= w
	}
	return 0
}

// phrase draws from the current speaker's language (people mostly write in one language, with the odd
// English phrase mixed in).
func (g *Generator) phrase() string {
	lang := g.lang
	if lang < 0 {
		lang = g.pickLanguage()
	} else if g.r.Chance(10) {
		lang = 0
	}
	return zipf(g.r, languages[lang])
}

// Text returns one realistic short chat message.
func (g *Generator) Text() string {
	var sb strings.Builder
	parts := 1
	switch n := g.r.Intn(100); {
	case n >= 85:
		parts = 3
	case n >= 50:
		parts = 2
	}
	for i := range parts {
		p := g.phrase()
		if i == 0 && g.r.Chance(25) && p[0] >= 'a' && p[0] <= 'z' {
			p = string(p[0]-'a'+'A') + p[1:]
		}
		if i > 0 {
			sb.WriteString(pick(g.r, []string{" ", ", ", ". ", "! ", " - ", "\n"}))
		}
		sb.WriteString(p)
	}
	switch g.r.Intn(12) {
	case 0:
		fmt.Fprintf(&sb, " %s", pick(g.r, names))
	case 1:
		fmt.Fprintf(&sb, " at %d:%02d", 1+g.r.Intn(12), 5*g.r.Intn(12))
	case 2:
		fmt.Fprintf(&sb, " in %d min", 1+g.r.Intn(30))
	case 3:
		fmt.Fprintf(&sb, " near %s", pick(g.r, places))
	case 4:
		fmt.Fprintf(&sb, " %s%s", pick(g.r, domains), base62(g.r, 8+g.r.Intn(6)))
	}
	if g.r.Chance(30) {
		sb.WriteString(" ")
		e := zipf(g.r, emoji)
		for range 1 + g.r.Intn(3) {
			// Repeated emoji ("😂😂😂") are the norm; otherwise draw a fresh one.
			if g.r.Chance(40) {
				e = zipf(g.r, emoji)
			}
			sb.WriteString(e)
		}
	}
	return sb.String()
}

func base62(r *Rand, n int) string {
	const alphabet = "0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ"
	b := make([]byte, n)
	for i := range b {
		b[i] = alphabet[r.Intn(len(alphabet))]
	}
	return string(b)
}

func (g *Generator) attachment() *wire.MediaAttachment {
	kind := wire.MediaAttachment_Kind(1 + g.r.Intn(8))
	mime := pick(g.r, mimes)
	a := &wire.MediaAttachment{
		MediaId:   g.ulid(),
		Kind:      kind,
		Mime:      mime,
		Size:      uint64(2_000 + g.r.Intn(4_000_000)),
		MediaKey:  g.r.Bytes(32),
		Sha256:    g.r.Bytes(32),
		ThumbHash: g.r.Bytes(25),
		ChunkSize: 65_536,
	}
	a.ChunkCount = uint32((a.Size + 65_535) / 65_536)
	switch kind {
	case wire.MediaAttachment_IMAGE, wire.MediaAttachment_STICKER, wire.MediaAttachment_GIF:
		a.Width, a.Height = pick(g.r, []uint32{1280, 1080, 1920, 720, 512}), pick(g.r, []uint32{960, 1440, 1080, 1280, 512})
		if g.r.Chance(50) {
			a.MicroPreview = &wire.MicroPreviewRef{MediaId: g.ulid(), Size: uint32(4_000 + g.r.Intn(4_192)), Width: 96, Height: 72, MediaKey: g.r.Bytes(32), Sha256: g.r.Bytes(32)}
		}
	case wire.MediaAttachment_VIDEO, wire.MediaAttachment_VIDEO_CIRCLE:
		a.Width, a.Height = 640, 360
		a.DurationMs = uint32(1_000 + g.r.Intn(120_000))
	case wire.MediaAttachment_VOICE_NOTE, wire.MediaAttachment_AUDIO:
		a.DurationMs = uint32(1_000 + g.r.Intn(90_000))
		a.Waveform = g.r.Bytes(64)
		a.ThumbHash = nil
	case wire.MediaAttachment_FILE:
		a.FileName = fmt.Sprintf("%s_%04d.%s", pick(g.r, fileNames), g.r.Intn(10_000), pick(g.r, []string{"pdf", "docx", "xlsx", "zip", "jpg"}))
		a.ThumbHash = nil
	}
	if g.r.Chance(30) {
		a.Caption = g.Text()
	}
	return a
}

// Content returns one plaintext Content of a randomly chosen kind.
func (g *Generator) Content() *wire.Content {
	g.tick()
	c := &wire.Content{}
	switch n := g.r.Intn(100); {
	case n < 55:
		c.Text = g.Text()
	case n < 65:
		c.Text = g.Text()
		c.Reply = &wire.Reply{MessageId: g.recentID(), Author: pick(g.r, g.users), Quote: g.Text()}
	case n < 73:
		c.Reaction = &wire.Reaction{TargetId: g.recentID(), Emoji: pick(g.r, emoji), Remove: g.r.Chance(5)}
	case n < 80:
		c.Attachments = []*wire.MediaAttachment{g.attachment()}
	case n < 83:
		c.Edit = &wire.Edit{TargetId: g.recentID(), Text: g.Text()}
		c.SentAt = g.clock
	case n < 85:
		c.Revoke = &wire.Revoke{TargetId: g.recentID()}
	case n < 87:
		p := &wire.Poll{PollId: g.ulid(), Question: pick(g.r, pollQuestions), MultipleChoice: g.r.Chance(40)}
		for range 2 + g.r.Intn(4) {
			p.Options = append(p.Options, pick(g.r, pollOptions))
		}
		c.Poll = p
	case n < 90:
		c.PollVote = &wire.PollVote{PollId: g.recentID(), OptionIndexes: []uint32{uint32(g.r.Intn(4))}}
	case n < 93:
		c.Checklist = &wire.ChecklistOp{
			ChecklistId: g.recentID(), Op: wire.ChecklistOp_Op(1 + g.r.Intn(6)), ItemId: uint32(g.r.Intn(20)),
			Text: pick(g.r, checklistItems), Lamport: uint64(g.r.Intn(500)),
		}
	case n < 95:
		c.Location = &wire.Location{
			LatE7: int32(g.r.Intn(1_800_000_000)) - 900_000_000, LonE7: int32(g.r.Intn(2_000_000_000)) - 1_000_000_000,
			AccuracyM: uint32(5 + g.r.Intn(60)), Name: pick(g.r, places), Live: g.r.Chance(30),
		}
	case n < 96:
		c.Contact = &wire.ContactCard{DisplayName: pick(g.r, names), PhoneNumbers: []string{fmt.Sprintf("+%d %03d %03d %04d", 1+g.r.Intn(98), g.r.Intn(1000), g.r.Intn(1000), g.r.Intn(10000))}}
	default:
		url := pick(g.r, domains) + base62(g.r, 11)
		c.Text = g.Text() + " " + url
		c.LinkPreview = &wire.LinkPreview{Url: url, Title: g.Text(), Description: g.Text(), ThumbHash: g.r.Bytes(25)}
	}
	if g.r.Chance(10) {
		c.Mentions = []*wire.Mention{{Start: 0, Length: uint32(3 + g.r.Intn(6)), UserId: pick(g.r, g.users)}}
	}
	if g.r.Chance(8) {
		c.ExpireTimerS = pick(g.r, []uint32{30, 300, 3_600, 86_400, 604_800})
	}
	if g.r.Chance(5) {
		c.ThreadRoot = g.recentID()
	}
	if g.r.Chance(2) {
		// Scheduled messages carry explicit times; ordinary ones rely on the ULID's timestamp.
		c.SentAt = g.clock
		c.ScheduledFor = g.clock + uint64(60_000*(1+g.r.Intn(1_440)))
	}
	if c.Reply == nil && c.Text != "" {
		g.messageID()
	}
	return c
}

// Burst returns n Content messages coalesced the way the 250ms outbox batcher ships them: each message
// length-delimited (varint length + serialized Content), concatenated.
func (g *Generator) Burst(n int) []byte {
	g.lang = g.pickLanguage()
	defer func() { g.lang = -1 }()
	var out []byte
	for range n {
		b := mustMarshal(g.Content())
		out = protowire.AppendVarint(out, uint64(len(b)))
		out = append(out, b...)
	}
	return out
}

func (g *Generator) callSignal() *wire.CallSignal {
	cs := &wire.CallSignal{CallId: g.ulid(), FromUser: pick(g.r, g.users), FromDevice: uint32(1 + g.r.Intn(5)), ToUser: pick(g.r, g.users)}
	switch g.r.Intn(6) {
	case 0, 1:
		var sb strings.Builder
		for _, l := range sdpLines {
			sb.WriteString(l)
			switch l {
			case "a=ice-ufrag:":
				sb.WriteString(base62(g.r, 4))
			case "a=ice-pwd:":
				sb.WriteString(base62(g.r, 24))
			case "a=fingerprint:sha-256 ":
				for i, b := range g.r.Bytes(32) {
					if i > 0 {
						sb.WriteByte(':')
					}
					fmt.Fprintf(&sb, "%02X", b)
				}
			case "a=ssrc:":
				fmt.Fprintf(&sb, "%d", g.r.Uint64()>>33)
			}
			sb.WriteString("\r\n")
		}
		if g.r.Chance(50) {
			cs.Payload = &wire.CallSignal_Offer{Offer: &wire.CallSignal_SdpOffer{Sdp: sb.String(), Video: g.r.Chance(40)}}
		} else {
			cs.Payload = &wire.CallSignal_Answer{Answer: &wire.CallSignal_SdpAnswer{Sdp: sb.String()}}
		}
	case 2, 3:
		ice := &wire.CallSignal_IceCandidates{}
		for range 1 + g.r.Intn(3) {
			t := pick(g.r, iceTemplates)
			ice.Candidates = append(ice.Candidates, &wire.CallSignal_IceCandidate{
				Candidate: fmt.Sprintf(t, g.r.Intn(4_000_000_000), g.r.Intn(255), g.r.Intn(255), 10_000+g.r.Intn(50_000)),
				SdpMid:    fmt.Sprint(g.r.Intn(2)), SdpMlineIndex: uint32(g.r.Intn(2)),
			})
		}
		cs.Payload = &wire.CallSignal_Ice{Ice: ice}
	case 4:
		cs.Payload = &wire.CallSignal_Hangup{Hangup: &wire.CallSignal_HangupDetail{Reason: wire.CallSignal_HangupDetail_Reason(1 + g.r.Intn(6))}}
	default:
		cs.Payload = &wire.CallSignal_TurnCredentials{TurnCredentials: &wire.TurnCredentials{
			Username: fmt.Sprintf("%d:%s", g.clock/1000+86_400, base62(g.r, 26)),
			Password: base62(g.r, 27) + "=",
			TtlS:     86_400,
			Uris:     []string{"turn:turn.aether.local:3478?transport=udp", "turn:turn.aether.local:3478?transport=tcp", "turns:turn.aether.local:443?transport=tcp"},
		}}
	}
	return cs
}

// ControlFrame returns one unencrypted ClientFrame or ServerFrame (control-plane traffic).
func (g *Generator) ControlFrame() []byte {
	seq := uint32(1 + g.r.Intn(5_000))
	g.tick()
	switch g.r.Intn(9) {
	case 0:
		n := 1 + g.r.Intn(20)
		ids := make([]byte, 0, 16*n)
		for range n {
			ids = append(ids, g.recentID()...)
		}
		return mustMarshal(&wire.ClientFrame{Seq: seq, Body: &wire.ClientFrame_Ack{Ack: &wire.AckBatch{Kind: wire.AckBatch_Kind(1 + g.r.Intn(4)), MessageIds: ids, ChatId: pick(g.r, g.users), Ts: g.clock}}})
	case 1:
		return mustMarshal(&wire.ClientFrame{Seq: seq, Body: &wire.ClientFrame_Presence{Presence: &wire.PresenceUpdate{State: wire.PresenceUpdate_State(1 + g.r.Intn(6)), ChatId: pick(g.r, g.users), LastSeen: g.clock}}})
	case 2:
		return mustMarshal(&wire.ClientFrame{Seq: seq, Body: &wire.ClientFrame_Sync{Sync: &wire.SyncCursor{AfterId: g.recentID(), StreamPos: fmt.Sprintf("%d-%d", g.clock, g.r.Intn(4)), Limit: 200}}})
	case 3, 4:
		return mustMarshal(&wire.ClientFrame{Seq: seq, Body: &wire.ClientFrame_Call{Call: g.callSignal()}})
	case 5:
		n := 1 + g.r.Intn(6)
		members := make([]byte, 0, 16*n)
		for range n {
			members = append(members, pick(g.r, g.users)...)
		}
		return mustMarshal(&wire.ServerFrame{Seq: seq, Body: &wire.ServerFrame_Group{Group: &wire.GroupEvent{GroupId: pick(g.r, g.users), Type: wire.GroupEvent_Type(1 + g.r.Intn(9)), Epoch: uint32(g.r.Intn(40)), Actor: pick(g.r, g.users), Members: members, Ts: g.clock}}})
	case 6:
		return mustMarshal(&wire.ServerFrame{Seq: seq, AckSeq: []uint32{seq - 1, seq}, Body: &wire.ServerFrame_Receipt{Receipt: &wire.ServerReceipt{MessageId: g.recentID(), ServerTs: g.clock, DeliveredDevices: uint32(g.r.Intn(3)), QueuedDevices: uint32(g.r.Intn(3))}}})
	case 7:
		return mustMarshal(&wire.ServerFrame{Seq: seq, Body: &wire.ServerFrame_Error{Error: &wire.ServerError{Code: wire.ServerError_Code(1 + g.r.Intn(8)), Message: pick(g.r, []string{"rate limited", "unknown recipient", "stale device list", "payload too large", "invalid frame", "unauthorized"}), RefSeq: seq}}})
	default:
		return mustMarshal(&wire.ClientFrame{Seq: seq, Body: &wire.ClientFrame_Ping{Ping: &wire.Ping{ClientTs: g.clock}}})
	}
}

func mustMarshal(m proto.Message) []byte {
	b, err := proto.MarshalOptions{Deterministic: true}.Marshal(m)
	if err != nil {
		panic(err)
	}
	return b
}

// Corpus returns the full deterministic training corpus for seed, as independent samples. The mix is weighted
// toward what the dictionary must compress best — short plaintext chat Content, alone and in bursts — with
// rich Content kinds, control frames and bare UTF-8 lines for coverage.
func Corpus(seed uint64, samples int) [][]byte {
	g := NewGenerator(seed)
	out := make([][]byte, 0, samples)
	for i := range samples {
		switch i % 10 {
		case 0, 1:
			out = append(out, mustMarshal(g.Content()))
		case 2, 3, 4:
			out = append(out, g.TextBurst(1+g.r.Intn(6)))
		case 5, 6, 7:
			out = append(out, g.Burst(2+g.r.Intn(6)))
		case 8:
			out = append(out, g.ControlFrame())
		default:
			out = append(out, []byte(g.Text()))
		}
	}
	return out
}

// TextBursts returns n text bursts of 4..8 messages each: the "short chat burst" benchmark.
func TextBursts(seed uint64, n int) [][]byte {
	g := NewGenerator(seed)
	out := make([][]byte, n)
	for i := range out {
		out[i] = g.TextBurst(4 + g.r.Intn(5))
	}
	return out
}

// TextBurst returns n plain text Content messages from one speaker, length-delimited like Burst. Ordinary
// messages carry no sent_at: their 16-byte ULID id (outside the ciphertext) already holds the send time.
func (g *Generator) TextBurst(n int) []byte {
	g.lang = g.pickLanguage()
	defer func() { g.lang = -1 }()
	var out []byte
	for range n {
		b := mustMarshal(&wire.Content{Text: g.Text()})
		out = protowire.AppendVarint(out, uint64(len(b)))
		out = append(out, b...)
	}
	return out
}
