package az.facebook.service;

import static org.assertj.core.api.Assertions.assertThat;

import az.facebook.IntegrationTest;
import az.facebook.event.DeliveredEvent;
import az.facebook.event.MessageCreatedEvent;
import az.facebook.event.ReadEvent;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.json.JsonMapper;

/** The transactional outbox: exactly one event per real change, none for duplicates or rollbacks. */
class OutboxIT extends IntegrationTest {

    @Autowired
    private ReceiptService receipts;

    @Autowired
    private JsonMapper json;

    @Test
    void storedMessageWritesOneMessageCreatedEvent() {
        long ali = newUser();
        long vuqar = newUser();
        long chat = newDirect(ali, vuqar);

        send(ali, chat, "salam");

        List<Map<String, Object>> events = events(chat);
        assertThat(events).hasSize(1);
        assertThat(events.getFirst().get("event_type")).isEqualTo(MessageCreatedEvent.TYPE);
        MessageCreatedEvent event = json.readValue((String) events.getFirst().get("payload"), MessageCreatedEvent.class);
        assertThat(event.conversationId()).isEqualTo(chat);
        assertThat(event.memberIds()).containsExactlyInAnyOrder(ali, vuqar);
        assertThat(event.message().sequence()).isEqualTo(1);
        assertThat(event.message().body()).isEqualTo("salam");
    }

    @Test
    void retriedMessageWritesNoSecondEvent() {
        long ali = newUser();
        long vuqar = newUser();
        long chat = newDirect(ali, vuqar);
        UUID clientMessageId = UUID.randomUUID();

        messages.send(ali, chat, clientMessageId, "salam");
        messages.send(ali, chat, clientMessageId, "salam");

        assertThat(events(chat)).hasSize(1);
    }

    @Test
    void concurrentDuplicatesWriteOneEvent() throws Exception {
        long ali = newUser();
        long vuqar = newUser();
        long chat = newDirect(ali, vuqar);
        UUID clientMessageId = UUID.randomUUID();

        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(8)) {
            for (int i = 0; i < 8; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return messages.send(ali, chat, clientMessageId, "salam");
                }));
            }
            start.countDown();
            for (Future<?> f : futures) {
                f.get(30, TimeUnit.SECONDS);
            }
        }

        // The losers rolled back: their events with them.
        assertThat(events(chat)).hasSize(1);
    }

    @Test
    void receiptsWriteEventsOnlyForRealMoves() {
        long ali = newUser();
        long vuqar = newUser();
        long chat = newDirect(ali, vuqar);
        long phone = newDevice(vuqar, "iPhone");
        send(ali, chat, "1");
        send(ali, chat, "2");

        receipts.markDelivered(vuqar, phone, chat, 2);
        receipts.markDelivered(vuqar, phone, chat, 2); // duplicate
        receipts.markDelivered(vuqar, phone, chat, 1); // older
        receipts.markRead(vuqar, phone, chat, 2);
        receipts.markRead(vuqar, phone, chat, 2); // duplicate

        assertThat(events(chat)).extracting(e -> e.get("event_type")).containsExactly(
                MessageCreatedEvent.TYPE, MessageCreatedEvent.TYPE, DeliveredEvent.TYPE, ReadEvent.TYPE);
        ReadEvent read = json.readValue((String) events(chat).getLast().get("payload"), ReadEvent.class);
        assertThat(read.userId()).isEqualTo(vuqar);
        assertThat(read.upToSequence()).isEqualTo(2);
        assertThat(read.unreadCount()).isZero();
    }

    @Test
    void publisherMovesEveryEventToKafka() throws InterruptedException {
        long ali = newUser();
        long vuqar = newUser();
        long chat = newDirect(ali, vuqar);
        for (int i = 0; i < 5; i++) {
            send(ali, chat, "m" + i);
        }

        Instant deadline = Instant.now().plus(Duration.ofSeconds(15));
        while (pending(chat) > 0 && Instant.now().isBefore(deadline)) {
            Thread.sleep(50);
        }
        assertThat(pending(chat)).isZero();
    }

    private List<Map<String, Object>> events(long conversationId) {
        return jdbc.sql("SELECT event_type, payload::text AS payload FROM outbox WHERE conversation_id = :c ORDER BY id")
                .param("c", conversationId)
                .query()
                .listOfRows();
    }

    private long pending(long conversationId) {
        return jdbc.sql("SELECT count(*) FROM outbox WHERE conversation_id = :c AND status = 'PENDING'")
                .param("c", conversationId)
                .query(Long.class)
                .single();
    }
}
