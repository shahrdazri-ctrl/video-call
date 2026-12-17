package ulid

import (
	"bytes"
	"testing"
	"time"
)

func TestRoundTripAndKotlinVector(t *testing.T) {
	// Same vector as core/common UlidTest: all-0xFF..-style boundaries.
	id := ID{0x01, 0x8F, 0x3A, 0x6B, 0x2C, 0x00, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10}
	s := id.String()
	if len(s) != 26 {
		t.Fatal(s)
	}
	back, err := Parse(s)
	if err != nil || back != id {
		t.Fatalf("round trip %s -> %v %v", s, back, err)
	}
	if low, _ := Parse(stringsToLower(s)); low != id {
		t.Fatal("lower case not accepted")
	}
	max := ID{0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF}
	if max.String() != "7ZZZZZZZZZZZZZZZZZZZZZZZZZ" {
		t.Fatal(max.String())
	}
	if (ID{}).String() != "00000000000000000000000000" {
		t.Fatal("zero")
	}
}

func stringsToLower(s string) string { return string(bytes.ToLower([]byte(s))) }

func TestParseRejects(t *testing.T) {
	for _, s := range []string{"", "8ZZZZZZZZZZZZZZZZZZZZZZZZZ", "0000000000000000000000000U", "000000000000000000000000000"} {
		if _, err := Parse(s); err == nil {
			t.Errorf("%q accepted", s)
		}
	}
	if _, err := FromBytes(make([]byte, 15)); err == nil {
		t.Fatal("15 bytes accepted")
	}
}

func TestMonotonicWithinMillisecond(t *testing.T) {
	fixed := time.UnixMilli(1_765_000_000_000)
	g := NewGenerator(func() time.Time { return fixed })
	prev := g.Next()
	for range 10_000 {
		n := g.Next()
		if bytes.Compare(n[:], prev[:]) <= 0 || n.String() <= prev.String() {
			t.Fatal("not increasing")
		}
		prev = n
	}
	if !prev.Time().Equal(fixed) {
		t.Fatal("timestamp")
	}
}
