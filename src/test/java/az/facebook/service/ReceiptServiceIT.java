package az.facebook.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import az.facebook.IntegrationTest;
import az.facebook.repository.CursorRepository.CursorUpdate;
import az.facebook.repository.CursorRepository.MemberCursors;
import az.facebook.repository.CursorRepository.ReadUpdate;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** PDF point 2 (SENT / DELIVERED / READ as cursors) and point 3 (duplicate and out-of-order events). */
class ReceiptServiceIT extends IntegrationTest {

    @Autowired
    private ReceiptService receipts;

    // ---- point 2: three states ----

    @Test
    void sentMessageIsNeitherDeliveredNorReadByThePeer() {
        long ali = newUser();
        long vuqar = newUser();
        long chat = newDirect(ali, vuqar);
        newDevice(vuqar, "iPhone");

        long seq = send(ali, chat, "salam");

        assertThat(member(chat, ali, vuqar)).isEqualTo(new MemberCursors(vuqar, 0, 0));
        // SENT: the row exists, nothing else.
        assertThat(seq).isEqualTo(1);
    }

    @Test
    void deliveredIsPerDeviceAndTheMemberValueIsTheFurthestDevice() {
        long ali = newUser();
        long vuqar = newUser();
        long chat = newDirect(ali, vuqar);
        long iphone = newDevice(vuqar, "iPhone");
        long ipad = newDevice(vuqar, "iPad");
        send(ali, chat, "1");
        send(ali, chat, "2");
        send(ali, chat, "3");

        receipts.markDelivered(vuqar, iphone, chat, 3);
        receipts.markDelivered(vuqar, ipad, chat, 1); // iPad was offline for a while

        assertThat(deviceCursor(iphone, chat)).isEqualTo(3);
        assertThat(deviceCursor(ipad, chat)).isEqualTo(1);
        assertThat(member(chat, ali, vuqar)).isEqualTo(new MemberCursors(vuqar, 3, 0));
    }

    @Test
    void readIsPerUserAndImpliesDeliveredOnTheReadingDevice() {
        long ali = newUser();
        long vuqar = newUser();
        long chat = newDirect(ali, vuqar);
        long iphone = newDevice(vuqar, "iPhone");
        long ipad = newDevice(vuqar, "iPad");
        send(ali, chat, "1");
        send(ali, chat, "2");

        receipts.markRead(vuqar, ipad, chat, 2);

        assertThat(deviceCursor(ipad, chat)).isEqualTo(2);
        assertThat(deviceCursor(iphone, chat)).isNull(); // the iPhone has not acknowledged anything itself
        assertThat(member(chat, ali, vuqar)).isEqualTo(new MemberCursors(vuqar, 2, 2));
    }

    @Test
    void sendingMovesTheSendersOwnReadCursor() {
        long ali = newUser();
        long vuqar = newUser();
        long chat = newDirect(ali, vuqar);
        send(vuqar, chat, "1");
        send(ali, chat, "2");

        assertThat(member(chat, vuqar, ali)).isEqualTo(new MemberCursors(ali, 2, 2));
        assertThat(member(chat, ali, vuqar)).isEqualTo(new MemberCursors(vuqar, 1, 1));
    }

    @Test
    void groupReceiptsListEveryMember() {
        long ali = newUser();
        long vuqar = newUser();
        long leyla = newUser();
        long group = newGroup(ali, vuqar, leyla);
        long vuqarPhone = newDevice(vuqar, "iPhone");
        long leylaPhone = newDevice(leyla, "Android");
        send(ali, group, "1");
        send(ali, group, "2");

        receipts.markDelivered(vuqar, vuqarPhone, group, 2);
        receipts.markRead(leyla, leylaPhone, group, 1);

        assertThat(receipts.receipts(ali, group).members()).containsExactlyInAnyOrder(
                new MemberCursors(ali, 2, 2),
                new MemberCursors(vuqar, 2, 0),
                new MemberCursors(leyla, 1, 1));
    }

    // ---- point 3: duplicate / out-of-order events ----

    @Test
    void olderReadAfterNewerOneIsIgnored() {
        long ali = newUser();
        long vuqar = newUser();
        long chat = newDirect(ali, vuqar);
        long phone = newDevice(vuqar, "iPhone");
        sendMany(ali, chat, 5);

        ReadUpdate newer = receipts.markRead(vuqar, phone, chat, 5);
        ReadUpdate older = receipts.markRead(vuqar, phone, chat, 3);

        assertThat(newer).isEqualTo(new ReadUpdate(5, true, 0));
        assertThat(older).isEqualTo(new ReadUpdate(5, false, 0));
        assertThat(readCursor(vuqar, chat)).isEqualTo(5);
    }

    @Test
    void repeatedReadChangesNothingNotEvenTheRow() {
        long ali = newUser();
        long vuqar = newUser();
        long chat = newDirect(ali, vuqar);
        long phone = newDevice(vuqar, "iPhone");
        sendMany(ali, chat, 3);

        assertThat(receipts.markRead(vuqar, phone, chat, 3).advanced()).isTrue();
        Instant updatedAt = readUpdatedAt(vuqar, chat);
        assertThat(receipts.markRead(vuqar, phone, chat, 3)).isEqualTo(new ReadUpdate(3, false, 0));

        assertThat(readUpdatedAt(vuqar, chat)).isEqualTo(updatedAt);
    }

