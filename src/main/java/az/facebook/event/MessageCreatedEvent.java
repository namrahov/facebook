package az.facebook.event;

import az.facebook.dto.response.MessageResponse;

import java.util.List;
import java.util.UUID;

/** A message was stored (SENT). Goes to every member's devices, the sender's other devices included. */
public record MessageCreatedEvent(UUID eventId, long conversationId, List<Long> memberIds, MessageResponse message)
        implements MessengerEvent {

    public static final String TYPE = "message.created";

    @Override
    public String type() {
        return TYPE;
    }
}
