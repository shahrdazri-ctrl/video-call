package calls

import (
	"context"
	"encoding/hex"
	"errors"
	"strconv"
	"sync"
	"time"

	lkauth "github.com/livekit/protocol/auth"
	"github.com/livekit/protocol/livekit"
	"github.com/redis/go-redis/v9"

	"github.com/aether/backend/internal/auth"
	"github.com/aether/backend/internal/ulid"
)

// MaxParticipants caps a group call (enforced by the broker and in the room configuration sent to LiveKit).
const MaxParticipants = 64

var (
	ErrRoomNotFound      = errors.New("calls: no such room")
	ErrRoomFull          = errors.New("calls: room is full")
	ErrLiveKitDisabled   = errors.New("calls: LiveKit is not configured")
	ErrBadRoomID         = errors.New("calls: room id must be a ULID")
	errRegistryMalformed = errors.New("calls: unexpected registry reply")
)

// RoomRegistry tracks group-call rooms and their reserved participant slots.
type RoomRegistry interface {
	// Create registers a room until expires. Creating a room that already exists (and has not expired) keeps it and
	// its reserved slots, so members racing to start the same group call all end up in one room.
	Create(ctx context.Context, room string, expires time.Time) error
	// Join reserves (or refreshes) identity's slot until `until`, failing with ErrRoomFull once max other
	// identities hold unexpired slots. It returns the number of reserved slots.
	Join(ctx context.Context, room, identity string, now, until time.Time, max int) (int, error)
	// Leave releases identity's slot.
	Leave(ctx context.Context, room, identity string) error
}

// MemoryRooms is a single-replica RoomRegistry.
type MemoryRooms struct {
	mu    sync.Mutex
	rooms map[string]*memRoom
}

type memRoom struct {
	expires time.Time
	members map[string]time.Time
}

func NewMemoryRooms() *MemoryRooms { return &MemoryRooms{rooms: map[string]*memRoom{}} }

func (m *MemoryRooms) Create(_ context.Context, room string, expires time.Time) error {
	m.mu.Lock()
	defer m.mu.Unlock()
	if r, ok := m.rooms[room]; ok && time.Now().Before(r.expires) {
		return nil
	}
	m.rooms[room] = &memRoom{expires: expires, members: map[string]time.Time{}}
	return nil
}

func (m *MemoryRooms) Join(_ context.Context, room, identity string, now, until time.Time, max int) (int, error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	r, ok := m.rooms[room]
	if !ok || now.After(r.expires) {
		delete(m.rooms, room)
		return 0, ErrRoomNotFound
	}
	for id, exp := range r.members {
		if !exp.After(now) {
			delete(r.members, id)
		}
	}
	if _, held := r.members[identity]; !held && len(r.members) >= max {
		return len(r.members), ErrRoomFull
	}
	r.members[identity] = until
	return len(r.members), nil
}

func (m *MemoryRooms) Leave(_ context.Context, room, identity string) error {
	m.mu.Lock()
	defer m.mu.Unlock()
	if r, ok := m.rooms[room]; ok {
		delete(r.members, identity)
	}
	return nil
}

// RedisRooms shares room state across gateway replicas: a marker key per room plus a sorted set of
// identities scored by slot expiry, updated atomically by a Lua script.
type RedisRooms struct{ rdb *redis.Client }

func NewRedisRooms(rdb *redis.Client) *RedisRooms { return &RedisRooms{rdb: rdb} }

func roomKey(room string) string    { return "aether:room:" + room }
func membersKey(room string) string { return "aether:room:" + room + ":m" }

func (r *RedisRooms) Create(ctx context.Context, room string, expires time.Time) error {
	return r.rdb.SetNX(ctx, roomKey(room), "1", time.Until(expires)).Err()
}

// KEYS[1] room marker, KEYS[2] members; ARGV: identity, now (ms), until (ms), max.
var joinScript = redis.NewScript(`
if redis.call('EXISTS', KEYS[1]) == 0 then return -2 end
redis.call('ZREMRANGEBYSCORE', KEYS[2], '-inf', ARGV[2])
local held = redis.call('ZSCORE', KEYS[2], ARGV[1])
local n = redis.call('ZCARD', KEYS[2])
if not held and n >= tonumber(ARGV[4]) then return -1 end
redis.call('ZADD', KEYS[2], ARGV[3], ARGV[1])
redis.call('PEXPIRE', KEYS[2], math.max(redis.call('PTTL', KEYS[1]), 1))
return redis.call('ZCARD', KEYS[2])
`)

