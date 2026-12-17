package auth

import (
	"bytes"
	"crypto"
	"crypto/ecdsa"
	"crypto/ed25519"
	"crypto/elliptic"
	"crypto/sha256"
	"crypto/subtle"
	"crypto/x509"
	"encoding/base64"
	"encoding/binary"
	"encoding/json"
	"errors"
	"fmt"
	"math/big"
	"slices"
)

// WebAuthn (passkey) verification for registration ("none"/self attestation, as used by consumer passkeys)
// and assertions. Supports ES256 (P-256) and EdDSA (Ed25519) credentials.

var (
	ErrWebAuthn = errors.New("webauthn: verification failed")
)

const (
	flagUserPresent  = 0x01
	flagUserVerified = 0x04
	flagAttested     = 0x40
)

// RelyingParty is the passkey relying party (rp.id) and the origins allowed to use it
// (https://… for web, android:apk-key-hash:… for the Android app).
type RelyingParty struct {
	ID      string
	Origins []string
}

type clientData struct {
	Type      string `json:"type"`
	Challenge string `json:"challenge"`
	Origin    string `json:"origin"`
}

func (rp RelyingParty) checkClientData(raw []byte, wantType string, challenge []byte) error {
	var cd clientData
	if err := json.Unmarshal(raw, &cd); err != nil {
		return fmt.Errorf("%w: client data: %v", ErrWebAuthn, err)
	}
	if cd.Type != wantType {
		return fmt.Errorf("%w: client data type %q", ErrWebAuthn, cd.Type)
	}
	got, err := base64.RawURLEncoding.DecodeString(cd.Challenge)
	if err != nil || subtle.ConstantTimeCompare(got, challenge) != 1 {
		return fmt.Errorf("%w: challenge mismatch", ErrWebAuthn)
	}
	if !slices.Contains(rp.Origins, cd.Origin) {
		return fmt.Errorf("%w: origin %q not allowed", ErrWebAuthn, cd.Origin)
	}
	return nil
}

type authData struct {
	rpIDHash  []byte
	flags     byte
	signCount uint32
	credID    []byte
	coseKey   map[any]any
}

func parseAuthData(b []byte, wantAttested bool) (authData, error) {
	var ad authData
	if len(b) < 37 {
		return ad, fmt.Errorf("%w: authenticator data too short", ErrWebAuthn)
	}
	ad.rpIDHash, ad.flags, ad.signCount = b[:32], b[32], binary.BigEndian.Uint32(b[33:37])
	rest := b[37:]
	if ad.flags&flagAttested != 0 {
		if len(rest) < 18 {
			return ad, fmt.Errorf("%w: attested credential data truncated", ErrWebAuthn)
		}
		n := int(binary.BigEndian.Uint16(rest[16:18]))
		rest = rest[18:]
		if n == 0 || n > 1023 || len(rest) < n {
			return ad, fmt.Errorf("%w: credential id", ErrWebAuthn)
		}
		ad.credID, rest = rest[:n], rest[n:]
		key, _, err := cborDecode(rest)
		if err != nil {
			return ad, fmt.Errorf("%w: credential public key: %v", ErrWebAuthn, err)
		}
		m, ok := key.(map[any]any)
		if !ok {
			return ad, fmt.Errorf("%w: credential public key is not a map", ErrWebAuthn)
		}
		ad.coseKey = m
	} else if wantAttested {
		return ad, fmt.Errorf("%w: no attested credential data", ErrWebAuthn)
	}
	return ad, nil
}

func (rp RelyingParty) checkAuthData(ad authData) error {
	want := sha256.Sum256([]byte(rp.ID))
	if subtle.ConstantTimeCompare(ad.rpIDHash, want[:]) != 1 {
		return fmt.Errorf("%w: rp id hash", ErrWebAuthn)
	}
	if ad.flags&flagUserPresent == 0 {
		return fmt.Errorf("%w: user not present", ErrWebAuthn)
	}
	if ad.flags&flagUserVerified == 0 {
		return fmt.Errorf("%w: user not verified", ErrWebAuthn)
	}
	return nil
}

