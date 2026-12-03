package az.facebook.service;

import static org.assertj.core.api.Assertions.assertThat;

import az.facebook.IntegrationTest;
import az.facebook.repository.CursorRepository.ReadState;
import az.facebook.repository.CursorRepository.ReadUpdate;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/** PDF point 4 (materialized unread count) and point 5 (a read racing a new message). */
class UnreadCountIT extends IntegrationTest {

    @Autowired
    private ReceiptService receipts;

    @Autowired
    private TransactionTemplate tx;

    // ---- point 4: the count ----

    @Test
    void newMessageIsUnreadForTheOthersButNotForTheSender() {
        long ali = newUser();
        long vuqar = newUser();
        long chat = newDirect(ali, vuqar);

        sendMany(ali, chat, 3);

        assertThat(unread(vuqar, chat)).isEqualTo(3);
        assertThat(unread(ali, chat)).isZero();
    }

    @Test
    void readTakesOffOnlyTheMessagesUpToTheCursor() {
        long ali = newUser();
        long vuqar = newUser();
        long chat = newDirect(ali, vuqar);
        long phone = newDevice(vuqar, "iPhone");
        sendMany(ali, chat, 5);

        assertThat(receipts.markRead(vuqar, phone, chat, 3)).isEqualTo(new ReadUpdate(3, true, 2));
        assertThat(receipts.markRead(vuqar, phone, chat, 5)).isEqualTo(new ReadUpdate(5, true, 0));
    }

    @Test
    void ownMessagesAreNeverCountedAndSendingReadsEverythingBefore() {
        long ali = newUser();
        long vuqar = newUser();
        long chat = newDirect(ali, vuqar);
        long phone = newDevice(vuqar, "iPhone");

        send(ali, chat, "1");
        send(ali, chat, "2");
        assertThat(unread(vuqar, chat)).isEqualTo(2);

        send(vuqar, chat, "3"); // answering = having read 1 and 2
        assertThat(unread(vuqar, chat)).isZero();
        assertThat(unread(ali, chat)).isEqualTo(1);

        send(ali, chat, "4");
        assertThat(unread(ali, chat)).isZero();
        // Vuqar reads 4: of 3..4 only Ali's 4 was unread; his own 3 is not taken off a second time.
        assertThat(receipts.markRead(vuqar, phone, chat, 4)).isEqualTo(new ReadUpdate(4, true, 0));
    }

    @Test
    void duplicateOrOlderReadTakesNothingOff() {
        long ali = newUser();
        long vuqar = newUser();
        long chat = newDirect(ali, vuqar);
        long phone = newDevice(vuqar, "iPhone");
        sendMany(ali, chat, 6);

        receipts.markRead(vuqar, phone, chat, 4);
        assertThat(receipts.markRead(vuqar, phone, chat, 4)).isEqualTo(new ReadUpdate(4, false, 2));
        assertThat(receipts.markRead(vuqar, phone, chat, 2)).isEqualTo(new ReadUpdate(4, false, 2));
        assertThat(unread(vuqar, chat)).isEqualTo(2);
    }

    @Test
    void retriedMessageIsCountedOnce() {
        long ali = newUser();
        long vuqar = newUser();
        long chat = newDirect(ali, vuqar);
        UUID clientMessageId = UUID.randomUUID();

        messages.send(ali, chat, clientMessageId, "salam");
        messages.send(ali, chat, clientMessageId, "salam");

        assertThat(unread(vuqar, chat)).isEqualTo(1);
    }

    @Test
    void concurrentDuplicatesAreCountedOnce() throws Exception {
        long ali = newUser();
        long vuqar = newUser();
        long chat = newDirect(ali, vuqar);
        UUID clientMessageId = UUID.randomUUID();

        runConcurrently(8, i -> messages.send(ali, chat, clientMessageId, "salam"));

        assertThat(unread(vuqar, chat)).isEqualTo(1);
    }

    @Test
    void groupCountsEveryMemberSeparately() {
        long ali = newUser();
        long vuqar = newUser();
        long leyla = newUser();
        long group = newGroup(ali, vuqar, leyla);
        long leylaPhone = newDevice(leyla, "Android");
        sendMany(ali, group, 2);

        receipts.markRead(leyla, leylaPhone, group, 1);
        send(vuqar, group, "3");

        assertThat(unread(ali, group)).isEqualTo(1);
        assertThat(unread(vuqar, group)).isZero();
        assertThat(unread(leyla, group)).isEqualTo(2);
    }

    @Test
    void conversationListGetsEveryBadgeInOneQuery() {
        long ali = newUser();
        long vuqar = newUser();
        long leyla = newUser();
        long withVuqar = newDirect(ali, vuqar);
        long withLeyla = newDirect(ali, leyla);
        long quiet = newDirect(ali, newUser());
        sendMany(vuqar, withVuqar, 2);
        sendMany(leyla, withLeyla, 5);

        assertThat(receipts.readStates(ali))
                .containsEntry(withVuqar, new ReadState(0, 2))
                .containsEntry(withLeyla, new ReadState(0, 5))
                .doesNotContainKey(quiet); // no row = nothing unread
    }

