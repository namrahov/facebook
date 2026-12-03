package az.facebook.event;

import java.util.List;
import java.util.UUID;

/**
 * A user's read cursor moved forward. The other members get the blue ✓✓; the reader's own devices also get
 * {@code unreadCount}, so the badge clears everywhere when the conversation is read on one device.
 */
public record ReadEvent(UUID eventId, long conversationId, List<Long> memberIds, long userId, long upToSequence,
                        long unreadCount) implements MessengerEvent {

    public static final String TYPE = "receipt.read";

    @Override
    public String type() {
        return TYPE;
    }
}
