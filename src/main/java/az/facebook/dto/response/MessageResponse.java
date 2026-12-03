package az.facebook.dto.response;

import az.facebook.entity.MessageEntity;

import java.time.Instant;
import java.util.UUID;

/** Ids are strings (Snowflake); {@code sequence} stays a number — it is small and clients compare it. */
public record MessageResponse(String id, String conversationId, long sequence, String senderId,
                              UUID clientMessageId, String body, Instant createdAt) {

    public static MessageResponse from(MessageEntity m) {
        return new MessageResponse(String.valueOf(m.getId()), String.valueOf(m.getConversationId()), m.getSequence(),
                String.valueOf(m.getSenderId()), m.getClientMessageId(), m.getBody(), m.getCreatedAt());
    }
}
