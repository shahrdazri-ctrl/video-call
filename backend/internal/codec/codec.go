// Package codec implements Aether's payload compression framing (master spec §4.1), shared bit-for-bit with
// the Android client's ZstdDictionaryCompressor:
//
//	+--------+---------------------------------------------+
//	| header | body                                        |
//	+--------+---------------------------------------------+
//	header = (codec << 4) | dictionary version
//	  codec 0 (raw):       body is the payload itself; version nibble is 0
//	  codec 1 (zstd+dict): body is a magicless zstd frame without dictionary id or checksum, compressed with
//	                       the static dictionary named by the version nibble (1 = chat_v1.zdict)
//
// Payloads of at most MinCompressSize bytes, and payloads that do not shrink, are sent raw.
package codec

import (
	_ "embed"
	"encoding/binary"
	"errors"
	"fmt"

	"github.com/klauspost/compress/zstd"
)

const (
	// MinCompressSize: only payloads strictly larger than this are compressed.
	MinCompressSize = 48
	// CodecRaw and CodecZstdDict are the high-nibble codec flags.
	CodecRaw      = 0x0
	CodecZstdDict = 0x1
	// DictChatV1 is the version nibble of chat_v1.zdict.
	DictChatV1 = 1
	// DefaultMaxDecoded bounds decompressed size (zip-bomb guard); frames are far smaller in practice.
	DefaultMaxDecoded = 4 << 20

	zstdMagic = 0xFD2FB528
)

//go:embed chat_v1.zdict
var chatV1 []byte

// ChatV1Dictionary returns a copy of the embedded chat_v1 dictionary.
func ChatV1Dictionary() []byte { return append([]byte(nil), chatV1...) }

var (
	ErrEmpty           = errors.New("codec: empty frame")
	ErrUnknownCodec    = errors.New("codec: unknown codec flag")
	ErrUnknownDict     = errors.New("codec: unknown dictionary version")
	ErrMalformed       = errors.New("codec: malformed zstd frame")
	ErrTooLarge        = errors.New("codec: decoded payload exceeds limit")
	errNotSingleFormat = errors.New("codec: encoder produced an unexpected frame layout")
)

type dictionary struct {
	id  uint32
	enc *zstd.Encoder
	dec *zstd.Decoder
}

// Codec encodes and decodes framed payloads. It is safe for concurrent use.
type Codec struct {
	dicts      map[uint8]*dictionary
	current    uint8
	maxDecoded int
}

// New returns a codec using chat_v1 for compression and accepting every known dictionary version.
func New() (*Codec, error) { return NewWithLimit(DefaultMaxDecoded) }

// NewWithLimit is New with a custom decompressed-size limit.
func NewWithLimit(maxDecoded int) (*Codec, error) {
	c := &Codec{dicts: map[uint8]*dictionary{}, current: DictChatV1, maxDecoded: maxDecoded}
	if err := c.register(DictChatV1, chatV1); err != nil {
		return nil, err
	}
	return c, nil
}

func (c *Codec) register(version uint8, dict []byte) error {
	if version == 0 || version > 0xF {
		return fmt.Errorf("codec: dictionary version %d out of range", version)
	}
	if len(dict) < 8 {
		return ErrUnknownDict
	}
	// SpeedBetterCompression keeps encoding around 0.2ms per chat frame on the relay hot path; clients use
	// libzstd level 19, which squeezes a few more percent out of their (far fewer) frames.
	enc, err := zstd.NewWriter(nil,
		zstd.WithEncoderDict(dict),
		zstd.WithEncoderConcurrency(2),
		zstd.WithEncoderLevel(zstd.SpeedBetterCompression),
		zstd.WithEncoderCRC(false),
		zstd.WithSingleSegment(true),
		zstd.WithZeroFrames(false),
	)
	if err != nil {
		return err
	}
	dec, err := zstd.NewReader(nil,
		zstd.WithDecoderDicts(dict),
		zstd.WithDecoderMaxMemory(uint64(c.maxDecoded)),
		zstd.WithDecoderConcurrency(2),
	)
	if err != nil {
		return err
	}
	c.dicts[version] = &dictionary{id: binary.LittleEndian.Uint32(dict[4:8]), enc: enc, dec: dec}
	return nil
}

