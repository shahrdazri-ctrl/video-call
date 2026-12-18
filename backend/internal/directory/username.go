// Package directory serves the public account directory: optional @usernames (Phase 083) and privacy-preserving
// contact discovery (Phase 084).
package directory

import (
	"errors"
	"strings"
	"unicode/utf8"
)

// ErrBadUsername is returned for handles outside the allowed format.
var ErrBadUsername = errors.New("directory: invalid username")

const (
	minUsername = 3
	maxUsername = 32
)

// reserved handles cannot be claimed: they could impersonate the service or staff.
var reserved = map[string]bool{
	"اتر": true, "مدیر": true, "پشتیبانی": true, "رسمی": true, "امنیت": true, "سیستم": true,
	"aether": true, "admin": true, "administrator": true, "support": true, "help": true, "security": true,
	"official": true, "staff": true, "system": true, "root": true, "moderator": true, "team": true,
}

const persianLetters = "آابپتثجچحخدذرزژسشصضطظعغفقکگلمنوهیئؤأ"

func canonicalLetter(r rune) rune {
	switch {
	case r == 'ي':
		return 'ی'
	case r == 'ك':
		return 'ک'
	case r >= '۰' && r <= '۹':
		return '0' + r - '۰'
	case r >= '٠' && r <= '٩':
		return '0' + r - '٠'
	}
	return r
}

// NormalizeUsername lower-cases a handle (an optional leading '@' is dropped) and validates it: 3–32 characters of
// a single alphabet (Persian or Latin), 0–9 and '_', starting with a letter, no double or trailing underscore, not reserved.
func NormalizeUsername(raw string) (string, error) {
	name := strings.ToLower(strings.TrimPrefix(strings.TrimSpace(raw), "@"))
	name = strings.Map(canonicalLetter, name)
	n := utf8.RuneCountInString(name)
	if n < minUsername || n > maxUsername {
		return "", ErrBadUsername
	}
	first, _ := utf8.DecodeRuneInString(name)
	persian := strings.ContainsRune(persianLetters, first)
	for i, r := range name {
		switch {
		case !persian && r >= 'a' && r <= 'z':
		case persian && strings.ContainsRune(persianLetters, r):
		case i > 0 && (r >= '0' && r <= '9' || r == '_'):
		default:
			return "", ErrBadUsername
		}
	}
	if strings.Contains(name, "__") || strings.HasSuffix(name, "_") || reserved[name] {
		return "", ErrBadUsername
	}
	return name, nil
}
