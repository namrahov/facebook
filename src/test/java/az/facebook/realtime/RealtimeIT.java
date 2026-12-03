package az.facebook.realtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import az.facebook.IntegrationTest;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import tools.jackson.databind.json.JsonMapper;

/**
 * End to end, as a phone would see it: real WebSocket clients connected to the running app, events going
 * service → outbox → OutboxPublisher → Kafka → GatewayEventListener → socket.
 */
class RealtimeIT extends IntegrationTest {

    private static final Duration WAIT = Duration.ofSeconds(15);
    private static volatile boolean warmedUp;

    @LocalServerPort
    private int port;

    @Autowired
    private az.facebook.service.ReceiptService receipts;

    @Autowired
    private KafkaListenerEndpointRegistry listeners;

    @Autowired
    private JsonMapper json;

    private final List<TestSocket> sockets = new ArrayList<>();

    /**
     * The gateway reads from "latest": events published before its partitions are assigned are not pushed (clients
     * sync instead). Wait until one push makes it through end to end, once per test run.
     */
    @BeforeEach
    void gatewayIsListening() throws Exception {
        if (warmedUp) {
            return;
        }
        long a = newUser();
        long b = newUser();
        long chat = newDirect(a, b);
        TestSocket socket = connect(b, newDevice(b, "warm-up"));
        Instant deadline = Instant.now().plus(Duration.ofSeconds(60));
        while (Instant.now().isBefore(deadline)) {
            send(a, chat, "ping");
            if (socket.poll(type("message"), Duration.ofSeconds(1)) != null) {
                warmedUp = true;
                return;
            }
        }
        throw new AssertionError("gateway never received an event; assigned partitions: "
                + listeners.getListenerContainer(GatewayEventListener.LISTENER_ID).getAssignedPartitions());
    }

    @AfterEach
    void closeSockets() throws Exception {
        for (TestSocket socket : sockets) {
            socket.close();
        }
    }

    @Test
    void connectingGreetsWithUserAndDevice() throws Exception {
        long nurlan = newUser();
        long phone = newDevice(nurlan, "iPhone");

        TestSocket socket = connect(nurlan, phone);

        assertThat(socket.await(type("hello")))
                .containsEntry("userId", String.valueOf(nurlan))
                .containsEntry("deviceId", String.valueOf(phone));
    }

    @Test
    void newMessageReachesEveryOnlineDeviceOfEveryMemberAndNobodyElse() throws Exception {
        long ahmed = newUser();
        long nurlan = newUser();
        long outsider = newUser();
        long chat = newDirect(ahmed, nurlan);
        TestSocket ahmedPhone = connect(ahmed, newDevice(ahmed, "Android"));
        TestSocket nurlanPhone = connect(nurlan, newDevice(nurlan, "iPhone"));
        TestSocket nurlanTablet = connect(nurlan, newDevice(nurlan, "iPad"));
        TestSocket stranger = connect(outsider, newDevice(outsider, "iPhone"));

        send(ahmed, chat, "salam");

        for (TestSocket socket : List.of(nurlanPhone, nurlanTablet, ahmedPhone)) {
            Map<String, Object> frame = socket.await(message(chat, 1));
            assertThat(messageOf(frame)).containsEntry("body", "salam").containsEntry("senderId", String.valueOf(ahmed));
        }
        assertThat(stranger.poll(type("message"), Duration.ofSeconds(1))).isNull();
    }

    @Test
    void messagesOfAConversationArriveInSequenceOrder() throws Exception {
        long ahmed = newUser();
        long nurlan = newUser();
        long chat = newDirect(ahmed, nurlan);
        TestSocket nurlanPhone = connect(nurlan, newDevice(nurlan, "iPhone"));

        for (int i = 1; i <= 20; i++) {
            send(ahmed, chat, "m" + i);
        }

        List<Number> sequences = new ArrayList<>();
        for (int i = 1; i <= 20; i++) {
            sequences.add((Number) messageOf(nurlanPhone.await(type("message"))).get("sequence"));
        }
        assertThat(sequences).extracting(Number::longValue)
                .containsExactly(1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L, 9L, 10L, 11L, 12L, 13L, 14L, 15L, 16L, 17L, 18L, 19L, 20L);
    }

