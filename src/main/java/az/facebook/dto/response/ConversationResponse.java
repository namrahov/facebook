package az.facebook.dto.response;

import az.facebook.entity.ConversationEntity;
import az.facebook.entity.ConversationType;

import java.time.Instant;
import java.util.List;

/**
 * {@code lastSequence}: sequence of the newest message (0 = empty). A client holding messages 1..N knows it is
 * behind when N is smaller. {@code memberIds} is null in lists, filled when one conversation is fetched.
 */
public record ConversationResponse(String id, ConversationType type, String title, long lastSequence,
                                   String createdBy, Instant createdAt, List<String> memberIds) {

    public static ConversationResponse from(ConversationEntity c) {
        return from(c, null);
    }

    public static ConversationResponse from(ConversationEntity c, List<Long> memberIds) {
        return new ConversationResponse(String.valueOf(c.getId()), c.getType(), c.getTitle(), c.getLastSequence(),
                String.valueOf(c.getCreatedBy()), c.getCreatedAt(),
                memberIds == null ? null : memberIds.stream().map(String::valueOf).toList());
    }
}
