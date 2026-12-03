package az.facebook.repository;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Delivery cursors (per device) and read cursors (per user). Both only move forward:
 * <pre>
 *   ON CONFLICT ... DO UPDATE SET cursor = :new WHERE cursor &lt; :new
 * </pre>
 * is {@code cursor = GREATEST(cursor, :new)}, except that when nothing changes the row is not rewritten. So:
 * <ul>
 *   <li>110 then 105 (out of order): 105 is ignored, the cursor stays 110.</li>
 *   <li>110 twice (duplicate): the second is ignored.</li>
 *   <li>105 and 110 at the same time: the second waits for the first's row lock, re-checks the condition against
 *       the committed value, and the larger one wins whichever order they run in.</li>
 * </ul>
 * Each method returns whether the cursor moved: later steps (events, unread counts) must react only to a move,
 * never to an ignored duplicate.
 */
@Repository
public class CursorRepository {

    /** {@code value}: the cursor after the call; {@code advanced}: whether this call moved it. */
    public record CursorUpdate(long value, boolean advanced) {
    }

    /** {@code deliveredUpTo} counts the read cursor too: read on any device implies delivered. */
    public record MemberCursors(long userId, long deliveredUpTo, long readUpTo) {
    }

    /** A read cursor move, plus the unread count left after it. */
    public record ReadUpdate(long value, boolean advanced, long unreadCount) {
    }

    /** One user's position in one conversation. */
    public record ReadState(long lastReadSequence, long unreadCount) {
        public static final ReadState NONE = new ReadState(0, 0);
    }

    private final JdbcClient jdbc;

    public CursorRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public CursorUpdate advanceDelivered(long deviceId, long userId, long conversationId, long upToSequence) {
        OptionalLong moved = optional(jdbc.sql("""
                        INSERT INTO device_delivery_cursors (device_id, conversation_id, user_id, last_delivered_sequence)
                        VALUES (:d, :c, :u, :seq)
                        ON CONFLICT (device_id, conversation_id) DO UPDATE
                            SET last_delivered_sequence = EXCLUDED.last_delivered_sequence, updated_at = now()
                            WHERE device_delivery_cursors.last_delivered_sequence < EXCLUDED.last_delivered_sequence
                        RETURNING last_delivered_sequence
                        """)
                .param("d", deviceId)
                .param("c", conversationId)
                .param("u", userId)
                .param("seq", upToSequence)
                .query(Long.class)
                .optional());
        if (moved.isPresent()) {
            return new CursorUpdate(moved.getAsLong(), true);
        }
        long current = jdbc.sql("""
                        SELECT last_delivered_sequence FROM device_delivery_cursors
                        WHERE device_id = :d AND conversation_id = :c
                        """)
                .param("d", deviceId)
                .param("c", conversationId)
                .query(Long.class)
                .single();
        return new CursorUpdate(current, false);
    }

    /**
     * Moves the read cursor forward and, in the same statement, takes off the unread count exactly the messages
     * that became read: the other members' messages with sequence in (old cursor, upToSequence]. Messages after
     * upToSequence stay unread even if they arrived while this ran (PDF point 5):
     * <pre>
     *   unread 3 (109, 110, 111 — 111 committed a moment ago)   read up to 110   -&gt; 3 - 2 = 1 (111)
     * </pre>
     * Why this cannot miss or double-count:
     * <ul>
     *   <li>The caller has checked upToSequence &lt;= the committed last_sequence, so every message in the range is
     *       committed, and so is its +1 (same transaction as the message).</li>
     *   <li>A concurrent new message holds this row's lock; the upsert waits, then works on the row including its
     *       +1. That message is above upToSequence, so it is not in the range taken off.</li>
     *   <li>A concurrent read of the same user waits for the lock too, then re-checks the condition and uses the
     *       cursor the other one left as the lower bound: each message is taken off once.</li>
     *   <li>A duplicate or older read changes nothing (the WHERE), so it takes nothing off.</li>
     * </ul>
     * No row yet means no unread messages (see 003-unread-count.sql), hence 0 on insert.
     */
    public ReadUpdate advanceRead(long userId, long conversationId, long upToSequence) {
        Optional<ReadUpdate> moved = jdbc.sql("""
                        INSERT INTO conversation_read_state AS r (user_id, conversation_id, last_read_sequence)
                        VALUES (:u, :c, :seq)
                        ON CONFLICT (user_id, conversation_id) DO UPDATE
                            SET last_read_sequence = EXCLUDED.last_read_sequence,
                                unread_count = r.unread_count - (
                                    SELECT count(*) FROM messages m
                                    WHERE m.conversation_id = r.conversation_id
                                      AND m.sequence > r.last_read_sequence
                                      AND m.sequence <= EXCLUDED.last_read_sequence
                                      AND m.sender_id <> r.user_id),
                                updated_at = now()
                            WHERE r.last_read_sequence < EXCLUDED.last_read_sequence
                        RETURNING last_read_sequence, unread_count
                        """)
                .param("u", userId)
                .param("c", conversationId)
                .param("seq", upToSequence)
                .query((rs, i) -> new ReadUpdate(rs.getLong(1), true, rs.getLong(2)))
                .optional();
        if (moved.isPresent()) {
            return moved.get();
        }
        ReadState current = readState(userId, conversationId);
        return new ReadUpdate(current.lastReadSequence(), false, current.unreadCount());
    }

