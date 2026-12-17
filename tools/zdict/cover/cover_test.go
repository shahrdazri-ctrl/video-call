package cover

import (
	"bytes"
	"testing"
)

func TestSelectsSharedContent(t *testing.T) {
	var samples [][]byte
	for i := range 200 {
		s := []byte("prefix-unique-")
		s = append(s, byte('a'+i%26), byte('a'+(i/26)%26))
		s = append(s, []byte(" see you soon, running late!")...)
		samples = append(samples, s)
	}
	dict, err := Train(samples, Params{DictSize: 64, K: 32, D: 8})
	if err != nil {
		t.Fatal(err)
	}
	if !bytes.Contains(dict, []byte("see you soon")) {
		t.Fatalf("shared phrase missing from %q", dict)
	}
}

func TestDeterministic(t *testing.T) {
	var samples [][]byte
	for i := range 500 {
		samples = append(samples, []byte{byte(i), 'h', 'e', 'l', 'l', 'o', ' ', 'w', 'o', 'r', 'l', 'd', byte(i * 7), 'o', 'k', 'a', 'y', '!', '!'})
	}
	a, _ := Train(samples, Params{DictSize: 256, K: 16, D: 6})
	b, _ := Train(samples, Params{DictSize: 256, K: 16, D: 6})
	if !bytes.Equal(a, b) {
		t.Fatal("non-deterministic output")
	}
}

func TestRejectsBadParams(t *testing.T) {
	s := [][]byte{bytes.Repeat([]byte("x"), 100)}
	for _, p := range []Params{{DictSize: 64, K: 32, D: 5}, {DictSize: 16, K: 32, D: 8}, {DictSize: 64, K: 4, D: 8}} {
		if _, err := Train(s, p); err == nil {
			t.Fatalf("params %+v accepted", p)
		}
	}
}
