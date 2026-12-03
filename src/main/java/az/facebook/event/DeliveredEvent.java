package az.facebook.event;

import java.util.List;
import java.util.UUID;

/**
 * A device's delivery cursor moved forward (only real moves: a duplicate ACK produces no event). The sender's
 * ✓✓ for that user is the largest delivered or read value seen for any of the user's devices.
 */
public record DeliveredEvent(UUID eventId, long conversationId, List<Long> memberIds, long userId, long deviceId,
                             long upToSequence) implements MessengerEvent {

    public static final String TYPE = "receipt.delivered";

    @Override
    public String type() {
        return TYPE;
    }
}
