package az.facebook.repository;

import az.facebook.entity.MessageEntity;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.data.domain.ScrollPosition;
import org.springframework.data.domain.Window;
import org.springframework.data.jpa.repository.JpaRepository;

public interface MessageRepository extends JpaRepository<MessageEntity, Long> {

    Optional<MessageEntity> findBySenderIdAndClientMessageId(long senderId, UUID clientMessageId);

    /** Served by uq_messages_conversation_sequence (conversation_id, sequence). */
    List<MessageEntity> findByConversationIdAndSequenceGreaterThanOrderBySequenceAsc(
            long conversationId, long afterSequence, Limit limit);

    /**
     * Cursor (keyset) pagination with Spring Data's Scroll API — what {@code Page findBy...(Pageable)} is for
     * offset pagination. Newest first. Spring Data builds the query from the position (SQL as logged by Hibernate):
     * <pre>
     *   first page  (ScrollPosition.keyset()):
     *     WHERE conversation_id = ?                         ORDER BY sequence DESC, id FETCH FIRST size+1 ROWS
     *   next pages  (position of the last row: sequence=S, id=I):
     *     WHERE conversation_id = ? AND (sequence &lt; S OR sequence = S AND id &gt; I)
     *                                                       ORDER BY sequence DESC, id FETCH FIRST size+1 ROWS
     * </pre>
     * It fetches one extra row to know whether a next page exists ({@code Window.hasNext()}), and adds the primary
     * key (ascending) to the sort so that the order is unique even when the sort key is not. Here sequence is
     * already unique per conversation, so the id part never decides anything; the (conversation_id, sequence)
     * unique index serves the query.
     */
    Window<MessageEntity> findByConversationIdOrderBySequenceDesc(long conversationId, ScrollPosition position,
                                                                  Limit limit);
}
