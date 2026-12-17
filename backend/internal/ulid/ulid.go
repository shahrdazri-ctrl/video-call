// Package ulid implements 128-bit ULIDs (48-bit ms timestamp + 80 random bits) with the 26-character Crockford
// base32 text form, matching :core:common's Kotlin Ulid byte-for-byte.
package ulid

import (
	"crypto/rand"
	"encoding/binary"
	"errors"
	"sync"
	"time"
)

// ID is a ULID in its 16-byte binary form (the wire and database representation).
type ID [16]byte

const alphabet = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"

var decodeTable = func() [256]byte {
	var t [256]byte
	for i := range t {
		t[i] = 0xFF
	}
	for i := range len(alphabet) {
		t[alphabet[i]] = byte(i)
		t[alphabet[i]|0x20] = byte(i) // lower case
	}
	return t
}()

// ErrInvalid is returned for malformed text or byte forms.
var ErrInvalid = errors.New("ulid: invalid")

// String returns the canonical 26-character form.
func (id ID) String() string {
	var out [26]byte
	// 130 output bits: two leading zero bits then the 128 id bits, 5 at a time.
	var buf uint64
	bits := 2
	o := 0
	for _, b := range id {
		buf = buf<<8 | uint64(b)
		bits += 8
		for bits >= 5 {
			bits -= 5
			out[o] = alphabet[(buf>>bits)&0x1F]
			o++
		}
	}
	return string(out[:])
}

// Bytes returns a copy of the 16 bytes.
func (id ID) Bytes() []byte { return append([]byte(nil), id[:]...) }

// Time returns the embedded millisecond timestamp.
func (id ID) Time() time.Time {
	ms := uint64(id[0])<<40 | uint64(id[1])<<32 | uint64(id[2])<<24 | uint64(id[3])<<16 | uint64(id[4])<<8 | uint64(id[5])
	return time.UnixMilli(int64(ms))
}

// IsZero reports whether id is all zeros.
func (id ID) IsZero() bool { return id == ID{} }

// Parse decodes the 26-character text form.
func Parse(s string) (ID, error) {
	var id ID
	if len(s) != 26 {
		return id, ErrInvalid
	}
	if v := decodeTable[s[0]]; v == 0xFF || v > 7 {
		return id, ErrInvalid
	}
	var buf uint64
	bits := 0
	o := 0
	for i := range 26 {
		v := decodeTable[s[i]]
		if v == 0xFF {
			return ID{}, ErrInvalid
		}
		if i == 0 {
			buf = uint64(v & 0x7)
			bits = 3
			continue
		}
		buf = buf<<5 | uint64(v)
		bits += 5
		if bits >= 8 {
			bits -= 8
			id[o] = byte(buf >> bits)
			o++
		}
	}
	return id, nil
}

// FromBytes validates and converts a 16-byte slice.
func FromBytes(b []byte) (ID, error) {
	var id ID
	if len(b) != 16 {
		return id, ErrInvalid
	}
	copy(id[:], b)
	return id, nil
}

// Generator produces strictly increasing ULIDs, even within one millisecond.
type Generator struct {
	mu   sync.Mutex
	now  func() time.Time
	last ID
}

// NewGenerator returns a generator using now (time.Now when nil).
func NewGenerator(now func() time.Time) *Generator {
	if now == nil {
		now = time.Now
	}
	return &Generator{now: now}
}

var defaultGen = NewGenerator(nil)

// New returns a fresh ULID from the process-wide generator.
func New() ID { return defaultGen.Next() }

// Next returns the next ULID.
func (g *Generator) Next() ID {
	g.mu.Lock()
	defer g.mu.Unlock()
	ms := uint64(g.now().UnixMilli())
	var id ID
	id[0], id[1], id[2], id[3], id[4], id[5] = byte(ms>>40), byte(ms>>32), byte(ms>>24), byte(ms>>16), byte(ms>>8), byte(ms)
	lastMs := binary.BigEndian.Uint64(append([]byte{0, 0}, g.last[:6]...))
	if !g.last.IsZero() && ms <= lastMs {
		// Same (or earlier) millisecond: increment the previous id's 80-bit randomness.
		id = g.last
		for i := 15; i >= 6; i-- {
			id[i]++
			if id[i] != 0 {
				break
			}
		}
	} else if _, err := rand.Read(id[6:]); err != nil {
		panic(err)
	}
	g.last = id
	return id
}
