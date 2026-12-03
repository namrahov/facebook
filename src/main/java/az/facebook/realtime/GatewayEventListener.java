package az.facebook.realtime;

import az.facebook.config.KafkaConfig;
import az.facebook.event.DeliveredEvent;
import az.facebook.event.MessageCreatedEvent;
import az.facebook.event.MessengerEvent;
import az.facebook.event.ReadEvent;
import az.facebook.realtime.Frames.Delivered;
import az.facebook.realtime.Frames.Message;
import az.facebook.realtime.Frames.Read;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Turns Kafka events into socket frames for the members connected to this instance.
 * <p>
 * Every instance reads every event: the group id is unique per instance, so each one is its own consumer group and
 * gets the whole topic. Simple, and fine while there are a few gateways; with hundreds, each would read mostly
 * events for users it does not hold. The next step then is a presence registry (Redis: user → gateway) and routing
 * each event only to the gateways that hold its recipients.
 * <p>
 * {@code auto.offset.reset=latest}: a gateway that starts (or restarts) does not replay old events; its clients
 * sync over REST when they connect. Pushing is best effort, the database is the truth.
 * <p>
 * Idempotent by construction, so at-least-once delivery is harmless: a repeated message frame has the same message
 * id and sequence (the client keeps one), a repeated receipt frame carries the same cursor (the client keeps the
 * larger). No processed-events table is needed for a push that changes nothing on the server.
 */
@Component
public class GatewayEventListener {

    private static final Logger log = LoggerFactory.getLogger(GatewayEventListener.class);
    /** Listener container id, so tests can wait for its partitions to be assigned. */
    public static final String LISTENER_ID = "gateway";

    private final SessionRegistry sessions;
    private final JsonMapper json;

    public GatewayEventListener(SessionRegistry sessions, JsonMapper json) {
        this.sessions = sessions;
        this.json = json;
    }

    @KafkaListener(id = LISTENER_ID, topics = KafkaConfig.MESSENGER_EVENTS_TOPIC,
            groupId = "#{'gateway-' + T(java.util.UUID).randomUUID()}",
            properties = "auto.offset.reset=latest")
    public void on(ConsumerRecord<String, String> record,
                   @Header(KafkaConfig.EVENT_TYPE_HEADER) String eventType) {
        MessengerEvent event;
        try {
            event = json.readValue(record.value(), MessengerEvent.classOf(eventType));
        } catch (RuntimeException e) {
            // Retrying cannot fix an unparseable event, and dropping a push loses nothing (clients sync).
            log.warn("Skipping unreadable {} event at offset {}: {}", eventType, record.offset(), e.getMessage());
            return;
        }
        switch (event) {
            case MessageCreatedEvent e -> {
                String frame = json.writeValueAsString(new Message(e.conversationId(), e.message()));
                e.memberIds().forEach(member -> sessions.sendToUser(member, frame));
            }
            case DeliveredEvent e -> {
                String frame = json.writeValueAsString(
                        new Delivered(e.conversationId(), e.userId(), e.deviceId(), e.upToSequence()));
                e.memberIds().forEach(member -> sessions.sendToUser(member, frame));
            }
            case ReadEvent e -> {
                String forOthers = json.writeValueAsString(
                        new Read(e.conversationId(), e.userId(), e.upToSequence(), null));
                String forReader = json.writeValueAsString(
                        new Read(e.conversationId(), e.userId(), e.upToSequence(), e.unreadCount()));
                e.memberIds().forEach(member ->
                        sessions.sendToUser(member, member == e.userId() ? forReader : forOthers));
            }
        }
    }
}
