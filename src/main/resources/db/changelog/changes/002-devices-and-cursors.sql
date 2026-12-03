--liquibase formatted sql

--changeset facebook:006-devices
-- A user's devices (iPhone, Desktop, iPad, ...). Delivery is tracked per device: each one syncs on its own.
CREATE TABLE devices (
    id BIGINT PRIMARY KEY,
    user_id BIGINT NOT NULL REFERENCES users(id),
    name VARCHAR(50) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT chk_devices_id CHECK (id > 0),
    CONSTRAINT chk_devices_name CHECK (length(btrim(name)) > 0)
);
CREATE INDEX idx_devices_user ON devices (user_id, id);
--rollback DROP TABLE devices;

--changeset facebook:007-device-delivery-cursors
-- DELIVERED as a cumulative cursor, like a TCP ACK: "this device has stored every message of the conversation
-- up to N". One row per device and conversation instead of one row per message and device.
-- user_id is redundant with devices.user_id but lets the foreign key to conversation_members guarantee that
-- only members have a cursor, and lets "how far has each member got" group without a join.
CREATE TABLE device_delivery_cursors (
    device_id BIGINT NOT NULL REFERENCES devices(id),
    conversation_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    last_delivered_sequence BIGINT NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (device_id, conversation_id),
    CONSTRAINT fk_device_delivery_cursors_member FOREIGN KEY (conversation_id, user_id)
        REFERENCES conversation_members (conversation_id, user_id),
    CONSTRAINT chk_device_delivery_cursors_sequence CHECK (last_delivered_sequence >= 0)
);
-- "how far has every member got" (receipts endpoint)
CREATE INDEX idx_device_delivery_cursors_conversation ON device_delivery_cursors (conversation_id, user_id);
--rollback DROP TABLE device_delivery_cursors;

--changeset facebook:008-conversation-read-state
-- READ is per user, not per device: read on the iPhone = read on the iPad.
-- Moves only forward (GREATEST): a late or repeated read event can never move it back.
CREATE TABLE conversation_read_state (
    user_id BIGINT NOT NULL,
    conversation_id BIGINT NOT NULL,
    last_read_sequence BIGINT NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (user_id, conversation_id),
    CONSTRAINT fk_conversation_read_state_member FOREIGN KEY (conversation_id, user_id)
        REFERENCES conversation_members (conversation_id, user_id),
    CONSTRAINT chk_conversation_read_state_sequence CHECK (last_read_sequence >= 0)
);
-- "every member's read cursor in this conversation" (receipts endpoint)
CREATE INDEX idx_conversation_read_state_conversation ON conversation_read_state (conversation_id, user_id);
--rollback DROP TABLE conversation_read_state;
