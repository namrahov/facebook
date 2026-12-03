package az.facebook.event;

import java.util.List;
import java.util.UUID;

/**
 * What happened in a conversation, as it travels outbox → Kafka → every gateway. Carries the member ids, so a
 * gateway can find the recipients' sockets without asking the database (members do not change after creation).
 * {@code eventId} identifies the event across redeliveries: delivery is at-least-once.
 */
public sealed interface MessengerEvent permits MessageCreatedEvent, DeliveredEvent, ReadEvent {

    UUID eventId();

    long conversationId();

    List<Long> memberIds();

    /** Stored in outbox.event_type and sent as a Kafka header, so a consumer knows what to parse. */
    String type();

    static Class<? extends MessengerEvent> classOf(String type) {
        return switch (type) {
            case MessageCreatedEvent.TYPE -> MessageCreatedEvent.class;
            case DeliveredEvent.TYPE -> DeliveredEvent.class;
            case ReadEvent.TYPE -> ReadEvent.class;
            default -> throw new IllegalArgumentException("Unknown event type " + type);
        };
    }
}
