package az.facebook.repository;

import java.util.OptionalLong;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Hands out the next position in a conversation.
 * <ul>
 *   <li>The UPDATE row-locks the conversation until the caller's transaction ends, so concurrent senders to the
 *       same conversation queue up and each gets a different number.</li>
 *   <li>The increment is part of the caller's transaction: if the message insert fails and rolls back, the number
 *       is given back. That is why there are no gaps — unlike a PostgreSQL SEQUENCE, which never rolls back.</li>
 *   <li>Because the lock is held until commit, messages also become visible in sequence order: once 7 is
 *       committed, 6 already is.</li>
 * </ul>
 * Cost: one conversation accepts one message at a time (a few ms each). Fine for normal chats; a very hot group
 * would be the place to revisit this.
 */
@Repository
public class ConversationSequenceRepository {

    private final JdbcClient jdbc;

    public ConversationSequenceRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Must run inside the transaction that inserts the message. Empty if the conversation does not exist. */
    public OptionalLong next(long conversationId) {
        return jdbc.sql("""
                        UPDATE conversations SET last_sequence = last_sequence + 1
                        WHERE id = :id
                        RETURNING last_sequence
                        """)
                .param("id", conversationId)
                .query(Long.class)
                .optional()
                .map(OptionalLong::of)
                .orElse(OptionalLong.empty());
    }
}