// coseToPublicKey converts an ES256 or EdDSA COSE_Key.
func coseToPublicKey(m map[any]any) (crypto.PublicKey, error) {
	kty, _ := m[int64(1)].(int64)
	alg, _ := m[int64(3)].(int64)
	crv, _ := m[int64(-1)].(int64)
	x, _ := m[int64(-2)].([]byte)
	switch {
	case kty == 2 && alg == -7 && crv == 1:
		y, _ := m[int64(-3)].([]byte)
		if len(x) != 32 || len(y) != 32 {
			return nil, fmt.Errorf("%w: EC2 coordinates", ErrWebAuthn)
		}
		pub := &ecdsa.PublicKey{Curve: elliptic.P256(), X: new(big.Int).SetBytes(x), Y: new(big.Int).SetBytes(y)}
		if !pub.Curve.IsOnCurve(pub.X, pub.Y) { //nolint:staticcheck // validating untrusted coordinates
			return nil, fmt.Errorf("%w: point not on curve", ErrWebAuthn)
		}
		return pub, nil
	case kty == 1 && alg == -8 && crv == 6:
		if len(x) != ed25519.PublicKeySize {
			return nil, fmt.Errorf("%w: Ed25519 key size", ErrWebAuthn)
		}
		return ed25519.PublicKey(x), nil
	}
	return nil, fmt.Errorf("%w: unsupported COSE key (kty=%d alg=%d crv=%d)", ErrWebAuthn, kty, alg, crv)
}

// Credential is a verified passkey registration.
type Credential struct {
	ID        []byte
	PublicKey []byte // PKIX DER
	SignCount uint32
}

// VerifyRegistration checks a navigator.credentials.create() response for challenge.
func (rp RelyingParty) VerifyRegistration(challenge, clientDataJSON, attestationObject, credentialID []byte) (Credential, error) {
	if err := rp.checkClientData(clientDataJSON, "webauthn.create", challenge); err != nil {
		return Credential{}, err
	}
	obj, _, err := cborDecode(attestationObject)
	if err != nil {
		return Credential{}, fmt.Errorf("%w: attestation object: %v", ErrWebAuthn, err)
	}
	m, ok := obj.(map[any]any)
	if !ok {
		return Credential{}, fmt.Errorf("%w: attestation object is not a map", ErrWebAuthn)
	}
	raw, _ := m["authData"].([]byte)
	fmtName, _ := m["fmt"].(string)
	if fmtName != "none" && fmtName != "packed" && fmtName != "android-key" && fmtName != "android-safetynet" && fmtName != "apple" {
		return Credential{}, fmt.Errorf("%w: attestation format %q", ErrWebAuthn, fmtName)
	}
	ad, err := parseAuthData(raw, true)
	if err != nil {
		return Credential{}, err
	}
	if err := rp.checkAuthData(ad); err != nil {
		return Credential{}, err
	}
	if credentialID != nil && !bytes.Equal(credentialID, ad.credID) {
		return Credential{}, fmt.Errorf("%w: credential id mismatch", ErrWebAuthn)
	}
	pub, err := coseToPublicKey(ad.coseKey)
	if err != nil {
		return Credential{}, err
	}
	der, err := x509.MarshalPKIXPublicKey(pub)
	if err != nil {
		return Credential{}, err
	}
	return Credential{ID: append([]byte(nil), ad.credID...), PublicKey: der, SignCount: ad.signCount}, nil
}

// VerifyAssertion checks a navigator.credentials.get() response against a stored credential and returns the
// new signature counter.
func (rp RelyingParty) VerifyAssertion(challenge, clientDataJSON, authenticatorData, signature, publicKeyDER []byte, storedCount uint32) (uint32, error) {
	if err := rp.checkClientData(clientDataJSON, "webauthn.get", challenge); err != nil {
		return 0, err
	}
	ad, err := parseAuthData(authenticatorData, false)
	if err != nil {
		return 0, err
	}
	if err := rp.checkAuthData(ad); err != nil {
		return 0, err
	}
	cdHash := sha256.Sum256(clientDataJSON)
	signed := append(append([]byte(nil), authenticatorData...), cdHash[:]...)
	pub, err := x509.ParsePKIXPublicKey(publicKeyDER)
	if err != nil {
		return 0, err
	}
	switch k := pub.(type) {
	case *ecdsa.PublicKey:
		digest := sha256.Sum256(signed)
		if !ecdsa.VerifyASN1(k, digest[:], signature) {
			return 0, fmt.Errorf("%w: bad signature", ErrWebAuthn)
		}
	case ed25519.PublicKey:
		if !ed25519.Verify(k, signed, signature) {
			return 0, fmt.Errorf("%w: bad signature", ErrWebAuthn)
		}
	default:
		return 0, fmt.Errorf("%w: unsupported stored key", ErrWebAuthn)
	}
	// Counter regression signals a cloned authenticator (both zero = authenticator without counters).
	if (ad.signCount != 0 || storedCount != 0) && ad.signCount <= storedCount {
		return 0, fmt.Errorf("%w: signature counter did not increase", ErrWebAuthn)
	}
	return ad.signCount, nil
}
