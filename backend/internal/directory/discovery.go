package directory

import (
	"context"
	"encoding/base64"
	"net/http"
	"time"

	"github.com/aether/backend/internal/auth"
	"github.com/aether/backend/internal/httpx"
	"github.com/aether/backend/internal/store"
	"github.com/aether/backend/internal/ulid"
)

const (
	// MaxDiscoveryBatch bounds one request; clients split larger address books.
	MaxDiscoveryBatch = 500
	// defaultDiscoveryPerDay caps OPRF evaluations per account per day: each one lets a client test one number,
	// so the quota is the anti-enumeration bound.
	defaultDiscoveryPerDay = 5000
)

// Index implements auth.DiscoveryIndex on top of the directory store.
type Index struct {
	Key   OPRFKey
	Store store.DirectoryStore
}

var _ auth.DiscoveryIndex = Index{}

func (i Index) Entry(e164 string) (int, []byte, error) { return i.Key.Entry(e164) }

func (i Index) Publish(ctx context.Context, userID ulid.ID, bucket int, tag []byte) error {
	return i.Store.SetDiscovery(ctx, userID, bucket, tag)
}

type discoveryRequest struct {
	Items []struct {
		Bucket int    `json:"b"`
		Point  string `json:"p"`
	} `json:"items"`
}

type discoveryMatch struct {
	Bucket int    `json:"b"`
	Tag    string `json:"t"`
	UserID string `json:"u"`
}

type discoveryResponse struct {
	Evaluated []string         `json:"evaluated"`
	Entries   []discoveryMatch `json:"entries"`
}

// discover answers POST /v1/discovery: OPRF evaluations of the blinded points plus every entry of the requested
// buckets (the caller's own account excluded). Nothing about the request is stored.
func (s *Service) discover(w http.ResponseWriter, r *http.Request) {
	p, _ := auth.PrincipalFrom(r.Context())
	var req discoveryRequest
	if err := httpx.DecodeJSON(w, r, &req); err != nil {
		httpx.WriteError(w, http.StatusBadRequest, "invalid", err.Error())
		return
	}
	if len(req.Items) == 0 || len(req.Items) > MaxDiscoveryBatch {
		httpx.WriteError(w, http.StatusBadRequest, "invalid", "1-500 items per request")
		return
	}
	if !s.spend(p.UserID, len(req.Items)) {
		httpx.WriteError(w, http.StatusTooManyRequests, "rate_limited", "daily discovery quota exhausted")
		return
	}
	resp := discoveryResponse{Evaluated: make([]string, len(req.Items))}
	seen := map[int]bool{}
	var buckets []int
	for i, item := range req.Items {
		if item.Bucket < 0 || item.Bucket >= 1<<BucketBits {
			httpx.WriteError(w, http.StatusBadRequest, "invalid", "bucket out of range")
			return
		}
		point, err := base64.StdEncoding.DecodeString(item.Point)
		if err != nil {
			httpx.WriteError(w, http.StatusBadRequest, "invalid", "point encoding")
			return
		}
		x, err := s.OPRF.Evaluate(point)
		if err != nil {
			httpx.WriteError(w, http.StatusBadRequest, "invalid", "not a P-256 point")
			return
		}
		resp.Evaluated[i] = base64.StdEncoding.EncodeToString(x)
		if !seen[item.Bucket] {
			seen[item.Bucket] = true
			buckets = append(buckets, item.Bucket)
		}
	}
	entries, err := s.Store.DiscoveryEntries(r.Context(), buckets)
	if err != nil {
		httpx.WriteError(w, http.StatusInternalServerError, "internal", "internal error")
		return
	}
	resp.Entries = make([]discoveryMatch, 0, len(entries))
	for _, e := range entries {
		if e.UserID == p.UserID {
			continue
		}
		resp.Entries = append(resp.Entries, discoveryMatch{Bucket: e.Bucket, Tag: base64.StdEncoding.EncodeToString(e.Tag), UserID: e.UserID.String()})
	}
	httpx.WriteJSON(w, http.StatusOK, resp)
}

// spend charges n evaluations against the account's rolling-day quota.
func (s *Service) spend(id ulid.ID, n int) bool {
	now := s.now()
	limit := s.DiscoveryPerDay
	if limit <= 0 {
		limit = defaultDiscoveryPerDay
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.quota == nil {
		s.quota = map[ulid.ID]*window{}
	}
	q := s.quota[id]
	if q == nil || now.Sub(q.start) >= 24*time.Hour {
		q = &window{start: now}
		s.quota[id] = q
	}
	if q.count+n > limit {
		return false
	}
	q.count += n
	return true
}