// Encode frames payload, compressing it with the current dictionary when that pays off.
func (c *Codec) Encode(payload []byte) []byte {
	if len(payload) > MinCompressSize {
		d := c.dicts[c.current]
		full := d.enc.EncodeAll(payload, make([]byte, 0, len(payload)))
		if body, err := stripFrame(full); err == nil && len(body) < len(payload) {
			out := make([]byte, 0, 1+len(body))
			out = append(out, CodecZstdDict<<4|c.current)
			return append(out, body...)
		}
	}
	out := make([]byte, 0, 1+len(payload))
	out = append(out, CodecRaw<<4)
	return append(out, payload...)
}

// Decode reverses Encode.
func (c *Codec) Decode(frame []byte) ([]byte, error) {
	if len(frame) == 0 {
		return nil, ErrEmpty
	}
	header := frame[0]
	switch header >> 4 {
	case CodecRaw:
		if header&0xF != 0 {
			return nil, ErrUnknownDict
		}
		if len(frame)-1 > c.maxDecoded {
			return nil, ErrTooLarge
		}
		return append([]byte(nil), frame[1:]...), nil
	case CodecZstdDict:
		d, ok := c.dicts[header&0xF]
		if !ok {
			return nil, ErrUnknownDict
		}
		full, err := restoreFrame(frame[1:], d.id)
		if err != nil {
			return nil, err
		}
		out, err := d.dec.DecodeAll(full, nil)
		if err != nil {
			if errors.Is(err, zstd.ErrDecoderSizeExceeded) || errors.Is(err, zstd.ErrWindowSizeExceeded) {
				return nil, ErrTooLarge
			}
			return nil, fmt.Errorf("%w: %v", ErrMalformed, err)
		}
		if len(out) > c.maxDecoded {
			return nil, ErrTooLarge
		}
		return out, nil
	default:
		return nil, ErrUnknownCodec
	}
}

// Frame header descriptor bits (RFC 8878 §3.1.1.1.1).
const (
	fhdDictIDMask    = 0x03
	fhdSingleSegment = 0x20
)

var dictIDSizes = [4]int{0, 1, 2, 4}

// stripFrame removes the 4-byte magic number and the dictionary id field from a standard zstd frame.
func stripFrame(full []byte) ([]byte, error) {
	if len(full) < 6 || binary.LittleEndian.Uint32(full) != zstdMagic {
		return nil, errNotSingleFormat
	}
	b := full[4:]
	fhd := b[0]
	pos := 1
	if fhd&fhdSingleSegment == 0 {
		pos++ // window descriptor
	}
	idLen := dictIDSizes[fhd&fhdDictIDMask]
	if len(b) < pos+idLen {
		return nil, errNotSingleFormat
	}
	out := make([]byte, 0, len(b)-idLen)
	out = append(out, fhd&^fhdDictIDMask)
	out = append(out, b[1:pos]...)
	return append(out, b[pos+idLen:]...), nil
}

// restoreFrame re-adds the magic number and the dictionary id so a stock zstd decoder accepts the frame.
func restoreFrame(body []byte, dictID uint32) ([]byte, error) {
	if len(body) < 1 {
		return nil, ErrMalformed
	}
	fhd := body[0]
	if fhd&fhdDictIDMask != 0 {
		return nil, ErrMalformed // Aether frames never carry a dictionary id.
	}
	pos := 1
	if fhd&fhdSingleSegment == 0 {
		pos++
	}
	if len(body) < pos {
		return nil, ErrMalformed
	}
	var id []byte
	switch {
	case dictID < 1<<8:
		fhd |= 1
		id = []byte{byte(dictID)}
	case dictID < 1<<16:
		fhd |= 2
		id = binary.LittleEndian.AppendUint16(nil, uint16(dictID))
	default:
		fhd |= 3
		id = binary.LittleEndian.AppendUint32(nil, dictID)
	}
	out := make([]byte, 0, 4+len(body)+len(id))
	out = binary.LittleEndian.AppendUint32(out, zstdMagic)
	out = append(out, fhd)
	out = append(out, body[1:pos]...)
	out = append(out, id...)
	return append(out, body[pos:]...), nil
}