    // ---- point 5: read + new message race ----

    /**
     * The PDF's case, forced step by step: message 4 is in flight (its transaction holds Vuqar's row with the +1)
     * while Vuqar reads up to 3. The read waits for the row, then sees the +1 and takes off only 1..3: 4 stays
     * unread. A blind {@code unread_count = 0} would have lost it.
     */
    @Test
    void readUpToNLeavesAMessageArrivingAtTheSameTimeUnread() throws Exception {
        long ali = newUser();
        long vuqar = newUser();
        long chat = newDirect(ali, vuqar);
        long phone = newDevice(vuqar, "iPhone");
        sendMany(ali, chat, 3);

        CountDownLatch sentNotCommitted = new CountDownLatch(1);
        CountDownLatch commit = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<?> sender = pool.submit(() -> tx.executeWithoutResult(status -> {
                messages.send(ali, chat, UUID.randomUUID(), "4"); // joins this transaction
                sentNotCommitted.countDown();
                await(commit);
            }));
            assertThat(sentNotCommitted.await(10, TimeUnit.SECONDS)).isTrue();

            Future<ReadUpdate> reader = pool.submit(() -> receipts.markRead(vuqar, phone, chat, 3));
            awaitBlockedOnLock(); // the read is now waiting for the sender's row lock
            commit.countDown();

            sender.get(10, TimeUnit.SECONDS);
            assertThat(reader.get(10, TimeUnit.SECONDS)).isEqualTo(new ReadUpdate(3, true, 1));
        }
        assertThat(unread(vuqar, chat)).isEqualTo(1);
        assertThat(lastSequence(chat)).isEqualTo(4);
    }

    /** Senders and readers hammering one group at once: every count still matches the messages. */
    @Test
    void countsStayExactUnderConcurrentSendsAndReads() throws Exception {
        long ali = newUser();
        long vuqar = newUser();
        long leyla = newUser();
        long group = newGroup(ali, vuqar, leyla);
        List<Long> users = List.of(ali, vuqar, leyla);
        List<Long> devices = users.stream().map(u -> newDevice(u, "phone")).toList();
        int perSender = 20;

        AtomicBoolean sending = new AtomicBoolean(true);
        try (ExecutorService pool = Executors.newFixedThreadPool(6)) {
            List<Future<?>> senders = new ArrayList<>();
            List<Future<?>> readers = new ArrayList<>();
            for (int i = 0; i < users.size(); i++) {
                long user = users.get(i);
                long device = devices.get(i);
                senders.add(pool.submit(() -> sendMany(user, group, perSender)));
                readers.add(pool.submit(() -> {
                    while (sending.get()) {
                        long last = lastSequence(group); // committed: a client can only have received these
                        if (last > 0) {
                            receipts.markRead(user, device, group, last);
                        }
                    }
                    return null;
                }));
            }
            for (Future<?> f : senders) {
                f.get(60, TimeUnit.SECONDS);
            }
            sending.set(false);
            for (Future<?> f : readers) {
                f.get(60, TimeUnit.SECONDS);
            }
        }

        assertThat(lastSequence(group)).isEqualTo(3L * perSender);
        for (long user : users) {
            assertThat(unread(user, group)).as("user %d", user).isEqualTo(recount(user, group));
        }
        for (int i = 0; i < users.size(); i++) {
            receipts.markRead(users.get(i), devices.get(i), group, 3L * perSender);
            assertThat(unread(users.get(i), group)).isZero();
        }
    }

    // ---- helpers ----

    private void sendMany(long sender, long conversationId, int count) {
        for (int i = 1; i <= count; i++) {
            send(sender, conversationId, "m" + i);
        }
    }

    private long unread(long userId, long conversationId) {
        return receipts.readState(userId, conversationId).unreadCount();
    }

    /** The slow, obviously right answer the materialized count must agree with. */
    private long recount(long userId, long conversationId) {
        return jdbc.sql("""
                        SELECT count(*) FROM messages m
                        WHERE m.conversation_id = :c AND m.sender_id <> :u
                          AND m.sequence > COALESCE((SELECT last_read_sequence FROM conversation_read_state
                                                     WHERE user_id = :u AND conversation_id = :c), 0)
                        """)
                .param("u", userId)
                .param("c", conversationId)
                .query(Long.class)
                .single();
    }

    private void awaitBlockedOnLock() throws InterruptedException {
        Instant deadline = Instant.now().plus(Duration.ofSeconds(10));
        while (Instant.now().isBefore(deadline)) {
            long waiting = jdbc.sql("SELECT count(*) FROM pg_locks WHERE NOT granted").query(Long.class).single();
            if (waiting > 0) {
                return;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("the read never waited for the row lock");
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(10, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private interface Task {
        void run(int i) throws Exception;
    }

    private static void runConcurrently(int threads, Task task) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            for (int i = 0; i < threads; i++) {
                int n = i;
                futures.add(pool.submit(() -> {
                    start.await();
                    task.run(n);
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> f : futures) {
                f.get(30, TimeUnit.SECONDS);
            }
        }
    }
}
