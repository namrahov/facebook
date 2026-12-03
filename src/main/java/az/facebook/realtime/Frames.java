package az.facebook.realtime;

import az.facebook.dto.response.MessageResponse;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * The JSON frames on the WebSocket. Ids are strings (Snowflake ids overflow JavaScript numbers); sequences stay
 * numbers. Every server frame has a {@code type}, so the client can switch on it.
 */
public final class Frames {

    private Frames() {
    }

    // ---- client -> server ----

    /**
     * {@code {"type":"delivered"|"read","conversationId":"...","upToSequence":N}}: the same acknowledgements as
     * POST /delivered and /read, without a new HTTP request per message. The device is the socket's device.
     */
    public record ClientFrame(String type, String conversationId, Long upToSequence) {
    }

    // ---- server -> client ----

    /** First frame after connecting. The client then syncs what it missed (GET .../messages?afterSequence=N). */
    public record Hello(String type, String userId, String deviceId) {
        public Hello(long userId, long deviceId) {
            this("hello", String.valueOf(userId), String.valueOf(deviceId));
        }
    }

    /** A new message. The client places it by {@code message.sequence}; a gap means it missed one: sync. */
    public record Message(String type, String conversationId, MessageResponse message) {
        public Message(long conversationId, MessageResponse message) {
            this("message", String.valueOf(conversationId), message);
        }
    }

    /** One of {@code userId}'s devices has everything up to {@code upToSequence}: ✓✓ up to there. */
    public record Delivered(String type, String conversationId, String userId, String deviceId, long upToSequence) {
        public Delivered(long conversationId, long userId, long deviceId, long upToSequence) {
            this("delivered", String.valueOf(conversationId), String.valueOf(userId), String.valueOf(deviceId),
                    upToSequence);
        }
    }

    /**
     * {@code userId} has read up to {@code upToSequence}: blue ✓✓ up to there. {@code unreadCount} is only sent to
     * the reader's own devices (their new badge); other members never see someone else's unread count.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Read(String type, String conversationId, String userId, long upToSequence, Long unreadCount) {
        public Read(long conversationId, long userId, long upToSequence, Long unreadCount) {
            this("read", String.valueOf(conversationId), String.valueOf(userId), upToSequence, unreadCount);
        }
    }

    /** Reply to a client frame. {@code advanced=false}: a duplicate or older acknowledgement, nothing changed. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Ack(String type, String request, String conversationId, long upToSequence, boolean advanced,
                      Long unreadCount) {
        public Ack(String request, long conversationId, long upToSequence, boolean advanced, Long unreadCount) {
            this("ack", request, String.valueOf(conversationId), upToSequence, advanced, unreadCount);
        }
    }

    /** A client frame was rejected; same status codes as the REST API (400, 404, ...). */
    public record Error(String type, String request, int status, String message) {
        public Error(String request, int status, String message) {
            this("error", request, status, message);
        }
    }
}
