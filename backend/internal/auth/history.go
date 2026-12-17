package auth

import (
	"context"
	"fmt"
	"time"
)

// Phase 165 — relay for device-to-device history transfer when the two devices are not on the same network. Only
// devices of the same account can read or write a transfer; the chunks are opaque ciphertext.
const (
	historyTTL       = 24 * time.Hour
	historyIDBytes   = 16
	maxHistoryChunk  = 1 << 20
	maxHistoryChunks = 4096
)

func validHistory(transfer []byte, index int) error {
	if len(transfer) != historyIDBytes || index < -1 || index >= maxHistoryChunks {
		return fmt.Errorf("%w: history chunk address", ErrInvalid)
	}
	return nil
}

func (s *Service) PutHistoryChunk(ctx context.Context, p Principal, transfer []byte, index int, data []byte) error {
	if err := validHistory(transfer, index); err != nil {
		return err
	}
	if len(data) == 0 || len(data) > maxHistoryChunk {
		return fmt.Errorf("%w: history chunk size", ErrInvalid)
	}
	return s.cfg.Accounts.PutHistoryChunk(ctx, p.UserID, transfer, index, data, s.cfg.Now().Add(historyTTL))
}

func (s *Service) GetHistoryChunk(ctx context.Context, p Principal, transfer []byte, index int) ([]byte, error) {
	if err := validHistory(transfer, index); err != nil {
		return nil, err
	}
	return s.cfg.Accounts.GetHistoryChunk(ctx, p.UserID, transfer, index, s.cfg.Now())
}

func (s *Service) DeleteHistory(ctx context.Context, p Principal, transfer []byte) error {
	if err := validHistory(transfer, 0); err != nil {
		return err
	}
	return s.cfg.Accounts.DeleteHistory(ctx, p.UserID, transfer)
}
