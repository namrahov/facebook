--liquibase formatted sql

--changeset facebook:009-unread-count
-- Materialized unread count (PDF point 4): the conversation list shows a badge for every conversation, and
-- counting messages for each of them on every list request would not scale. The row is the source of truth;
-- a cache (Redis) could sit in front of it later.
-- Kept exact by two writers only, both sequence-aware:
--   new message  -> +1 for every member except the sender, in the message's own transaction;
--   read up to N -> minus the other members' messages in (old cursor, N], never a blind "= 0".
-- The CHECK turns any counting bug into a failed write instead of a negative badge.
ALTER TABLE conversation_read_state ADD COLUMN unread_count BIGINT NOT NULL DEFAULT 0;
ALTER TABLE conversation_read_state
    ADD CONSTRAINT chk_conversation_read_state_unread CHECK (unread_count >= 0);
--rollback ALTER TABLE conversation_read_state DROP COLUMN unread_count;

--changeset facebook:010-unread-count-backfill
-- Messages written before this change: give every member who has messages from others a row, then count.
-- After this the invariant holds: no row means no unread messages.
INSERT INTO conversation_read_state (user_id, conversation_id, last_read_sequence)
SELECT cm.user_id, cm.conversation_id, 0
FROM conversation_members cm
WHERE EXISTS (SELECT 1 FROM messages m
              WHERE m.conversation_id = cm.conversation_id AND m.sender_id <> cm.user_id)
ON CONFLICT (user_id, conversation_id) DO NOTHING;
UPDATE conversation_read_state r
SET unread_count = (SELECT count(*) FROM messages m
                    WHERE m.conversation_id = r.conversation_id
                      AND m.sequence > r.last_read_sequence
                      AND m.sender_id <> r.user_id);
--rollback UPDATE conversation_read_state SET unread_count = 0;
