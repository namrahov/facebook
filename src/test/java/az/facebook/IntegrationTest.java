package az.facebook;

import az.facebook.service.ConversationService;
import az.facebook.service.DeviceService;
import az.facebook.service.MessageService;
import az.facebook.service.UserService;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Base for integration tests: the whole application against a real PostgreSQL and Kafka in Docker (schema from
 * Liquibase), started once and shared by all *IT classes. Tests do not clean up; each creates its own users and
 * conversations, so they never see each other's data.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
public abstract class IntegrationTest {

    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    @ServiceConnection
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:3.9.1");

    static {
        POSTGRES.start();
        KAFKA.start();
    }

    private static final AtomicInteger USER_COUNTER = new AtomicInteger();

    @Autowired
    protected UserService users;

    @Autowired
    protected ConversationService conversations;

    @Autowired
    protected DeviceService devices;

    @Autowired
    protected MessageService messages;

    @Autowired
    protected JdbcClient jdbc;

    protected long newUser() {
        String name = "u" + USER_COUNTER.incrementAndGet() + "_" + UUID.randomUUID().toString().substring(0, 8);
        return users.create(name, name).getId();
    }

    protected long newDirect(long a, long b) {
        return conversations.getOrCreateDirect(a, b).getId();
    }

    protected long newGroup(long creator, Long... members) {
        return conversations.createGroup(creator, "group", Set.of(members)).getId();
    }

    protected long newDevice(long userId, String name) {
        return devices.register(userId, name).getId();
    }

    protected long send(long senderId, long conversationId, String body) {
        return messages.send(senderId, conversationId, UUID.randomUUID(), body).message().getSequence();
    }

    protected long lastSequence(long conversationId) {
        return jdbc.sql("SELECT last_sequence FROM conversations WHERE id = :id")
                .param("id", conversationId)
                .query(Long.class)
                .single();
    }

    protected long messageCount(long conversationId) {
        return jdbc.sql("SELECT count(*) FROM messages WHERE conversation_id = :id")
                .param("id", conversationId)
                .query(Long.class)
                .single();
    }
}