    /**
     * A new message is unread for every member except its sender. Runs in the message's transaction, which holds
     * the conversation's sequence lock: exactly one +1 per stored message, and none for a rolled-back duplicate.
     * Rows are locked in user_id order. Fan-out on write: a group of 250 means 249 row updates per message.
     */
    public void incrementUnread(long conversationId, long senderId) {
        jdbc.sql("""
                        INSERT INTO conversation_read_state AS r (user_id, conversation_id, last_read_sequence, unread_count)
                        SELECT cm.user_id, cm.conversation_id, 0, 1
                        FROM conversation_members cm
                        WHERE cm.conversation_id = :c AND cm.user_id <> :sender
                        ORDER BY cm.user_id
                        ON CONFLICT (user_id, conversation_id) DO UPDATE
                            SET unread_count = r.unread_count + 1
                        """)
                .param("c", conversationId)
                .param("sender", senderId)
                .update();
    }

    /** The caller's read cursor and unread count in one conversation; (0, 0) if there is no row. */
    public ReadState readState(long userId, long conversationId) {
        return jdbc.sql("""
                        SELECT last_read_sequence, unread_count FROM conversation_read_state
                        WHERE user_id = :u AND conversation_id = :c
                        """)
                .param("u", userId)
                .param("c", conversationId)
                .query((rs, i) -> new ReadState(rs.getLong(1), rs.getLong(2)))
                .optional()
                .orElse(ReadState.NONE);
    }

    /** Every conversation of the user that has a row, by conversation id: the badges of the conversation list. */
    public Map<Long, ReadState> readStates(long userId) {
        Map<Long, ReadState> states = new HashMap<>();
        jdbc.sql("""
                        SELECT conversation_id, last_read_sequence, unread_count FROM conversation_read_state
                        WHERE user_id = :u
                        """)
                .param("u", userId)
                .query(rs -> {
                    states.put(rs.getLong(1), new ReadState(rs.getLong(2), rs.getLong(3)));
                });
        return states;
    }

    /** Every member: furthest of their devices (raised to their read cursor), and their read cursor. */
    public List<MemberCursors> memberCursors(long conversationId) {
        return jdbc.sql("""
                        SELECT cm.user_id,
                               GREATEST(COALESCE(d.max_delivered, 0), COALESCE(r.last_read_sequence, 0)) AS delivered_up_to,
                               COALESCE(r.last_read_sequence, 0) AS read_up_to
                        FROM conversation_members cm
                        LEFT JOIN (SELECT user_id, max(last_delivered_sequence) AS max_delivered
                                   FROM device_delivery_cursors WHERE conversation_id = :c
                                   GROUP BY user_id) d ON d.user_id = cm.user_id
                        LEFT JOIN conversation_read_state r
                               ON r.conversation_id = cm.conversation_id AND r.user_id = cm.user_id
                        WHERE cm.conversation_id = :c
                        ORDER BY cm.user_id
                        """)
                .param("c", conversationId)
                .query((rs, i) -> new MemberCursors(rs.getLong("user_id"), rs.getLong("delivered_up_to"),
                        rs.getLong("read_up_to")))
                .list();
    }

    private static OptionalLong optional(Optional<Long> value) {
        return value.map(OptionalLong::of).orElse(OptionalLong.empty());
    }
}