func (r *RedisRooms) Join(ctx context.Context, room, identity string, now, until time.Time, max int) (int, error) {
	n, err := joinScript.Run(ctx, r.rdb, []string{roomKey(room), membersKey(room)},
		identity, now.UnixMilli(), until.UnixMilli(), max).Int()
	if err != nil {
		return 0, err
	}
	switch {
	case n == -2:
		return 0, ErrRoomNotFound
	case n == -1:
		return max, ErrRoomFull
	case n < 0:
		return 0, errRegistryMalformed
	}
	return n, nil
}

func (r *RedisRooms) Leave(ctx context.Context, room, identity string) error {
	return r.rdb.ZRem(ctx, membersKey(room), identity).Err()
}

// Broker issues LiveKit access tokens for group-call rooms.
type Broker struct {
	Rooms     RoomRegistry
	URL       string
	APIKey    string
	APISecret string
	// TokenTTL bounds both the LiveKit token and the reserved slot.
	TokenTTL time.Duration
	RoomTTL  time.Duration
	Now      func() time.Time
}

func (b *Broker) Enabled() bool {
	return b != nil && b.APIKey != "" && b.APISecret != "" && b.URL != ""
}

func (b *Broker) now() time.Time {
	if b.Now != nil {
		return b.Now()
	}
	return time.Now()
}

// Identity is the LiveKit participant identity of a device: lowercase hex of the 16-byte user id, ':', device id.
// It equals the client's call participant id, which also names the participant's media sender key.
func Identity(p auth.Principal) string {
	return hex.EncodeToString(p.UserID[:]) + ":" + strconv.Itoa(int(p.DeviceID))
}

// RoomGrant is what a client needs to join a room.
type RoomGrant struct {
	Room            string `json:"room"`
	URL             string `json:"url"`
	Token           string `json:"token"`
	ExpiresAt       int64  `json:"expires_at"`
	Participants    int    `json:"participants"`
	MaxParticipants int    `json:"max_participants"`
}

// CreateRoom registers a room and joins it. With an empty requested id the room is a fresh, unguessable ULID shared
// inside E2E group messages; otherwise the client-chosen ULID (group calls derive it from the group secret so every
// member converges on the same room) is created if absent and joined.
func (b *Broker) CreateRoom(ctx context.Context, p auth.Principal, requested string) (RoomGrant, error) {
	if !b.Enabled() {
		return RoomGrant{}, ErrLiveKitDisabled
	}
	room := ulid.New().String()
	if requested != "" {
		id, err := ulid.Parse(requested)
		if err != nil {
			return RoomGrant{}, ErrBadRoomID
		}
		room = id.String()
	}
	if err := b.Rooms.Create(ctx, room, b.now().Add(b.RoomTTL)); err != nil {
		return RoomGrant{}, err
	}
	return b.Join(ctx, p, room)
}

// Join reserves a slot (≤ MaxParticipants distinct devices) and mints a token scoped to that room only.
func (b *Broker) Join(ctx context.Context, p auth.Principal, room string) (RoomGrant, error) {
	if !b.Enabled() {
		return RoomGrant{}, ErrLiveKitDisabled
	}
	if _, err := ulid.Parse(room); err != nil {
		return RoomGrant{}, ErrRoomNotFound
	}
	now := b.now()
	until := now.Add(b.TokenTTL)
	identity := Identity(p)
	n, err := b.Rooms.Join(ctx, room, identity, now, until, MaxParticipants)
	if err != nil {
		return RoomGrant{}, err
	}
	at := lkauth.NewAccessToken(b.APIKey, b.APISecret).
		SetIdentity(identity).
		SetValidFor(b.TokenTTL).
		SetVideoGrant(&lkauth.VideoGrant{RoomJoin: true, Room: room}).
		SetRoomConfig(&livekit.RoomConfiguration{Name: room, MaxParticipants: MaxParticipants, EmptyTimeout: 300, DepartureTimeout: 30})
	token, err := at.ToJWT()
	if err != nil {
		return RoomGrant{}, err
	}
	return RoomGrant{Room: room, URL: b.URL, Token: token, ExpiresAt: until.Unix(), Participants: n, MaxParticipants: MaxParticipants}, nil
}

// Leave frees the caller's slot.
func (b *Broker) Leave(ctx context.Context, p auth.Principal, room string) error {
	return b.Rooms.Leave(ctx, room, Identity(p))
}
