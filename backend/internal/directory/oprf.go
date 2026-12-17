package directory

import (
	"crypto/ecdh"
	"crypto/elliptic"
	"crypto/hmac"
	"crypto/sha256"
	"encoding/binary"
	"errors"
	"math/big"
)

// Contact discovery (Phase 084) is an OPRF-based private set intersection over P-256:
//
//   - Every number maps to a curve point P = H2C(e164) (try-and-increment, below) and to a public 16-bit bucket.
//   - At registration the gateway, which sees the number transiently, stores only (bucket, tag) with
//     tag = SHA-256(TagDomain || x(k·P)) under the secret OPRF key k. A database leak without k cannot be
//     brute-forced over the phone-number space.
//   - A client blinds each contact, B = r·P, and sends (bucket, B). The gateway returns x(k·B) and every
//     (tag, user) in the requested buckets. The client unblinds x(r⁻¹·k·B) = x(k·P), derives the tag and
//     matches locally. The gateway never sees a contact's number or hash: only its 16-bit bucket.
//
// Only x-coordinates cross the wire; x(s·Q) = x(s·(−Q)), so either lift of an x-coordinate gives the same result.

const (
	h2cDomain    = "Aether_Discovery_H2C_v1"
	tagDomain    = "Aether_Discovery_Tag_v1"
	bucketDomain = "Aether_Discovery_Bucket_v1"
	keyDomain    = "Aether_Discovery_OPRF_Key_v1"
	// BucketBits sets the k-anonymity of a query: each contact reveals 16 bits of a hash of its number.
	BucketBits = 16
)

var ErrBadPoint = errors.New("directory: not a P-256 point")

// OPRFKey is the gateway's secret discovery key.
type OPRFKey struct{ priv *ecdh.PrivateKey }

// NewOPRFKey derives the key deterministically from secret (the phone pepper) so all replicas agree.
func NewOPRFKey(secret []byte) (OPRFKey, error) {
	for ctr := uint32(0); ctr < 256; ctr++ {
		m := hmac.New(sha256.New, secret)
		m.Write([]byte(keyDomain))
		_ = binary.Write(m, binary.BigEndian, ctr)
		if priv, err := ecdh.P256().NewPrivateKey(m.Sum(nil)); err == nil {
			return OPRFKey{priv: priv}, nil
		}
	}
	return OPRFKey{}, errors.New("directory: cannot derive OPRF key")
}

// Evaluate returns x(k·Q) for a client point Q (SEC1 compressed or uncompressed).
func (k OPRFKey) Evaluate(point []byte) ([]byte, error) {
	pub, err := parsePoint(point)
	if err != nil {
		return nil, err
	}
	x, err := k.priv.ECDH(pub)
	if err != nil {
		return nil, ErrBadPoint
	}
	return x, nil
}

// Entry is what the gateway stores for a registered number: its bucket and OPRF tag.
func (k OPRFKey) Entry(e164 string) (bucket int, tag []byte, err error) {
	x, err := k.Evaluate(HashToCurve(e164))
	if err != nil {
		return 0, nil, err
	}
	return Bucket(e164), Tag(x), nil
}

// Tag turns an OPRF output x-coordinate into the stored/compared tag.
func Tag(x []byte) []byte {
	h := sha256.New()
	h.Write([]byte(tagDomain))
	h.Write(x)
	return h.Sum(nil)
}

// Bucket is the public 16-bit bucket of a number.
func Bucket(e164 string) int {
	h := sha256.Sum256([]byte(bucketDomain + e164))
	return int(binary.BigEndian.Uint16(h[:2]))
}

// HashToCurve maps e164 to an uncompressed P-256 point: x = SHA-256(domain ‖ ctr ‖ e164) mod p for the first
// ctr in 0..255 where x³ − 3x + b is a square; y is the even root. Clients implement the same map.
func HashToCurve(e164 string) []byte {
	params := elliptic.P256().Params()
	p := params.P
	exp := new(big.Int).Add(p, big.NewInt(1))
	exp.Rsh(exp, 2) // p ≡ 3 (mod 4)
	for ctr := 0; ctr < 256; ctr++ {
		h := sha256.New()
		h.Write([]byte(h2cDomain))
		h.Write([]byte{byte(ctr)})
		h.Write([]byte(e164))
		x := new(big.Int).SetBytes(h.Sum(nil))
		x.Mod(x, p)
		rhs := curveRHS(x, params)
		y := new(big.Int).Exp(rhs, exp, p)
		if new(big.Int).Exp(y, big.NewInt(2), p).Cmp(rhs) != 0 {
			continue
		}
		if y.Bit(0) == 1 {
			y.Sub(p, y)
		}
		out := make([]byte, 65)
		out[0] = 4
		x.FillBytes(out[1:33])
		y.FillBytes(out[33:])
		return out
	}
	// Probability 2^-256; unreachable in practice.
	panic("directory: hash to curve exhausted")
}

func curveRHS(x *big.Int, params *elliptic.CurveParams) *big.Int {
	p := params.P
	rhs := new(big.Int).Exp(x, big.NewInt(3), p)
	rhs.Sub(rhs, new(big.Int).Mul(x, big.NewInt(3)))
	rhs.Add(rhs, params.B)
	return rhs.Mod(rhs, p)
}

// parsePoint accepts SEC1 compressed (33 bytes) or uncompressed (65 bytes) points and validates them.
func parsePoint(b []byte) (*ecdh.PublicKey, error) {
	switch {
	case len(b) == 65 && b[0] == 4:
		pub, err := ecdh.P256().NewPublicKey(b)
		if err != nil {
			return nil, ErrBadPoint
		}
		return pub, nil
	case len(b) == 33 && (b[0] == 2 || b[0] == 3):
		return liftX(b[1:], b[0] == 3)
	default:
		return nil, ErrBadPoint
	}
}

// liftX reconstructs the point with x-coordinate x and the requested y parity.
func liftX(xb []byte, odd bool) (*ecdh.PublicKey, error) {
	params := elliptic.P256().Params()
	p := params.P
	x := new(big.Int).SetBytes(xb)
	if x.Cmp(p) >= 0 {
		return nil, ErrBadPoint
	}
	rhs := curveRHS(x, params)
	exp := new(big.Int).Add(p, big.NewInt(1))
	exp.Rsh(exp, 2)
	y := new(big.Int).Exp(rhs, exp, p)
	if new(big.Int).Exp(y, big.NewInt(2), p).Cmp(rhs) != 0 {
		return nil, ErrBadPoint
	}
	if (y.Bit(0) == 1) != odd {
		y.Sub(p, y)
	}
	out := make([]byte, 65)
	out[0] = 4
	x.FillBytes(out[1:33])
	y.FillBytes(out[33:])
	pub, err := ecdh.P256().NewPublicKey(out)
	if err != nil {
		return nil, ErrBadPoint
	}
	return pub, nil
}
