// Package media implements Phase 011: tus 1.0.0-compatible resumable uploads in 64 KiB chunks (each verified
// with SHA-256), ranged downloads, and HMAC-signed ephemeral download URLs. Chunk bytes live in a BlobStore
// (MinIO/S3 in deployment); chunk metadata lives in store.MediaStore. All media is end-to-end encrypted by
// clients before upload: the server only ever stores ciphertext.
package media

import (
	"bytes"
	"context"
	"errors"
	"fmt"
	"io"
	"sort"
	"strings"
	"sync"

	"github.com/minio/minio-go/v7"
	"github.com/minio/minio-go/v7/pkg/credentials"
)

// ErrBlobNotFound is returned by BlobStore.Get for a missing key.
var ErrBlobNotFound = errors.New("media: blob not found")

// BlobStore holds immutable chunk objects.
type BlobStore interface {
	Put(ctx context.Context, key string, data []byte) error
	Get(ctx context.Context, key string) ([]byte, error)
	Delete(ctx context.Context, keys []string) error
}

// MemoryBlobs is an in-process BlobStore.
type MemoryBlobs struct {
	mu   sync.RWMutex
	objs map[string][]byte
}

func NewMemoryBlobs() *MemoryBlobs { return &MemoryBlobs{objs: map[string][]byte{}} }

func (m *MemoryBlobs) Put(_ context.Context, key string, data []byte) error {
	m.mu.Lock()
	defer m.mu.Unlock()
	m.objs[key] = bytes.Clone(data)
	return nil
}

func (m *MemoryBlobs) Get(_ context.Context, key string) ([]byte, error) {
	m.mu.RLock()
	defer m.mu.RUnlock()
	b, ok := m.objs[key]
	if !ok {
		return nil, ErrBlobNotFound
	}
	return bytes.Clone(b), nil
}

func (m *MemoryBlobs) Delete(_ context.Context, keys []string) error {
	m.mu.Lock()
	defer m.mu.Unlock()
	for _, k := range keys {
		delete(m.objs, k)
	}
	return nil
}

// Len reports the number of stored objects.
func (m *MemoryBlobs) Len() int {
	m.mu.RLock()
	defer m.mu.RUnlock()
	return len(m.objs)
}

// MinIOBlobs stores chunks in an S3-compatible bucket.
type MinIOBlobs struct {
	client *minio.Client
	bucket string
}

// MinIOConfig selects the endpoint, credentials and bucket.
type MinIOConfig struct {
	Endpoint  string
	AccessKey string
	SecretKey string
	Bucket    string
	UseSSL    bool
}

// NewMinIOBlobs connects to MinIO/S3 and makes sure the bucket exists.
func NewMinIOBlobs(ctx context.Context, cfg MinIOConfig) (*MinIOBlobs, error) {
	client, err := minio.New(cfg.Endpoint, &minio.Options{
		Creds:  credentials.NewStaticV4(cfg.AccessKey, cfg.SecretKey, ""),
		Secure: cfg.UseSSL,
	})
	if err != nil {
		return nil, err
	}
	ok, err := client.BucketExists(ctx, cfg.Bucket)
	if err != nil {
		return nil, fmt.Errorf("media: bucket %q: %w", cfg.Bucket, err)
	}
	if !ok {
		if err := client.MakeBucket(ctx, cfg.Bucket, minio.MakeBucketOptions{}); err != nil {
			return nil, fmt.Errorf("media: create bucket %q: %w", cfg.Bucket, err)
		}
	}
	return &MinIOBlobs{client: client, bucket: cfg.Bucket}, nil
}

func (m *MinIOBlobs) Put(ctx context.Context, key string, data []byte) error {
	_, err := m.client.PutObject(ctx, m.bucket, key, bytes.NewReader(data), int64(len(data)),
		minio.PutObjectOptions{ContentType: "application/octet-stream"})
	return err
}

