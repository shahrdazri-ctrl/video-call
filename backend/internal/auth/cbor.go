package auth

import (
	"encoding/binary"
	"errors"
	"math"
)

// A minimal, strict CBOR (RFC 8949) decoder covering what WebAuthn uses: definite-length integers, byte and
// text strings, arrays, maps, tags, simple values and floats. Indefinite lengths are rejected (WebAuthn
// requires CTAP2 canonical CBOR).

var errCBOR = errors.New("webauthn: malformed CBOR")

const maxCBORDepth = 16

// cborDecode decodes one item and returns it with the remaining input. Values: int64 (major 0/1, when they fit),
// uint64 (major 0 beyond int64), []byte, string, []any, map[any]any, bool, nil, float64.
func cborDecode(b []byte) (any, []byte, error) { return cborItem(b, 0) }

func cborHead(b []byte) (major byte, arg uint64, rest []byte, err error) {
	if len(b) == 0 {
		return 0, 0, nil, errCBOR
	}
	major, info := b[0]>>5, b[0]&0x1F
	b = b[1:]
	switch {
	case info < 24:
		return major, uint64(info), b, nil
	case info == 24:
		if len(b) < 1 {
			return 0, 0, nil, errCBOR
		}
		return major, uint64(b[0]), b[1:], nil
	case info == 25:
		if len(b) < 2 {
			return 0, 0, nil, errCBOR
		}
		return major, uint64(binary.BigEndian.Uint16(b)), b[2:], nil
	case info == 26:
		if len(b) < 4 {
			return 0, 0, nil, errCBOR
		}
		return major, uint64(binary.BigEndian.Uint32(b)), b[4:], nil
	case info == 27:
		if len(b) < 8 {
			return 0, 0, nil, errCBOR
		}
		return major, binary.BigEndian.Uint64(b), b[8:], nil
	default:
		return 0, 0, nil, errCBOR // reserved or indefinite length
	}
}

func cborItem(b []byte, depth int) (any, []byte, error) {
	if depth > maxCBORDepth {
		return nil, nil, errCBOR
	}
	first := byte(0)
	if len(b) > 0 {
		first = b[0]
	}
	major, arg, rest, err := cborHead(b)
	if err != nil {
		return nil, nil, err
	}
	switch major {
	case 0:
		if arg > math.MaxInt64 {
			return arg, rest, nil
		}
		return int64(arg), rest, nil
	case 1:
		if arg > math.MaxInt64 {
			return nil, nil, errCBOR
		}
		return -1 - int64(arg), rest, nil
	case 2, 3:
		if arg > uint64(len(rest)) {
			return nil, nil, errCBOR
		}
		data := rest[:arg]
		if major == 3 {
			return string(data), rest[arg:], nil
		}
		return append([]byte(nil), data...), rest[arg:], nil
	case 4:
		if arg > uint64(len(rest)) {
			return nil, nil, errCBOR
		}
		out := make([]any, 0, arg)
		for range arg {
			var v any
			if v, rest, err = cborItem(rest, depth+1); err != nil {
				return nil, nil, err
			}
			out = append(out, v)
		}
		return out, rest, nil
	case 5:
		if arg > uint64(len(rest)) {
			return nil, nil, errCBOR
		}
		out := make(map[any]any, arg)
		for range arg {
			var k, v any
			if k, rest, err = cborItem(rest, depth+1); err != nil {
				return nil, nil, err
			}
			switch k.(type) {
			case int64, string:
			default:
				return nil, nil, errCBOR // WebAuthn maps are keyed by integers or text
			}
			if v, rest, err = cborItem(rest, depth+1); err != nil {
				return nil, nil, err
			}
			if _, dup := out[k]; dup {
				return nil, nil, errCBOR
			}
			out[k] = v
		}
		return out, rest, nil
	case 6:
		return cborItem(rest, depth+1)
	default: // 7: simple values and floats
		switch first & 0x1F {
		case 20:
			return false, rest, nil
		case 21:
			return true, rest, nil
		case 22, 23:
			return nil, rest, nil
		case 25:
			return float64(halfToFloat(uint16(arg))), rest, nil
		case 26:
			return float64(math.Float32frombits(uint32(arg))), rest, nil
		case 27:
			return math.Float64frombits(arg), rest, nil
		}
		return nil, nil, errCBOR
	}
}

func halfToFloat(h uint16) float32 {
	sign := uint32(h>>15) << 31
	exp := uint32(h>>10) & 0x1F
	frac := uint32(h & 0x3FF)
	switch exp {
	case 0:
		f := float32(frac) / 1024 / 16384
		if sign != 0 {
			return -f
		}
		return f
	case 0x1F:
		return math.Float32frombits(sign | 0x7F800000 | frac<<13)
	}
	return math.Float32frombits(sign | (exp+112)<<23 | frac<<13)
}
