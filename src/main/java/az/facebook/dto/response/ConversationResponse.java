package az.facebook.dto.response;

import az.facebook.entity.ConversationEntity;
import az.facebook.entity.ConversationType;
import az.facebook.repository.CursorRepository.ReadState;

import java.time.Instant;
import java.util.List;

/**
 * {@code lastSequence}: sequence of the newest message (0 = empty). A client holding messages 1..N knows it is
 * behind when N is smaller. {@code lastReadSequence} and {@code unreadCount} are the caller's own: how far they have
 * read and the badge to show. {@code memberIds} is null in lists, filled when one conversation is fetched.
 */
public record ConversationResponse(String id, ConversationType type, String title, long lastSequence,
                                   long lastReadSequence, long unreadCount, String createdBy, Instant createdAt,
                                   List<String> memberIds) {

    public static ConversationResponse from(ConversationEntity c, ReadState read) {
        return from(c, read, null);
    }

    public static ConversationResponse from(ConversationEntity c, ReadState read, List<Long> memberIds) {
        return new ConversationResponse(String.valueOf(c.getId()), c.getType(), c.getTitle(), c.getLastSequence(),
                read.lastReadSequence(), read.unreadCount(), String.valueOf(c.getCreatedBy()), c.getCreatedAt(),
                memberIds == null ? null : memberIds.stream().map(String::valueOf).toList());
    }
}
