package az.facebook.repository;

import az.facebook.entity.MessageEntity;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;

public interface MessageRepository extends JpaRepository<MessageEntity, Long> {

    Optional<MessageEntity> findBySenderIdAndClientMessageId(long senderId, UUID clientMessageId);

    /** Served by uq_messages_conversation_sequence (conversation_id, sequence). */
    List<MessageEntity> findByConversationIdAndSequenceGreaterThanOrderBySequenceAsc(
            long conversationId, long afterSequence, Limit limit);
}
