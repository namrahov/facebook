package az.facebook.dto.response;

import az.facebook.repository.CursorRepository.ReadUpdate;

/**
 * Like {@link CursorResponse}, plus {@code unreadCount}: what is still unread after this read — the conversation's
 * new badge. It is not always 0: messages newer than {@code upToSequence} stay unread.
 */
public record ReadResponse(String conversationId, long upToSequence, boolean advanced, long unreadCount) {

    public static ReadResponse from(long conversationId, ReadUpdate update) {
        return new ReadResponse(String.valueOf(conversationId), update.value(), update.advanced(),
                update.unreadCount());
    }
}
