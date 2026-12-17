// Package httpx holds small HTTP helpers shared by the gateway's handlers.
package httpx

import (
	"encoding/base64"
	"encoding/json"
	"errors"
	"io"
	"net/http"
	"strings"

	"google.golang.org/protobuf/proto"
)

// Bytes is a []byte that marshals as standard base64 and unmarshals standard or URL-safe base64, padded or
// not (WebAuthn clients use unpadded base64url).
type Bytes []byte

func (b Bytes) MarshalJSON() ([]byte, error) {
	return json.Marshal(base64.StdEncoding.EncodeToString(b))
}

func (b *Bytes) UnmarshalJSON(data []byte) error {
	var s string
	if err := json.Unmarshal(data, &s); err != nil {
		return err
	}
	v, err := DecodeBase64(s)
	if err != nil {
		return err
	}
	*b = v
	return nil
}

// DecodeBase64 accepts std/url alphabets with or without padding.
func DecodeBase64(s string) ([]byte, error) {
	s = strings.TrimRight(s, "=")
	if strings.ContainsAny(s, "-_") {
		return base64.RawURLEncoding.DecodeString(s)
	}
	return base64.RawStdEncoding.DecodeString(s)
}

// Error is the JSON error body.
type Error struct {
	Code    string `json:"code"`
	Message string `json:"message"`
}

// WriteJSON writes v with status.
func WriteJSON(w http.ResponseWriter, status int, v any) {
	w.Header().Set("Content-Type", "application/json")
	w.Header().Set("Cache-Control", "no-store")
	w.WriteHeader(status)
	_ = json.NewEncoder(w).Encode(v)
}

// WriteError writes a JSON error.
func WriteError(w http.ResponseWriter, status int, code, msg string) {
	WriteJSON(w, status, Error{Code: code, Message: msg})
}

// MaxJSONBody bounds JSON request bodies.
const MaxJSONBody = 64 << 10

// DecodeJSON strictly decodes a bounded JSON body into v.
func DecodeJSON(w http.ResponseWriter, r *http.Request, v any) error {
	dec := json.NewDecoder(http.MaxBytesReader(w, r.Body, MaxJSONBody))
	dec.DisallowUnknownFields()
	if err := dec.Decode(v); err != nil {
		return err
	}
	if dec.More() {
		return errors.New("trailing data after JSON body")
	}
	return nil
}

// ProtobufContentType is used for protobuf request/response bodies.
const ProtobufContentType = "application/x-protobuf"

// ReadProto decodes a bounded protobuf body.
func ReadProto(w http.ResponseWriter, r *http.Request, limit int64, m proto.Message) error {
	body, err := io.ReadAll(http.MaxBytesReader(w, r.Body, limit))
	if err != nil {
		return err
	}
	return proto.Unmarshal(body, m)
}

// WriteProto writes a protobuf response.
func WriteProto(w http.ResponseWriter, status int, m proto.Message) {
	b, err := proto.Marshal(m)
	if err != nil {
		WriteError(w, http.StatusInternalServerError, "internal", "encode response")
		return
	}
	w.Header().Set("Content-Type", ProtobufContentType)
	w.Header().Set("Cache-Control", "no-store")
	w.WriteHeader(status)
	_, _ = w.Write(b)
}

// RejectDotSegments answers 400 for request paths with "." or ".." segments. Go's ServeMux would otherwise
// 308-redirect them to the cleaned path, and a client that follows the redirect re-sends its write to a
// different name than it asked for. An API never needs dot segments, so they are refused outright.
func RejectDotSegments(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if hasDotSegment(r.URL.Path) {
			WriteError(w, http.StatusBadRequest, "invalid_path", "path must not contain dot segments")
			return
		}
		next.ServeHTTP(w, r)
	})
}

func hasDotSegment(p string) bool {
	for _, seg := range strings.Split(p, "/") {
		if seg == "." || seg == ".." {
			return true
		}
	}
	return false
}
