package az.facebook.worker;

import az.facebook.repository.OutboxRepository;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Keeps the outbox from growing forever: every message and every read leaves a row. Published rows are kept a
 * day for debugging, then deleted in small batches. (At larger scale: partition by day and drop old partitions.)
 */
@Component
public class OutboxCleanupJob {

    private static final Logger log = LoggerFactory.getLogger(OutboxCleanupJob.class);
    static final int RETENTION_HOURS = 24;
    static final int BATCH_SIZE = 10_000;
    static final int MAX_BATCHES_PER_RUN = 100;

    private final OutboxRepository outbox;

    public OutboxCleanupJob(OutboxRepository outbox) {
        this.outbox = outbox;
    }

    @Scheduled(initialDelay = 60_000, fixedDelay = 600_000)
    public void deleteOldPublished() {
        int total = 0;
        for (int i = 0; i < MAX_BATCHES_PER_RUN; i++) {
            int deleted = outbox.deletePublishedOlderThan(RETENTION_HOURS, BATCH_SIZE);
            total += deleted;
            if (deleted < BATCH_SIZE) {
                break;
            }
        }
        if (total > 0) {
            log.info("Deleted {} published outbox events older than {} hours", total, RETENTION_HOURS);
        }
    }
}
