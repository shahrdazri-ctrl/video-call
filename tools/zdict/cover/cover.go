// Package cover implements a deterministic COVER dictionary-content selector (Liao, Petri, Moffat, Wirth:
// "Effective Construction of Relative Lempel-Ziv Dictionaries", the algorithm behind `zstd --train-cover`).
//
// The corpus is split into epochs; from each epoch the k-byte segment whose distinct d-mers have the highest
// total frequency (number of samples containing the d-mer) is selected, after which those d-mers' frequencies
// drop to zero so later segments cover new material. Segments are written from the end of the dictionary
// backwards, so the most valuable content sits closest to the data being compressed (smallest offsets).
//
// No map is ever iterated and every tie is broken by position, so the output depends only on the input bytes.
package cover

import (
	"encoding/binary"
	"errors"
)

// Params control the selection.
type Params struct {
	// DictSize is the size of the content to produce, in bytes.
	DictSize int
	// K is the segment size in bytes.
	K int
	// D is the d-mer length in bytes (6 or 8).
	D int
}

type dmerKey = uint64

func dmerAt(b []byte, i, d int) dmerKey {
	v := binary.LittleEndian.Uint64(b[i : i+8])
	if d < 8 {
		v &= (uint64(1) << (8 * d)) - 1
	}
	return v
}

// Train selects up to p.DictSize bytes of dictionary content from samples.
func Train(samples [][]byte, p Params) ([]byte, error) {
	if p.D != 6 && p.D != 8 {
		return nil, errors.New("cover: D must be 6 or 8")
	}
	if p.K < p.D || p.DictSize < p.K {
		return nil, errors.New("cover: need D <= K <= DictSize")
	}
	// Concatenate samples; record for every position whether a d-mer starting there stays inside its sample.
	var total int
	for _, s := range samples {
		total += len(s)
	}
	data := make([]byte, 0, total+8)
	valid := make([]bool, 0, total)
	for _, s := range samples {
		data = append(data, s...)
		for i := range s {
			valid = append(valid, i+p.D <= len(s))
		}
	}
	// Padding so 8-byte loads near the end are in bounds; masked off for D < 8 and never valid anyway.
	data = append(data, make([]byte, 8)...)
	if total < p.K {
		return nil, errors.New("cover: corpus smaller than one segment")
	}

	// freq[d-mer] = number of samples that contain it.
	freq := make(map[dmerKey]uint32, total/4)
	{
		pos := 0
		seen := make(map[dmerKey]struct{})
		for _, s := range samples {
			clear(seen)
			for i := 0; i+p.D <= len(s); i++ {
				k := dmerAt(data, pos+i, p.D)
				if _, ok := seen[k]; ok {
					continue
				}
				seen[k] = struct{}{}
				freq[k]++
			}
			pos += len(s)
		}
	}
	// d-mers seen in a single sample carry no shared structure; drop them up front.
	for i := 0; i < total; i++ {
		if valid[i] {
			if k := dmerAt(data, i, p.D); freq[k] < 2 {
				delete(freq, k)
			}
		}
	}

	epochs := max(p.DictSize/p.K, 1)
	epochSize := total / epochs
	if epochSize < p.K {
		epochs = max(total/p.K, 1)
		epochSize = total / epochs
	}

	dict := make([]byte, p.DictSize)
	tail := p.DictSize
	active := make(map[dmerKey]uint32)
	for tail > 0 {
		progress := false
		for e := 0; e < epochs && tail > 0; e++ {
			begin := e * epochSize
			end := begin + epochSize
			if e == epochs-1 {
				end = total
			}
			start, length, score := bestSegment(data, valid, freq, active, begin, end, p)
			if score == 0 {
				continue
			}
			progress = true
			// Zero out the chosen d-mers so other segments must cover new ground.
			for i := start; i+p.D <= start+length; i++ {
				if valid[i] {
					delete(freq, dmerAt(data, i, p.D))
				}
			}
			n := min(length, tail)
			tail -= n
			copy(dict[tail:], data[start+length-n:start+length])
		}
		if !progress {
			break
		}
	}
	return dict[tail:], nil
}

// bestSegment slides a k-byte window over [begin, end) and returns the highest-scoring segment, trimmed of
// leading/trailing d-mers that contribute nothing. Ties keep the earliest position.
func bestSegment(data []byte, valid []bool, freq, active map[dmerKey]uint32, begin, end int, p Params) (int, int, uint64) {
	clear(active)
	var score, bestScore uint64
	bestStart, bestEnd := begin, begin
	window := p.K - p.D + 1 // d-mers per segment
	activeStart := begin
	for i := begin; i < end; i++ {
		if valid[i] {
			k := dmerAt(data, i, p.D)
			if f, ok := freq[k]; ok {
				if active[k] == 0 {
					score += uint64(f)
				}
				active[k]++
			}
		}
		// Evict the d-mer that fell out of the window.
		if i-activeStart+1 > window {
			if valid[activeStart] {
				k := dmerAt(data, activeStart, p.D)
				if c, ok := active[k]; ok {
					if c == 1 {
						delete(active, k)
						score -= uint64(freq[k])
					} else {
						active[k] = c - 1
					}
				}
			}
			activeStart++
		}
		if score > bestScore {
			bestScore = score
			bestStart, bestEnd = activeStart, i
		}
	}
	if bestScore == 0 {
		return 0, 0, 0
	}
	// Trim to the first/last d-mer with a non-zero frequency.
	for bestStart < bestEnd {
		if valid[bestStart] {
			if _, ok := freq[dmerAt(data, bestStart, p.D)]; ok {
				break
			}
		}
		bestStart++
	}
	for bestEnd > bestStart {
		if valid[bestEnd] {
			if _, ok := freq[dmerAt(data, bestEnd, p.D)]; ok {
				break
			}
		}
		bestEnd--
	}
	return bestStart, bestEnd + p.D - bestStart, bestScore
}
