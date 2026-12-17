package media

import (
	"bytes"
	"context"
	"crypto/sha256"
	"errors"
	"fmt"
	"io"

	"github.com/aether/backend/internal/store"
)

// objectReader is an io.ReadSeeker over a completed object's chunks, fetching (and re-verifying) one chunk
// at a time, so http.ServeContent can answer arbitrary Range requests without loading the whole object.
type objectReader struct {
	ctx    context.Context
	blobs  BlobStore
	chunks []store.MediaChunk
	size   int64
	off    int64
	cur    int // index of the cached chunk, -1 if none
	buf    []byte
}

func newObjectReader(ctx context.Context, blobs BlobStore, m store.MediaObject, chunks []store.MediaChunk) (*objectReader, error) {
	if len(chunks) != m.ChunkCount {
		return nil, fmt.Errorf("media: %d of %d chunks recorded", len(chunks), m.ChunkCount)
	}
	for i, c := range chunks {
		if c.Index != i {
			return nil, fmt.Errorf("media: chunk %d missing", i)
		}
	}
	return &objectReader{ctx: ctx, blobs: blobs, chunks: chunks, size: m.TotalSize, cur: -1}, nil
}

func (r *objectReader) Read(p []byte) (int, error) {
	if r.off >= r.size {
		return 0, io.EOF
	}
	idx := int(r.off / ChunkSize)
	if idx != r.cur {
		c := r.chunks[idx]
		b, err := r.blobs.Get(r.ctx, c.ObjectKey)
		if err != nil {
			return 0, err
		}
		if sum := sha256.Sum256(b); len(b) != c.Size || !bytes.Equal(sum[:], c.SHA256) {
			return 0, errors.New("media: stored chunk failed integrity check")
		}
		r.cur, r.buf = idx, b
	}
	n := copy(p, r.buf[r.off-int64(idx)*ChunkSize:])
	r.off += int64(n)
	return n, nil
}

func (r *objectReader) Seek(offset int64, whence int) (int64, error) {
	var abs int64
	switch whence {
	case io.SeekStart:
		abs = offset
	case io.SeekCurrent:
		abs = r.off + offset
	case io.SeekEnd:
		abs = r.size + offset
	default:
		return 0, errors.New("media: bad whence")
	}
	if abs < 0 {
		return 0, errors.New("media: negative position")
	}
	r.off = abs
	return abs, nil
}

// manifestDigest is SHA-256 over the concatenated chunk digests (the client-side chunk_manifest_sha256).
func manifestDigest(chunks []store.MediaChunk) []byte {
	h := sha256.New()
	for _, c := range chunks {
		h.Write(c.SHA256)
	}
	return h.Sum(nil)
}