    @Test
    void deliveredAndReadAcknowledgedOverTheSocketReachTheSender() throws Exception {
        long ahmed = newUser();
        long nurlan = newUser();
        long chat = newDirect(ahmed, nurlan);
        long iphone = newDevice(nurlan, "iPhone");
        TestSocket ahmedPhone = connect(ahmed, newDevice(ahmed, "Android"));
        TestSocket nurlanPhone = connect(nurlan, iphone);
        TestSocket nurlanTablet = connect(nurlan, newDevice(nurlan, "iPad"));
        send(ahmed, chat, "1");
        send(ahmed, chat, "2");
        nurlanPhone.await(message(chat, 2));

        // ✓✓: the phone stored both messages
        nurlanPhone.send(Map.of("type", "delivered", "conversationId", String.valueOf(chat), "upToSequence", 2));
        assertThat(nurlanPhone.await(type("ack"))).containsEntry("request", "delivered").containsEntry("advanced", true);
        assertThat(ahmedPhone.await(type("delivered")))
                .containsEntry("userId", String.valueOf(nurlan))
                .containsEntry("deviceId", String.valueOf(iphone))
                .containsEntry("upToSequence", 2);

        // blue ✓✓: read on the phone
        nurlanPhone.send(Map.of("type", "read", "conversationId", String.valueOf(chat), "upToSequence", 2));
        assertThat(nurlanPhone.await(type("ack")))
                .containsEntry("request", "read")
                .containsEntry("advanced", true)
                .containsEntry("unreadCount", 0);
        Map<String, Object> seenByAhmed = ahmedPhone.await(type("read"));
        assertThat(seenByAhmed).containsEntry("userId", String.valueOf(nurlan)).containsEntry("upToSequence", 2);
        assertThat(seenByAhmed).doesNotContainKey("unreadCount"); // never someone else's badge
        // the badge clears on the tablet too, without the tablet doing anything
        assertThat(nurlanTablet.await(type("read"))).containsEntry("unreadCount", 0);
    }

    @Test
    void duplicateAcknowledgementPushesNothing() throws Exception {
        long ahmed = newUser();
        long nurlan = newUser();
        long chat = newDirect(ahmed, nurlan);
        long iphone = newDevice(nurlan, "iPhone");
        TestSocket ahmedPhone = connect(ahmed, newDevice(ahmed, "Android"));
        send(ahmed, chat, "1");

        receipts.markRead(nurlan, iphone, chat, 1);
        receipts.markRead(nurlan, iphone, chat, 1);

        assertThat(ahmedPhone.await(type("read"))).containsEntry("upToSequence", 1);
        assertThat(ahmedPhone.poll(type("read"), Duration.ofSeconds(1))).isNull();
    }

    @Test
    void restReadIsPushedLikeASocketRead() throws Exception {
        long ahmed = newUser();
        long nurlan = newUser();
        long chat = newDirect(ahmed, nurlan);
        long iphone = newDevice(nurlan, "iPhone");
        TestSocket ahmedPhone = connect(ahmed, newDevice(ahmed, "Android"));
        send(ahmed, chat, "1");
        send(ahmed, chat, "2");

        receipts.markRead(nurlan, iphone, chat, 1); // what POST /read calls

        assertThat(ahmedPhone.await(type("read"))).containsEntry("upToSequence", 1);
    }

