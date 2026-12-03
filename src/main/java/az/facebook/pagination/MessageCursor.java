package az.facebook.pagination;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.data.domain.KeysetScrollPosition;
import org.springframework.data.domain.ScrollPosition;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * The cursor of the message history: "the last message the client has seen", turned into a string.
 * <p>
 * A cursor is not a page number. It holds the sort key of the last row of the previous page, and the next page is
 * "rows after that key" — {@code WHERE sequence < :last ORDER BY sequence DESC LIMIT :size}. The database jumps
 * there through the index instead of reading and throwing away OFFSET rows.
 * <p>
 * Encoded as Base64URL(JSON), e.g. {@code {"c":42,"s":120,"i":9876}} → {@code eyJjIjo0Miwicy...}. Opaque on
 * purpose: clients must not build or edit cursors, so the server can change what is inside without breaking them.
 * It is not secret (anyone can decode Base64); every value is validated again, and it only works for its own
 * conversation.
 */
public final class MessageCursor {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DECODER = Base64.getUrlDecoder();

    /**
     * The JSON inside the token; short names keep it short.
     *
     * @param c conversation id: a cursor from another conversation is rejected
     * @param s sequence of the last message of the previous page (the sort key)
     * @param i its id: the tie-breaker Spring Data adds to every keyset sort (the primary key)
     */
    private record Token(long c, long s, long i) {
    }

    private MessageCursor() {
    }

    /** Turns the position Spring Data returns for the last row of a page into a token. */
    public static String encode(long conversationId, ScrollPosition position) {
        Map<String, ?> keys = ((KeysetScrollPosition) position).getKeys();
        long sequence = ((Number) keys.get("sequence")).longValue();
        long id = ((Number) keys.get("id")).longValue();
        byte[] json = JSON.writeValueAsBytes(new Token(conversationId, sequence, id));
        return ENCODER.encodeToString(json);
    }

    /**
     * Turns a client's token back into a position: "continue after this row". Anything that is not a token this
     * server made for this conversation is 400.
     */
    public static ScrollPosition decode(String cursor, long conversationId) {
        Token token;
        try {
            token = JSON.readValue(DECODER.decode(cursor), Token.class);
        } catch (IllegalArgumentException | JacksonException e) {
            throw invalid();
        }
        if (token.c() != conversationId || token.s() < 1 || token.i() < 1) {
            throw invalid();
        }
        Map<String, Object> keys = new LinkedHashMap<>();
        keys.put("sequence", token.s());
        keys.put("id", token.i());
        // forward = continue in the query's own sort direction (here: towards older messages)
        return ScrollPosition.forward(keys);
    }

    private static ResponseStatusException invalid() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid cursor");
    }
}
