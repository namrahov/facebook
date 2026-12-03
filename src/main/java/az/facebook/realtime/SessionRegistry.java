package az.facebook.realtime;

import java.io.IOException;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;

/**
 * The sockets connected to this instance, by user: a user with an iPhone and a laptop online has two.
 * Only local sockets: another instance's users are that instance's job (each instance reads every event, see
 * GatewayEventListener).
 */
@Component
public class SessionRegistry {

    private static final Logger log = LoggerFactory.getLogger(SessionRegistry.class);
    /** A client that cannot take frames this fast for this long is closed instead of slowing everyone down. */
    private static final int SEND_TIME_LIMIT_MS = 5_000;
    private static final int BUFFER_SIZE_LIMIT_BYTES = 512 * 1024;

    private final ConcurrentHashMap<Long, Set<WebSocketSession>> byUser = new ConcurrentHashMap<>();

    /**
     * Wraps the session so several threads (Kafka listener, the session's own replies) can send to it: a raw
     * WebSocket session allows one sender at a time.
     */
    public WebSocketSession register(long userId, WebSocketSession session) {
        WebSocketSession safe = new ConcurrentWebSocketSessionDecorator(session, SEND_TIME_LIMIT_MS,
                BUFFER_SIZE_LIMIT_BYTES, ConcurrentWebSocketSessionDecorator.OverflowStrategy.TERMINATE);
        byUser.computeIfAbsent(userId, id -> ConcurrentHashMap.newKeySet()).add(safe);
        return safe;
    }

    public void unregister(long userId, WebSocketSession session) {
        byUser.computeIfPresent(userId, (id, sessions) -> {
            sessions.removeIf(s -> s.getId().equals(session.getId()));
            return sessions.isEmpty() ? null : sessions;
        });
    }

    public boolean isOnline(long userId) {
        return byUser.containsKey(userId);
    }

    public int connectedSessions() {
        return byUser.values().stream().mapToInt(Set::size).sum();
    }

    /** Sends to every socket of the user on this instance; a socket that fails is closed (the client reconnects). */
    public void sendToUser(long userId, String json) {
        Set<WebSocketSession> sessions = byUser.get(userId);
        if (sessions == null) {
            return;
        }
        for (WebSocketSession session : sessions) {
            send(session, json);
        }
    }

    public void send(WebSocketSession session, String json) {
        if (!session.isOpen()) {
            return;
        }
        try {
            session.sendMessage(new TextMessage(json));
        } catch (IOException | RuntimeException e) {
            log.debug("Closing socket {} after failed send: {}", session.getId(), e.getMessage());
            try {
                session.close(CloseStatus.SESSION_NOT_RELIABLE);
            } catch (IOException ignored) {
                // already broken
            }
        }
    }
}
