-- Relay gateway (Phase 010): server-assigned arrival order for mailbox draining and sync cursors.
ALTER TABLE mailbox_queues ADD COLUMN seq bigint GENERATED ALWAYS AS IDENTITY;
CREATE UNIQUE INDEX mailbox_queues_device_seq ON mailbox_queues (user_id, device_id, seq);
