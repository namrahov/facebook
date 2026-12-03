package az.facebook.dto.response;

import az.facebook.repository.CursorRepository.CursorUpdate;

/**
 * {@code upToSequence}: the cursor after the call — may be larger than requested if it was already further.
 * {@code advanced}: false for a duplicate or out-of-order acknowledgement, which changed nothing.
 */
public record CursorResponse(String conversationId, long upToSequence, boolean advanced) {

    public static CursorResponse from(long conversationId, CursorUpdate update) {
        return new CursorResponse(String.valueOf(conversationId), update.value(), update.advanced());
    }
}
