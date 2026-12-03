package az.facebook.worker;

import az.facebook.config.KafkaConfig;
import az.facebook.repository.OutboxRepository;
import az.facebook.repository.OutboxRepository.OutboxRow;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.apache.kafka.clients.producer.ProducerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Moves committed outbox rows to Kafka in three short steps, so no DB lock or connection is held while waiting for
 * Kafka: claim a batch (one UPDATE), send it and wait for the acks (no transaction open), then mark the acked rows
 * PUBLISHED and give the failed ones back.
 * <p>
 * At-least-once: a crash between sending and marking sends the batch again after the claim expires. That is safe,
 * because what consumers do with an event is idempotent (see GatewayEventListener).
 * <p>
 * While Kafka is down, sending messages keeps working: events wait in the outbox and go out when it is back.
 */
@Component
public class OutboxPublisher {

    private static final Logger log = LoggerFactory.getLogger(OutboxPublisher.class);
    private static final int BATCH_SIZE = 200;
    /** Must comfortably exceed the time to send a batch, or another instance could claim it again meanwhile. */
    private static final int CLAIM_SECONDS = 30;
    private static final long SEND_TIMEOUT_SECONDS = 10;

    private final OutboxRepository outbox;
    private final KafkaTemplate<String, String> kafka;

    public OutboxPublisher(OutboxRepository outbox, KafkaTemplate<String, String> kafka) {
        this.outbox = outbox;
        this.kafka = kafka;
    }

    @Scheduled(fixedDelayString = "${facebook.outbox.poll-interval-ms:100}")
    public void publishPending() {
        List<OutboxRow> batch = outbox.claim(BATCH_SIZE, CLAIM_SECONDS);
        if (batch.isEmpty()) {
            return;
        }

        // Send everything first, then wait: one network wait per batch instead of one per event.
        // The idempotent producer keeps the order of these sends within a partition (= a conversation).
        List<CompletableFuture<SendResult<String, String>>> acks = new ArrayList<>(batch.size());
        for (OutboxRow row : batch) {
            CompletableFuture<SendResult<String, String>> ack = send(row);
            acks.add(ack);
            if (ack.isCompletedExceptionally()) {
                // The broker is unreachable: do not block max.block.ms for every remaining event.
                while (acks.size() < batch.size()) {
                    acks.add(CompletableFuture.failedFuture(new IllegalStateException("Kafka unavailable")));
                }
                break;
            }
        }

        List<Long> published = new ArrayList<>();
        List<Long> failed = new ArrayList<>();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(SEND_TIMEOUT_SECONDS);
        for (int i = 0; i < batch.size(); i++) {
            long id = batch.get(i).id();
            try {
                acks.get(i).get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
                published.add(id);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                failed.add(id);
            } catch (Exception e) {
                failed.add(id);
            }
        }

        outbox.markPublished(published);
        outbox.release(failed);
        if (!failed.isEmpty()) {
            // A failed event may now go out after a later one of the same conversation. Clients cope: messages
            // carry their sequence (a gap triggers a sync) and receipts are cursors (the larger value wins).
            log.warn("{} of {} outbox events not published, will retry", failed.size(), batch.size());
        }
    }

    private CompletableFuture<SendResult<String, String>> send(OutboxRow row) {
        var record = new ProducerRecord<>(KafkaConfig.MESSENGER_EVENTS_TOPIC, String.valueOf(row.conversationId()),
                row.payload());
        record.headers().add(KafkaConfig.EVENT_TYPE_HEADER, row.eventType().getBytes(StandardCharsets.UTF_8));
        try {
            return kafka.send(record);
        } catch (RuntimeException e) {
            // send() itself throws when the broker is unreachable for max.block.ms
            return CompletableFuture.failedFuture(e);
        }
    }
}
