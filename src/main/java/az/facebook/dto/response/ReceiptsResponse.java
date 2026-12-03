package az.facebook.dto.response;

import az.facebook.service.ReceiptService.ReceiptsView;

import java.util.List;

/**
 * How far every member has got. The sender's ticks for a message with sequence S:
 * READ by a member if {@code readUpTo >= S}, else DELIVERED if {@code deliveredUpTo >= S}, else SENT.
 */
public record ReceiptsResponse(String conversationId, long lastSequence, List<Member> members) {

    public record Member(String userId, long deliveredUpTo, long readUpTo) {
    }

    public static ReceiptsResponse from(ReceiptsView view) {
        return new ReceiptsResponse(String.valueOf(view.conversationId()), view.lastSequence(),
                view.members().stream()
                        .map(m -> new Member(String.valueOf(m.userId()), m.deliveredUpTo(), m.readUpTo()))
                        .toList());
    }
}
