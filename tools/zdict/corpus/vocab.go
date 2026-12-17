package corpus

import "strings"

// Vocabulary returns the generator's phrases, emoji and metadata tokens joined by single spaces, ordered so the
// most frequent material comes last: zstd encodes small offsets (content near the end of the dictionary) most
// cheaply, and every list is ordered most-common-first, so each list is emitted in reverse.
func Vocabulary() []byte {
	lists := [][]string{
		sdpLines, mimes, fileNames, places, domains, pollQuestions, pollOptions, checklistItems, names,
		phrasesDE, phrasesFR, phrasesID, phrasesAR, phrasesHI, phrasesPT, phrasesES, emoji, phrasesEN,
	}
	var sb strings.Builder
	for _, list := range lists {
		for i := len(list) - 1; i >= 0; i-- {
			sb.WriteString(list[i])
			sb.WriteByte(' ')
		}
	}
	// The most common phrases once more, framed exactly as a one-phrase Content message (field 1 tag + length),
	// so a whole short message including its protobuf framing is a single match.
	for _, list := range [][]string{phrasesPT, phrasesES, phrasesEN} {
		for i := len(list) - 1; i >= 0; i-- {
			if len(list[i]) < 128 {
				sb.WriteByte(0x0a)
				sb.WriteByte(byte(len(list[i])))
				sb.WriteString(list[i])
			}
		}
	}
	return []byte(sb.String())
}
