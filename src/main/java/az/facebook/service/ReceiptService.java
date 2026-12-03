package az.facebook.service;

import az.facebook.entity.ConversationEntity;
import az.facebook.repository.CursorRepository;
import az.facebook.repository.CursorRepository.CursorUpdate;
import az.facebook.repository.CursorRepository.MemberCursors;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/**
 * The three message states, as cursors over the conversation's sequence:
 * <ul>
 *   <li><b>SENT</b> — the message row exists (MessageService). Nothing to store here.</li>
 *   <li><b>DELIVERED</b> — a device acknowledged it has stored everything up to N. Kept per device: each device
 *       syncs on its own, and the ACK comes from the device, not from the server having pushed it.</li>
 *   <li><b>READ</b> — the user has seen everything up to N. Kept per user: read on one device = read on all.</li>
 * </ul>
 * A message with sequence S is DELIVERED to a member when that member's furthest device is at S or beyond, and
 * READ when their read cursor is. Both are cumulative: "up to N" covers all earlier messages too.
 */
@Service
public class ReceiptService {

    public record ReceiptsView(long conversationId, long lastSequence, List<MemberCursors> members) {
    }

    private final CursorRepository cursors;
    private final ConversationService conversations;
    private final DeviceService devices;
    private final TransactionTemplate tx;

    public ReceiptService(CursorRepository cursors, ConversationService conversations, DeviceService devices,
                          TransactionTemplate tx) {
        this.cursors = cursors;
        this.conversations = conversations;
        this.devices = devices;
        this.tx = tx;
    }

    /** DELIVERED: this device has stored every message of the conversation up to {@code upToSequence}. */
    public CursorUpdate markDelivered(long userId, long deviceId, long conversationId, long upToSequence) {
        devices.requireOwned(deviceId, userId);
        requireExistingSequence(conversations.get(conversationId, userId), upToSequence);
        return cursors.advanceDelivered(deviceId, userId, conversationId, upToSequence);
    }

    /**
     * READ: the user has seen everything up to {@code upToSequence}, on this device. A device can only show what
     * it has stored, so the device's delivery cursor moves too, in the same transaction.
     */
    public CursorUpdate markRead(long userId, long deviceId, long conversationId, long upToSequence) {
        devices.requireOwned(deviceId, userId);
        requireExistingSequence(conversations.get(conversationId, userId), upToSequence);
        return tx.execute(status -> {
            cursors.advanceDelivered(deviceId, userId, conversationId, upToSequence);
            return cursors.advanceRead(userId, conversationId, upToSequence);
        });
    }

    /** Every member's cursors: what the sender's ticks are computed from. */
    public ReceiptsView receipts(long userId, long conversationId) {
        ConversationEntity conversation = conversations.get(conversationId, userId);
        return new ReceiptsView(conversationId, conversation.getLastSequence(), cursors.memberCursors(conversationId));
    }

    /**
     * Writing a message means having seen the conversation up to it, so the sender's own read cursor moves to it.
     * Runs in the sending transaction: if the message rolls back, so does this.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void onOwnMessage(long senderId, long conversationId, long sequence) {
        cursors.advanceRead(senderId, conversationId, sequence);
    }

    /**
     * A client can only acknowledge messages it has received, and those exist. Acknowledging a sequence the
     * conversation does not have yet is a client bug; capping it silently would hide the bug.
     */
    private static void requireExistingSequence(ConversationEntity conversation, long upToSequence) {
        if (upToSequence < 1 || upToSequence > conversation.getLastSequence()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "upToSequence must be between 1 and " + conversation.getLastSequence());
        }
    }
}
