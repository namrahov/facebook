--liquibase formatted sql

--changeset facebook:011-outbox
-- Transactional outbox (PDF point 1): an event is written in the same transaction as the change it describes
-- (a stored message, a moved cursor). Both commit or neither does, so Kafka never hears of a message that rolled
-- back, and never misses one that committed. OutboxPublisher moves committed rows to Kafka afterwards.
--
-- id: publish order. Assigned at INSERT, which for a message happens after the conversation's sequence lock is
-- taken, so within one conversation ids follow sequence order. created_at cannot be used: it is the transaction's
-- start time, and a sender that waited for the lock started earlier than the one it waited for.
-- event_id: the event's identity, sent along so consumers can drop duplicates (delivery is at-least-once).
-- conversation_id: the Kafka key, so one conversation's events stay in one partition, in order.
CREATE TABLE outbox (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    event_id UUID NOT NULL,
    conversation_id BIGINT NOT NULL,
    event_type VARCHAR(50) NOT NULL,
    payload JSONB NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    attempts INTEGER NOT NULL DEFAULT 0,
    locked_until TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    published_at TIMESTAMPTZ,
    CONSTRAINT uq_outbox_event_id UNIQUE (event_id),
    CONSTRAINT chk_outbox_event_type CHECK (length(btrim(event_type)) > 0),
    CONSTRAINT chk_outbox_status CHECK (status IN ('PENDING', 'PUBLISHED')),
    CONSTRAINT chk_outbox_attempts CHECK (attempts >= 0),
    CONSTRAINT chk_outbox_published_at CHECK (
        (status = 'PENDING' AND published_at IS NULL)
        OR (status = 'PUBLISHED' AND published_at IS NOT NULL)
    )
);
-- The publisher's queue: only pending rows, oldest first. Stays small however big the table gets.
CREATE INDEX idx_outbox_pending ON outbox (id) WHERE status = 'PENDING';
-- Cleanup of old published rows.
CREATE INDEX idx_outbox_published ON outbox (published_at) WHERE status = 'PUBLISHED';
--rollback DROP TABLE outbox;
