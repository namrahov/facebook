package az.facebook.realtime;

import az.facebook.realtime.Frames.Ack;
import az.facebook.realtime.Frames.ClientFrame;
import az.facebook.realtime.Frames.Hello;
import az.facebook.repository.CursorRepository.CursorUpdate;
import az.facebook.repository.CursorRepository.ReadUpdate;
import az.facebook.service.ReceiptService;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * One socket per online device. Server → client: whatever GatewayEventListener pushes. Client → server: delivered
 * and read acknowledgements, handled exactly like the REST endpoints (same service, same validation, same events).
 * <p>
 * The socket is a fast path, not the source of truth: a client that reconnects first syncs over REST
 * ({@code GET /api/conversations}, then {@code GET .../messages?afterSequence=N}) for what it missed while offline.
 */
@Component
public class GatewayWebSocketHandler extends TextWebSocketHandler {

    private static final Logger log = LoggerFactory.getLogger(GatewayWebSocketHandler.class);
    /** The registered (thread-safe) wrapper of the raw session; replies go through it too. */
    private static final String SAFE_SESSION = "safeSession";

    private final SessionRegistry sessions;
    private final ReceiptService receipts;
    private final JsonMapper json;

    public GatewayWebSocketHandler(SessionRegistry sessions, ReceiptService receipts, JsonMapper json) {
        this.sessions = sessions;
        this.receipts = receipts;
        this.json = json;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        long userId = userId(session);
        WebSocketSession safe = sessions.register(userId, session);
        session.getAttributes().put(SAFE_SESSION, safe);
        sessions.send(safe, json.writeValueAsString(new Hello(userId, deviceId(session))));
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        WebSocketSession safe = (WebSocketSession) session.getAttributes().get(SAFE_SESSION);
        String request = null;
        try {
            ClientFrame frame = json.readValue(message.getPayload(), ClientFrame.class);
            request = frame.type();
            Object reply = handle(session, frame);
            sessions.send(safe, json.writeValueAsString(reply));
        } catch (ResponseStatusException e) {
            sessions.send(safe, error(request, e.getStatusCode().value(), e.getReason()));
        } catch (JacksonException | IllegalArgumentException e) {
            sessions.send(safe, error(request, HttpStatus.BAD_REQUEST.value(), "Malformed frame"));
        } catch (DataAccessException e) {
            log.warn("Database error handling a socket frame", e);
            sessions.send(safe, error(request, HttpStatus.SERVICE_UNAVAILABLE.value(), "Try again later"));
        }
    }

    private Object handle(WebSocketSession session, ClientFrame frame) {
        if (frame.type() == null || frame.conversationId() == null || frame.upToSequence() == null) {
            throw new IllegalArgumentException("type, conversationId and upToSequence are required");
        }
        long conversationId = Long.parseLong(frame.conversationId());
        long upTo = frame.upToSequence();
        return switch (frame.type()) {
            case "delivered" -> {
                CursorUpdate u = receipts.markDelivered(userId(session), deviceId(session), conversationId, upTo);
                yield new Ack("delivered", conversationId, u.value(), u.advanced(), null);
            }
            case "read" -> {
                ReadUpdate u = receipts.markRead(userId(session), deviceId(session), conversationId, upTo);
                yield new Ack("read", conversationId, u.value(), u.advanced(), u.unreadCount());
            }
            default -> throw new IllegalArgumentException("Unknown frame type " + frame.type());
        };
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        sessions.unregister(userId(session), session);
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) {
        log.debug("Socket {} transport error: {}", session.getId(), exception.getMessage());
    }

    private String error(String request, int status, String reason) {
        return json.writeValueAsString(new Frames.Error(request, status, reason));
    }

    private static long userId(WebSocketSession session) {
        return (Long) session.getAttributes().get(GatewayHandshakeInterceptor.USER_ID);
    }

    private static long deviceId(WebSocketSession session) {
        return (Long) session.getAttributes().get(GatewayHandshakeInterceptor.DEVICE_ID);
    }
}
