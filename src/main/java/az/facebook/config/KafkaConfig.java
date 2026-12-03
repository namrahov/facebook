package az.facebook.config;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

@Configuration
public class KafkaConfig {

    /**
     * Every conversation event (messages, delivered, read) in one topic, keyed by conversation id: Kafka keeps order
     * only within a partition, so one conversation's events reach a gateway in the order they were published.
     */
    public static final String MESSENGER_EVENTS_TOPIC = "messenger-events";

    /** Kafka header carrying the event type, so the consumer knows which record to parse. */
    public static final String EVENT_TYPE_HEADER = "event-type";

    /** Created on startup by KafkaAdmin if missing. */
    @Bean
    public NewTopic messengerEventsTopic() {
        return TopicBuilder.name(MESSENGER_EVENTS_TOPIC).partitions(3).replicas(1).build();
    }
}
