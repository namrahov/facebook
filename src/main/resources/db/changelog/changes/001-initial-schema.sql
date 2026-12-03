--liquibase formatted sql

--changeset facebook:001-snowflake-workers
-- Snowflake worker id leases (same mechanism as twitter). Each running instance holds exactly one row; a row is
-- free when expires_at has passed. last_timestamp: the highest id timestamp (ms) the last owner may have used;
-- a new owner waits until its clock is past it, so ids are never reused.
CREATE TABLE snowflake_workers (
    worker_id INTEGER PRIMARY KEY,
    owner VARCHAR(200),
    expires_at TIMESTAMPTZ NOT NULL DEFAULT 'epoch',
    last_timestamp BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT chk_snowflake_workers_id CHECK (worker_id BETWEEN 0 AND 1023)
);
INSERT INTO snowflake_workers (worker_id) SELECT generate_series(0, 1023);
--rollback DROP TABLE snowflake_workers;

--changeset facebook:002-users
CREATE TABLE users (
    id BIGINT PRIMARY KEY,
    username VARCHAR(50) NOT NULL,
    display_name VARCHAR(100) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT chk_users_id CHECK (id > 0),
    CONSTRAINT chk_users_username CHECK (username ~ '^[A-Za-z0-9_]{1,50}$'),
    CONSTRAINT chk_users_display_name CHECK (length(btrim(display_name)) > 0)
);
CREATE UNIQUE INDEX uq_users_username_lower ON users (lower(username));
--rollback DROP TABLE users;

--changeset facebook:003-conversations
-- last_sequence: the per-conversation counter. Every message takes last_sequence + 1 in the transaction that
-- inserts it, so positions inside one conversation are 1, 2, 3, ... with no gaps (a rollback gives the number back).
-- direct_key ("smallerUserId:largerUserId") makes the 1-to-1 conversation between two users unique.
CREATE TABLE conversations (
    id BIGINT PRIMARY KEY,
    type VARCHAR(10) NOT NULL,
    title VARCHAR(100),
    direct_key VARCHAR(41),
    last_sequence BIGINT NOT NULL DEFAULT 0,
    created_by BIGINT NOT NULL REFERENCES users(id),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT chk_conversations_id CHECK (id > 0),
    CONSTRAINT chk_conversations_type CHECK (type IN ('DIRECT', 'GROUP')),
    CONSTRAINT chk_conversations_last_sequence CHECK (last_sequence >= 0),
    CONSTRAINT chk_conversations_kind CHECK (
        (type = 'DIRECT' AND direct_key IS NOT NULL AND title IS NULL)
        OR (type = 'GROUP' AND direct_key IS NULL AND title IS NOT NULL AND length(btrim(title)) > 0)
    ),
    CONSTRAINT uq_conversations_direct_key UNIQUE (direct_key)
);
--rollback DROP TABLE conversations;

--changeset facebook:004-conversation-members
CREATE TABLE conversation_members (
    conversation_id BIGINT NOT NULL REFERENCES conversations(id),
    user_id BIGINT NOT NULL REFERENCES users(id),
    joined_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (conversation_id, user_id)
);
-- "my conversations" lookup; the primary key already serves "members of a conversation".
CREATE INDEX idx_conversation_members_user ON conversation_members (user_id, conversation_id);
--rollback DROP TABLE conversation_members;

--changeset facebook:005-messages
-- One row per logical message, stored once however many devices the members have.
-- id: Snowflake, the message's global identity. sequence: its position inside the conversation, the order
-- clients display and the value read/delivery cursors will point at.
-- uq_messages_conversation_sequence: no two messages share a position; also serves "messages after sequence N".
-- uq_messages_sender_client_id: a retried send with the same clientMessageId is recognised, not stored twice.
CREATE TABLE messages (
    id BIGINT PRIMARY KEY,
    conversation_id BIGINT NOT NULL REFERENCES conversations(id),
    sequence BIGINT NOT NULL,
    sender_id BIGINT NOT NULL REFERENCES users(id),
    client_message_id UUID NOT NULL,
    body TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT chk_messages_id CHECK (id > 0),
    CONSTRAINT chk_messages_sequence CHECK (sequence > 0),
    CONSTRAINT chk_messages_body CHECK (length(btrim(body)) > 0 AND length(body) <= 4000),
    CONSTRAINT uq_messages_conversation_sequence UNIQUE (conversation_id, sequence),
    CONSTRAINT uq_messages_sender_client_id UNIQUE (sender_id, client_message_id)
);
--rollback DROP TABLE messages;