    @Test
    void olderOrRepeatedDeliveryAckIsIgnored() {
        long ali = newUser();
        long vuqar = newUser();
        long chat = newDirect(ali, vuqar);
        long phone = newDevice(vuqar, "iPhone");
        sendMany(ali, chat, 4);

        assertThat(receipts.markDelivered(vuqar, phone, chat, 4)).isEqualTo(new CursorUpdate(4, true));
        assertThat(receipts.markDelivered(vuqar, phone, chat, 2)).isEqualTo(new CursorUpdate(4, false));
        assertThat(receipts.markDelivered(vuqar, phone, chat, 4)).isEqualTo(new CursorUpdate(4, false));
        assertThat(deviceCursor(phone, chat)).isEqualTo(4);
    }

    @Test
    void concurrentReadsInAnyOrderEndAtTheLargest() throws Exception {
        long ali = newUser();
        long vuqar = newUser();
        long chat = newDirect(ali, vuqar);
        long phone = newDevice(vuqar, "iPhone");
        long tablet = newDevice(vuqar, "iPad");
        int count = 30;
        sendMany(ali, chat, count);

        List<Long> sequences = new ArrayList<>();
        for (long s = 1; s <= count; s++) {
            sequences.add(s);
            sequences.add(s); // every event twice: duplicates mixed in
        }
        Collections.shuffle(sequences);

        CountDownLatch start = new CountDownLatch(1);
        List<Future<ReadUpdate>> futures = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(8)) {
            for (int i = 0; i < sequences.size(); i++) {
                long seq = sequences.get(i);
                long device = i % 2 == 0 ? phone : tablet;
                futures.add(pool.submit(() -> {
                    start.await();
                    return receipts.markRead(vuqar, device, chat, seq);
                }));
            }
            start.countDown();
            for (Future<ReadUpdate> f : futures) {
                f.get();
            }
        }

        assertThat(readCursor(vuqar, chat)).isEqualTo(count);
        // Each accepted move went strictly up, so there can be at most `count` of them.
        assertThat(futures.stream().filter(f -> f.resultNow().advanced()).count()).isBetween(1L, (long) count);
    }

    // ---- validation ----

    @Test
    void cannotAcknowledgeAMessageThatDoesNotExistYet() {
        long ali = newUser();
        long vuqar = newUser();
        long chat = newDirect(ali, vuqar);
        long phone = newDevice(vuqar, "iPhone");
        sendMany(ali, chat, 2);

        assertStatus(() -> receipts.markRead(vuqar, phone, chat, 3), HttpStatus.BAD_REQUEST);
        assertStatus(() -> receipts.markDelivered(vuqar, phone, chat, 0), HttpStatus.BAD_REQUEST);
        assertThat(readCursor(vuqar, chat)).isZero(); // the row exists (unread count), the cursor never moved
    }

    @Test
    void onlyOwnDevicesAndOnlyMembers() {
        long ali = newUser();
        long vuqar = newUser();
        long outsider = newUser();
        long chat = newDirect(ali, vuqar);
        long alisPhone = newDevice(ali, "iPhone");
        long outsidersPhone = newDevice(outsider, "iPhone");
        send(ali, chat, "1");

        assertStatus(() -> receipts.markDelivered(vuqar, alisPhone, chat, 1), HttpStatus.NOT_FOUND);
        assertStatus(() -> receipts.markRead(outsider, outsidersPhone, chat, 1), HttpStatus.NOT_FOUND);
        assertStatus(() -> receipts.receipts(outsider, chat), HttpStatus.NOT_FOUND);
    }

    // ---- helpers ----

    private void sendMany(long sender, long conversationId, int count) {
        for (int i = 1; i <= count; i++) {
            send(sender, conversationId, "m" + i);
        }
    }

    private MemberCursors member(long conversationId, long viewer, long member) {
        return receipts.receipts(viewer, conversationId).members().stream()
                .filter(m -> m.userId() == member)
                .findFirst()
                .orElseThrow();
    }

    private Long deviceCursor(long deviceId, long conversationId) {
        return jdbc.sql("""
                        SELECT last_delivered_sequence FROM device_delivery_cursors
                        WHERE device_id = :d AND conversation_id = :c
                        """)
                .param("d", deviceId)
                .param("c", conversationId)
                .query(Long.class)
                .optional()
                .orElse(null);
    }

    private Long readCursor(long userId, long conversationId) {
        return jdbc.sql("SELECT last_read_sequence FROM conversation_read_state WHERE user_id = :u AND conversation_id = :c")
                .param("u", userId)
                .param("c", conversationId)
                .query(Long.class)
                .optional()
                .orElse(null);
    }

    private Instant readUpdatedAt(long userId, long conversationId) {
        return jdbc.sql("SELECT updated_at FROM conversation_read_state WHERE user_id = :u AND conversation_id = :c")
                .param("u", userId)
                .param("c", conversationId)
                .query(Instant.class)
                .single();
    }

    private static void assertStatus(Runnable call, HttpStatus status) {
        assertThatThrownBy(call::run)
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode()).isEqualTo(status));
    }
}
