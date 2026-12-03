package az.facebook.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import az.facebook.IntegrationTest;
import az.facebook.entity.MessageEntity;
import az.facebook.service.MessageService.CursorPage;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Cursor (keyset) pagination of the message history, and why it beats OFFSET for a growing list. */
class CursorPaginationIT extends IntegrationTest {

    @Test
    void walksTheWholeHistoryNewestFirstWithoutGapsOrDuplicates() {
        long ali = newUser();
        long vuqar = newUser();
        long chat = newDirect(ali, vuqar);
        sendMany(ali, chat, 20);

        CursorPage<MessageEntity> first = messages.history(vuqar, chat, null, 7);
        CursorPage<MessageEntity> second = messages.history(vuqar, chat, first.nextCursor(), 7);
        CursorPage<MessageEntity> third = messages.history(vuqar, chat, second.nextCursor(), 7);

        assertThat(sequences(first)).containsExactly(20L, 19L, 18L, 17L, 16L, 15L, 14L);
        assertThat(sequences(second)).containsExactly(13L, 12L, 11L, 10L, 9L, 8L, 7L);
        assertThat(sequences(third)).containsExactly(6L, 5L, 4L, 3L, 2L, 1L);
        assertThat(first.hasNext()).isTrue();
        assertThat(second.hasNext()).isTrue();
        assertThat(third.hasNext()).isFalse();
        assertThat(third.nextCursor()).isNull();
    }

    @Test
    void fullLastPageKnowsItIsTheLast() {
        long ali = newUser();
        long vuqar = newUser();
        long chat = newDirect(ali, vuqar);
        sendMany(ali, chat, 14);

        CursorPage<MessageEntity> first = messages.history(vuqar, chat, null, 7);
        CursorPage<MessageEntity> second = messages.history(vuqar, chat, first.nextCursor(), 7);

        // Spring Data asked for size + 1 rows: only 7 came back, so there is no page 3 (no empty extra request).
        assertThat(sequences(second)).hasSize(7);
        assertThat(second.hasNext()).isFalse();
    }

    /**
     * The reason cursors exist. The user has loaded page 1 (20..14) and scrolls up while 5 new messages arrive.
     * OFFSET 7 now starts at the 8th newest row — 18 — and shows 18..14 a second time. The cursor says "older than
     * 14" and gets exactly 13..7.
     */
    @Test
    void newMessagesWhileScrollingDoNotShiftThePagesUnlikeOffset() {
        long ali = newUser();
        long vuqar = newUser();
        long chat = newDirect(ali, vuqar);
        sendMany(ali, chat, 20);
        CursorPage<MessageEntity> first = messages.history(vuqar, chat, null, 7);

        sendMany(ali, chat, 5); // 21..25 arrive meanwhile

        CursorPage<MessageEntity> second = messages.history(vuqar, chat, first.nextCursor(), 7);
        assertThat(sequences(second)).containsExactly(13L, 12L, 11L, 10L, 9L, 8L, 7L);

        List<Long> offsetSecondPage = jdbc.sql("""
                        SELECT sequence FROM messages WHERE conversation_id = :c
                        ORDER BY sequence DESC LIMIT 7 OFFSET 7
                        """)
                .param("c", chat)
                .query(Long.class)
                .list();
        assertThat(offsetSecondPage).containsExactly(18L, 17L, 16L, 15L, 14L, 13L, 12L); // 18..14 seen twice
    }

    @Test
    void theSameCursorAlwaysGivesTheSamePage() {
        long ali = newUser();
        long vuqar = newUser();
        long chat = newDirect(ali, vuqar);
        sendMany(ali, chat, 10);
        String cursor = messages.history(vuqar, chat, null, 4).nextCursor();

        // A retried request (lost response, double tap) is harmless: the cursor is a position, not a session.
        assertThat(sequences(messages.history(vuqar, chat, cursor, 4)))
                .isEqualTo(sequences(messages.history(vuqar, chat, cursor, 4)))
                .containsExactly(6L, 5L, 4L, 3L);
    }

    @Test
    void emptyConversationIsOneEmptyPage() {
        long ali = newUser();
        long vuqar = newUser();
        long chat = newDirect(ali, vuqar);

        CursorPage<MessageEntity> page = messages.history(vuqar, chat, null, 20);

        assertThat(page.items()).isEmpty();
        assertThat(page.hasNext()).isFalse();
    }

    @Test
    void sizeIsClamped() {
        long ali = newUser();
        long vuqar = newUser();
        long chat = newDirect(ali, vuqar);
        sendMany(ali, chat, 3);

        assertThat(messages.history(vuqar, chat, null, 0).items()).hasSize(1);
        assertThat(messages.history(vuqar, chat, null, 1_000).items()).hasSize(3);
    }

    @Test
    void cursorIsOpaqueButValidated() {
        long ali = newUser();
        long vuqar = newUser();
        long chat = newDirect(ali, vuqar);
        long otherChat = newDirect(ali, newUser());
        sendMany(ali, chat, 5);
        sendMany(ali, otherChat, 5);
        String cursor = messages.history(vuqar, chat, null, 2).nextCursor();

        // What is inside: {"c":<conversation>,"s":4,"i":<message id>} — readable, but only meaningful to the server.
        assertThat(new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8))
                .startsWith("{\"c\":" + chat + ",\"s\":4,");

        assertStatus(() -> messages.history(vuqar, chat, "not-a-cursor", 2), HttpStatus.BAD_REQUEST);
        assertStatus(() -> messages.history(vuqar, chat, encode("{\"c\":" + chat + ",\"s\":0,\"i\":1}"), 2),
                HttpStatus.BAD_REQUEST);
        // a cursor of one conversation cannot be used to page another
        assertStatus(() -> messages.history(ali, otherChat, cursor, 2), HttpStatus.BAD_REQUEST);
        // and outsiders get 404, cursor or not
        assertStatus(() -> messages.history(newUser(), chat, cursor, 2), HttpStatus.NOT_FOUND);
    }

    // ---- helpers ----

    private void sendMany(long sender, long conversationId, int count) {
        for (int i = 1; i <= count; i++) {
            send(sender, conversationId, "m" + i);
        }
    }

    private static List<Long> sequences(CursorPage<MessageEntity> page) {
        List<Long> result = new ArrayList<>();
        page.items().forEach(m -> result.add(m.getSequence()));
        return result;
    }

    private static String encode(String json) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(json.getBytes(StandardCharsets.UTF_8));
    }

    private static void assertStatus(Runnable call, HttpStatus status) {
        assertThatThrownBy(call::run)
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode()).isEqualTo(status));
    }
}