func (m *MinIOBlobs) Get(ctx context.Context, key string) ([]byte, error) {
	obj, err := m.client.GetObject(ctx, m.bucket, key, minio.GetObjectOptions{})
	if err != nil {
		return nil, err
	}
	defer obj.Close()
	b, err := io.ReadAll(io.LimitReader(obj, ChunkSize+1))
	if err != nil {
		if minio.ToErrorResponse(err).Code == "NoSuchKey" {
			return nil, ErrBlobNotFound
		}
		return nil, err
	}
	return b, nil
}

func (m *MinIOBlobs) Delete(ctx context.Context, keys []string) error {
	ch := make(chan minio.ObjectInfo, len(keys))
	for _, k := range keys {
		ch <- minio.ObjectInfo{Key: k}
	}
	close(ch)
	for e := range m.client.RemoveObjects(ctx, m.bucket, ch, minio.RemoveObjectsOptions{}) {
		if e.Err != nil {
			return e.Err
		}
	}
	return nil
}

// Ping checks the bucket is reachable (readiness).
func (m *MinIOBlobs) Ping(ctx context.Context) error {
	_, err := m.client.BucketExists(ctx, m.bucket)
	return err
}

// GetUpTo reads an object of at most max bytes (larger objects fail rather than truncate).
func (m *MemoryBlobs) GetUpTo(ctx context.Context, key string, max int64) ([]byte, error) {
	b, err := m.Get(ctx, key)
	if err != nil {
		return nil, err
	}
	if int64(len(b)) > max {
		return nil, fmt.Errorf("media: object %q exceeds %d bytes", key, max)
	}
	return b, nil
}

// Exists reports whether key is stored.
func (m *MemoryBlobs) Exists(_ context.Context, key string) (bool, error) {
	m.mu.RLock()
	defer m.mu.RUnlock()
	_, ok := m.objs[key]
	return ok, nil
}

// List returns up to limit keys starting with prefix, sorted.
func (m *MemoryBlobs) List(_ context.Context, prefix string, limit int) ([]string, error) {
	m.mu.RLock()
	defer m.mu.RUnlock()
	var out []string
	for k := range m.objs {
		if strings.HasPrefix(k, prefix) {
			out = append(out, k)
		}
	}
	sort.Strings(out)
	if len(out) > limit {
		out = out[:limit]
	}
	return out, nil
}

// GetUpTo reads an object of at most max bytes.
func (m *MinIOBlobs) GetUpTo(ctx context.Context, key string, max int64) ([]byte, error) {
	obj, err := m.client.GetObject(ctx, m.bucket, key, minio.GetObjectOptions{})
	if err != nil {
		return nil, err
	}
	defer obj.Close()
	b, err := io.ReadAll(io.LimitReader(obj, max+1))
	if err != nil {
		if minio.ToErrorResponse(err).Code == "NoSuchKey" {
			return nil, ErrBlobNotFound
		}
		return nil, err
	}
	if int64(len(b)) > max {
		return nil, fmt.Errorf("media: object %q exceeds %d bytes", key, max)
	}
	return b, nil
}

// Exists reports whether key is stored.
func (m *MinIOBlobs) Exists(ctx context.Context, key string) (bool, error) {
	_, err := m.client.StatObject(ctx, m.bucket, key, minio.StatObjectOptions{})
	if err == nil {
		return true, nil
	}
	if minio.ToErrorResponse(err).Code == "NoSuchKey" {
		return false, nil
	}
	return false, err
}

// List returns up to limit keys starting with prefix.
func (m *MinIOBlobs) List(ctx context.Context, prefix string, limit int) ([]string, error) {
	var out []string
	for obj := range m.client.ListObjects(ctx, m.bucket, minio.ListObjectsOptions{Prefix: prefix, Recursive: true}) {
		if obj.Err != nil {
			return nil, obj.Err
		}
		out = append(out, obj.Key)
		if len(out) >= limit {
			break
		}
	}
	return out, nil
}
