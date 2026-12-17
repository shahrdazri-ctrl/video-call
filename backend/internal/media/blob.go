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
