package az.facebook.service;

import az.facebook.dto.response.MessageResponse;
import az.facebook.entity.MessageEntity;
import az.facebook.event.MessageCreatedEvent;
import az.facebook.repository.ConversationSequenceRepository;
import az.facebook.repository.MessageRepository;
import az.facebook.util.SnowflakeIdGenerator;

import java.util.List;
import java.util.UUID;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Limit;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/**
 * Accepting a message is one short transaction: take the conversation's next sequence, insert the message, update
 * the unread counts and write the message.created event to the outbox. Once it commits, the message is SENT
 * (durably stored), has its final position in the conversation, and is on its way to the members' devices.
 */
@Service
public class MessageService {

    public static final int MAX_BODY_LENGTH = 4000;
    public static final int MAX_PAGE_SIZE = 100;

    /** {@code duplicate}: this was a retry of an already stored message; nothing new was written. */
    public record SendResult(MessageEntity message, boolean duplicate) {
    }

    private final MessageRepository messages;
    private final ConversationSequenceRepository sequences;
    private final ConversationService conversations;
    private final ReceiptService receipts;
    private final OutboxService outbox;
    private final SnowflakeIdGenerator ids;
    private final TransactionTemplate tx;

    public MessageService(MessageRepository messages, ConversationSequenceRepository sequences,
                          ConversationService conversations, ReceiptService receipts, OutboxService outbox,
                          SnowflakeIdGenerator ids, TransactionTemplate tx) {
        this.messages = messages;
        this.sequences = sequences;
        this.conversations = conversations;
        this.receipts = receipts;
        this.outbox = outbox;
        this.ids = ids;
        this.tx = tx;
    }

    public SendResult send(long senderId, long conversationId, UUID clientMessageId, String body) {
        // Fast path for retries: the message was stored, but the client never got our response.
        // Checked before taking a sequence, so a retry never uses up a number.
        var existing = messages.findBySenderIdAndClientMessageId(senderId, clientMessageId);
        if (existing.isPresent()) {
            return asDuplicate(existing.get(), conversationId, body);
        }
        try {
            return new SendResult(tx.execute(status -> insert(senderId, conversationId, clientMessageId, body)), false);
        } catch (DataIntegrityViolationException e) {
            // Two attempts with the same clientMessageId ran at the same time and the other one committed first.
            // Our transaction rolled back, sequence increment included, so no gap was left behind.
            return messages.findBySenderIdAndClientMessageId(senderId, clientMessageId)
                    .map(original -> asDuplicate(original, conversationId, body))
                    .orElseThrow(() -> e);
        }
    }

    /**
     * Messages with sequence greater than {@code afterSequence}, oldest first. A client that has seen up to N asks
     * for "after N": the basis of the later reconnect sync. No holes can appear in the result (see
     * {@link ConversationSequenceRepository}), so a client can trust that 1..N it holds is complete.
     */
    public List<MessageEntity> after(long userId, long conversationId, long afterSequence, int limit) {
        conversations.requireMember(conversationId, userId);
        return messages.findByConversationIdAndSequenceGreaterThanOrderBySequenceAsc(
                conversationId, Math.max(0, afterSequence), Limit.of(Math.clamp(limit, 1, MAX_PAGE_SIZE)));
    }

    private MessageEntity insert(long senderId, long conversationId, UUID clientMessageId, String body) {
        conversations.requireMember(conversationId, senderId);
        long sequence = sequences.next(conversationId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Conversation not found"));
        MessageEntity saved = messages.saveAndFlush(
                new MessageEntity(ids.nextId(), conversationId, sequence, senderId, clientMessageId, body));
        receipts.onNewMessage(senderId, conversationId, sequence);
        // Same transaction: the event exists exactly when the message does. A retried or rolled-back duplicate
        // never gets this far, so it pushes nothing.
        outbox.append(new MessageCreatedEvent(UUID.randomUUID(), conversationId, conversations.memberIds(conversationId),
                MessageResponse.from(saved)));
        return saved;
    }

    /**
     * A retry must be the same message. Reusing a clientMessageId for other text or another conversation is a
     * client bug; silently returning the old message would hide it.
     */
    private static SendResult asDuplicate(MessageEntity original, long conversationId, String body) {
        if (original.getConversationId() != conversationId || !original.getBody().equals(body)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "clientMessageId was already used for a different message");
        }
        return new SendResult(original, true);
    }
}
