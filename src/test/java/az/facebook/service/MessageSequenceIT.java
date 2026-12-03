package az.facebook.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import az.facebook.IntegrationTest;
import az.facebook.entity.MessageEntity;
import az.facebook.service.MessageService.SendResult;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.LongStream;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** The per-conversation sequence: 1, 2, 3, ... per conversation, no duplicates, no gaps, even under concurrency. */
class MessageSequenceIT extends IntegrationTest {

    @Autowired
    private MessageService messages;

    @Test
    void sequencesStartAtOneAndIncreaseByOne() {
        long alice = newUser();
        long chat = newDirect(alice, newUser());

        for (int i = 1; i <= 3; i++) {
            SendResult result = messages.send(alice, chat, UUID.randomUUID(), "m" + i);
            assertThat(result.duplicate()).isFalse();
            assertThat(result.message().getSequence()).isEqualTo(i);
        }
        assertThat(lastSequence(chat)).isEqualTo(3);
    }

    @Test
    void eachConversationHasItsOwnCounter() {
        long alice = newUser();
        long chatA = newDirect(alice, newUser());
        long chatB = newDirect(alice, newUser());

        messages.send(alice, chatA, UUID.randomUUID(), "a1");
        messages.send(alice, chatA, UUID.randomUUID(), "a2");
        SendResult firstInB = messages.send(alice, chatB, UUID.randomUUID(), "b1");

        assertThat(firstInB.message().getSequence()).isEqualTo(1);
        assertThat(lastSequence(chatA)).isEqualTo(2);
    }

    @Test
    void concurrentSendersGetDistinctGapFreeSequences() throws Exception {
        long creator = newUser();
        List<Long> senders = new ArrayList<>();
        for (int i = 0; i < 7; i++) {
            senders.add(newUser());
        }
        long group = newGroup(creator, senders.toArray(Long[]::new));
        int perSender = 10;

        List<Callable<Long>> tasks = new ArrayList<>();
        for (long sender : senders) {
            for (int i = 0; i < perSender; i++) {
                tasks.add(() -> messages.send(sender, group, UUID.randomUUID(), "hi").message().getSequence());
            }
        }
        List<Long> sequences = runAllAtOnce(tasks);

        long total = (long) senders.size() * perSender;
        assertThat(sequences).containsExactlyInAnyOrderElementsOf(LongStream.rangeClosed(1, total).boxed().toList());
        assertThat(lastSequence(group)).isEqualTo(total);
        assertThat(messageCount(group)).isEqualTo(total);
    }

    @Test
    void retryReturnsTheOriginalAndDoesNotUseUpASequence() {
        long alice = newUser();
        long chat = newDirect(alice, newUser());
        UUID clientMessageId = UUID.randomUUID();

        SendResult first = messages.send(alice, chat, clientMessageId, "hello");
        SendResult retry = messages.send(alice, chat, clientMessageId, "hello");
        SendResult next = messages.send(alice, chat, UUID.randomUUID(), "next");

        assertThat(retry.duplicate()).isTrue();
        assertThat(retry.message().getId()).isEqualTo(first.message().getId());
        assertThat(retry.message().getSequence()).isEqualTo(1);
        assertThat(next.message().getSequence()).isEqualTo(2);
        assertThat(messageCount(chat)).isEqualTo(2);
    }

    @Test
    void concurrentRetriesStoreOnceAndLeaveNoGap() throws Exception {
        long alice = newUser();
        long chat = newDirect(alice, newUser());
        UUID clientMessageId = UUID.randomUUID();

        List<Callable<SendResult>> tasks = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            tasks.add(() -> messages.send(alice, chat, clientMessageId, "hello"));
        }
        List<SendResult> results = runAllAtOnce(tasks);

        assertThat(results).extracting(r -> r.message().getId()).containsOnly(results.getFirst().message().getId());
        assertThat(results).filteredOn(r -> !r.duplicate()).hasSize(1);
        // The losers' increments were rolled back with their transactions: the counter stayed at 1.
        assertThat(lastSequence(chat)).isEqualTo(1);
        assertThat(messages.send(alice, chat, UUID.randomUUID(), "next").message().getSequence()).isEqualTo(2);
    }

    @Test
    void reusingAClientMessageIdForADifferentMessageIsAConflict() {
        long alice = newUser();
        long chat = newDirect(alice, newUser());
        long otherChat = newDirect(alice, newUser());
        UUID clientMessageId = UUID.randomUUID();
        messages.send(alice, chat, clientMessageId, "hello");

        assertStatus(() -> messages.send(alice, chat, clientMessageId, "other text"), HttpStatus.CONFLICT);
        assertStatus(() -> messages.send(alice, otherChat, clientMessageId, "hello"), HttpStatus.CONFLICT);
        assertThat(lastSequence(chat)).isEqualTo(1);
        assertThat(lastSequence(otherChat)).isZero();
    }

    @Test
    void outsidersCannotSendOrRead() {
        long chat = newDirect(newUser(), newUser());
        long outsider = newUser();

        assertStatus(() -> messages.send(outsider, chat, UUID.randomUUID(), "x"), HttpStatus.NOT_FOUND);
        assertStatus(() -> messages.after(outsider, chat, 0, 10), HttpStatus.NOT_FOUND);
        assertThat(lastSequence(chat)).isZero();
    }

    @Test
    void afterReturnsTheNextPageInSequenceOrder() {
        long alice = newUser();
        long bob = newUser();
        long chat = newDirect(alice, bob);
        for (int i = 1; i <= 5; i++) {
            messages.send(i % 2 == 0 ? bob : alice, chat, UUID.randomUUID(), "m" + i);
        }

        List<MessageEntity> firstPage = messages.after(bob, chat, 0, 2);
        List<MessageEntity> secondPage = messages.after(bob, chat, firstPage.getLast().getSequence(), 2);
        List<MessageEntity> rest = messages.after(bob, chat, 4, 50);

        assertThat(firstPage).extracting(MessageEntity::getSequence).containsExactly(1L, 2L);
        assertThat(secondPage).extracting(MessageEntity::getSequence).containsExactly(3L, 4L);
        assertThat(rest).extracting(MessageEntity::getBody).containsExactly("m5");
        assertThat(messages.after(bob, chat, 5, 50)).isEmpty();
    }

    /** Starts all tasks at the same moment so they really compete for the conversation row. */
    private static <T> List<T> runAllAtOnce(List<Callable<T>> tasks) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(Math.min(tasks.size(), 16))) {
            List<Future<T>> futures = new ArrayList<>();
            for (Callable<T> task : tasks) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return task.call();
                }));
            }
            start.countDown();
            List<T> results = new ArrayList<>();
            for (Future<T> future : futures) {
                results.add(future.get());
            }
            return results;
        }
    }

    private static void assertStatus(Runnable call, HttpStatus status) {
        assertThatThrownBy(call::run)
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode()).isEqualTo(status));
    }
}
