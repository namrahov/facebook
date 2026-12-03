package az.facebook.repository;

import java.util.List;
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

    public CursorUpdate advanceRead(long userId, long conversationId, long upToSequence) {
        OptionalLong moved = optional(jdbc.sql("""
                        INSERT INTO conversation_read_state (user_id, conversation_id, last_read_sequence)
                        VALUES (:u, :c, :seq)
                        ON CONFLICT (user_id, conversation_id) DO UPDATE
                            SET last_read_sequence = EXCLUDED.last_read_sequence, updated_at = now()
                            WHERE conversation_read_state.last_read_sequence < EXCLUDED.last_read_sequence
                        RETURNING last_read_sequence
                        """)
                .param("u", userId)
                .param("c", conversationId)
                .param("seq", upToSequence)
                .query(Long.class)
                .optional());
        if (moved.isPresent()) {
            return new CursorUpdate(moved.getAsLong(), true);
        }
        long current = jdbc.sql("""
                        SELECT last_read_sequence FROM conversation_read_state
                        WHERE user_id = :u AND conversation_id = :c
                        """)
                .param("u", userId)
                .param("c", conversationId)
                .query(Long.class)
                .single();
        return new CursorUpdate(current, false);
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

    private static OptionalLong optional(java.util.Optional<Long> value) {
        return value.map(OptionalLong::of).orElse(OptionalLong.empty());
    }
}
