package az.facebook.repository;

import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * The outbox table: {@link #append} runs inside the business transaction; the rest is the publisher's work queue,
 * each method one auto-committed statement, so no lock or connection is held while the publisher waits for Kafka.
 */
@Repository
public class OutboxRepository {

    public record OutboxRow(long id, UUID eventId, long conversationId, String eventType, String payload) {
    }

    private final JdbcClient jdbc;

    public OutboxRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void append(UUID eventId, long conversationId, String eventType, String payloadJson) {
        jdbc.sql("""
                        INSERT INTO outbox (event_id, conversation_id, event_type, payload)
                        VALUES (:eventId, :conversationId, :eventType, CAST(:payload AS jsonb))
                        """)
                .param("eventId", eventId)
                .param("conversationId", conversationId)
                .param("eventType", eventType)
                .param("payload", payloadJson)
                .update();
    }

    /**
     * Takes up to {@code limit} of the oldest pending, unclaimed events for {@code claimSeconds}.
     * SKIP LOCKED: several app instances publish at the same time without waiting for each other.
     * A claim that is never completed (publisher crashed) expires and the rows are taken again.
     *
     * @return the claimed events in publish order (id)
     */
    public List<OutboxRow> claim(int limit, int claimSeconds) {
        return jdbc.sql("""
                        UPDATE outbox o
                        SET locked_until = now() + make_interval(secs => :claimSeconds)
                        WHERE o.id IN (
                            SELECT id FROM outbox
                            WHERE status = 'PENDING' AND (locked_until IS NULL OR locked_until < now())
                            ORDER BY id
                            LIMIT :limit
                            FOR UPDATE SKIP LOCKED)
                        RETURNING o.id, o.event_id, o.conversation_id, o.event_type, o.payload::text AS payload
                        """)
                .param("claimSeconds", claimSeconds)
                .param("limit", limit)
                .query((rs, i) -> new OutboxRow(rs.getLong("id"), rs.getObject("event_id", UUID.class),
                        rs.getLong("conversation_id"), rs.getString("event_type"), rs.getString("payload")))
                .list()
                .stream()
                // RETURNING has no guaranteed order.
                .sorted(Comparator.comparingLong(OutboxRow::id))
                .toList();
    }

    public void markPublished(Collection<Long> ids) {
        if (ids.isEmpty()) {
            return;
        }
        jdbc.sql("""
                        UPDATE outbox SET status = 'PUBLISHED', published_at = now(), locked_until = NULL
                        WHERE id IN (:ids)
                        """)
                .param("ids", ids)
                .update();
    }

    /** Gives failed events back to the queue at once, instead of waiting for the claim to expire. */
    public void release(Collection<Long> ids) {
        if (ids.isEmpty()) {
            return;
        }
        jdbc.sql("UPDATE outbox SET locked_until = NULL, attempts = attempts + 1 WHERE id IN (:ids)")
                .param("ids", ids)
                .update();
    }

    /** Deletes at most {@code limit} published events older than {@code retentionHours}; returns rows deleted. */
    public int deletePublishedOlderThan(int retentionHours, int limit) {
        return jdbc.sql("""
                        DELETE FROM outbox
                        WHERE id IN (
                            SELECT id FROM outbox
                            WHERE status = 'PUBLISHED' AND published_at < now() - make_interval(hours => :hours)
                            LIMIT :limit
                            FOR UPDATE SKIP LOCKED)
                        """)
                .param("hours", retentionHours)
                .param("limit", limit)
                .update();
    }
}