    @Test
    void invalidFramesGetAnErrorAndTheSocketStaysOpen() throws Exception {
        long ahmed = newUser();
        long nurlan = newUser();
        long chat = newDirect(ahmed, nurlan);
        TestSocket nurlanPhone = connect(nurlan, newDevice(nurlan, "iPhone"));
        send(ahmed, chat, "1");

        nurlanPhone.sendRaw("{not json");
        assertThat(nurlanPhone.await(type("error"))).containsEntry("status", 400);

        nurlanPhone.send(Map.of("type", "read", "conversationId", String.valueOf(chat), "upToSequence", 9));
        assertThat(nurlanPhone.await(type("error"))).containsEntry("request", "read").containsEntry("status", 400);

        long otherChat = newDirect(ahmed, newUser());
        nurlanPhone.send(Map.of("type", "read", "conversationId", String.valueOf(otherChat), "upToSequence", 1));
        assertThat(nurlanPhone.await(type("error"))).containsEntry("status", 404);

        nurlanPhone.send(Map.of("type", "read", "conversationId", String.valueOf(chat), "upToSequence", 1));
        assertThat(nurlanPhone.await(type("ack"))).containsEntry("advanced", true);
    }

    @Test
    void handshakeNeedsTheUsersOwnDevice() {
        long ahmed = newUser();
        long nurlan = newUser();
        long ahmedsPhone = newDevice(ahmed, "Android");

        assertThatThrownBy(() -> connect(nurlan, ahmedsPhone)).isNotNull();
        assertThatThrownBy(() -> connectTo("/ws?deviceId=" + ahmedsPhone)).isNotNull();
        assertThatThrownBy(() -> connectTo("/ws?userId=" + ahmed)).isNotNull();
    }

    // ---- helpers ----

    private TestSocket connect(long userId, long deviceId) throws Exception {
        return connectTo("/ws?userId=" + userId + "&deviceId=" + deviceId);
    }

    private TestSocket connectTo(String path) throws Exception {
        TestSocket socket = new TestSocket(json);
        socket.session = new StandardWebSocketClient()
                .execute(socket, new WebSocketHttpHeaders(), URI.create("ws://localhost:" + port + path))
                .get(10, TimeUnit.SECONDS);
        sockets.add(socket);
        return socket;
    }

    private static Predicate<Map<String, Object>> type(String type) {
        return frame -> type.equals(frame.get("type"));
    }

    private static Predicate<Map<String, Object>> message(long conversationId, long sequence) {
        return frame -> "message".equals(frame.get("type"))
                && String.valueOf(conversationId).equals(frame.get("conversationId"))
                && ((Number) messageOf(frame).get("sequence")).longValue() == sequence;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> messageOf(Map<String, Object> frame) {
        return (Map<String, Object>) frame.get("message");
    }

    /** A WebSocket client that records every frame it receives. */
    static final class TestSocket extends TextWebSocketHandler {

        private final JsonMapper json;
        private final LinkedBlockingQueue<Map<String, Object>> received = new LinkedBlockingQueue<>();
        private volatile WebSocketSession session;

        TestSocket(JsonMapper json) {
            this.json = json;
        }

        @Override
        @SuppressWarnings("unchecked")
        protected void handleTextMessage(WebSocketSession session, TextMessage message) {
            received.add(json.readValue(message.getPayload(), Map.class));
        }

        void send(Map<String, Object> frame) throws Exception {
            sendRaw(json.writeValueAsString(frame));
        }

        synchronized void sendRaw(String text) throws Exception {
            session.sendMessage(new TextMessage(text));
        }

        /** The first matching frame within the default wait; frames before it that do not match are dropped. */
        Map<String, Object> await(Predicate<Map<String, Object>> match) throws InterruptedException {
            Map<String, Object> frame = poll(match, WAIT);
            if (frame == null) {
                throw new AssertionError("no matching frame within " + WAIT);
            }
            return frame;
        }

        Map<String, Object> poll(Predicate<Map<String, Object>> match, Duration wait) throws InterruptedException {
            Instant deadline = Instant.now().plus(wait);
            while (true) {
                long left = Duration.between(Instant.now(), deadline).toMillis();
                if (left <= 0) {
                    return null;
                }
                Map<String, Object> frame = received.poll(left, TimeUnit.MILLISECONDS);
                if (frame == null) {
                    return null;
                }
                if (match.test(frame)) {
                    return frame;
                }
            }
        }

        void close() throws Exception {
            if (session != null && session.isOpen()) {
                session.close();
            }
        }
    }
}
