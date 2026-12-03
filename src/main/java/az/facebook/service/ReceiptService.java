package az.facebook.service;

import az.facebook.entity.ConversationEntity;
import az.facebook.event.DeliveredEvent;
import az.facebook.event.ReadEvent;
import az.facebook.repository.CursorRepository;
import az.facebook.repository.CursorRepository.CursorUpdate;
import az.facebook.repository.CursorRepository.MemberCursors;
import az.facebook.repository.CursorRepository.ReadState;
import az.facebook.repository.CursorRepository.ReadUpdate;

import java.util.List;
import java.util.Map;
import java.util.UUID;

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
    private final OutboxService outbox;
    private final TransactionTemplate tx;

    public ReceiptService(CursorRepository cursors, ConversationService conversations, DeviceService devices,
                          OutboxService outbox, TransactionTemplate tx) {
        this.cursors = cursors;
        this.conversations = conversations;
        this.devices = devices;
        this.outbox = outbox;
        this.tx = tx;
    }

    /**
     * DELIVERED: this device has stored every message of the conversation up to {@code upToSequence}.
     * A real move also tells the other members (the sender's ✓✓), through the outbox in the same transaction;
     * a duplicate or older ACK tells nobody.
     */
    public CursorUpdate markDelivered(long userId, long deviceId, long conversationId, long upToSequence) {
        devices.requireOwned(deviceId, userId);
        requireExistingSequence(conversations.get(conversationId, userId), upToSequence);
        return tx.execute(status -> {
            CursorUpdate update = cursors.advanceDelivered(deviceId, userId, conversationId, upToSequence);
            if (update.advanced()) {
                outbox.append(new DeliveredEvent(UUID.randomUUID(), conversationId,
                        conversations.memberIds(conversationId), userId, deviceId, update.value()));
            }
            return update;
        });
    }

    /**
     * READ: the user has seen everything up to {@code upToSequence}, on this device. A device can only show what
     * it has stored, so the device's delivery cursor moves too, in the same transaction. The unread count drops by
     * exactly the messages that became read; anything newer than {@code upToSequence} stays unread.
     * A real move is pushed to every member (blue ✓✓, and the new badge on the reader's other devices).
     */
    public ReadUpdate markRead(long userId, long deviceId, long conversationId, long upToSequence) {
        devices.requireOwned(deviceId, userId);
        requireExistingSequence(conversations.get(conversationId, userId), upToSequence);
        return tx.execute(status -> {
            cursors.advanceDelivered(deviceId, userId, conversationId, upToSequence);
            ReadUpdate update = cursors.advanceRead(userId, conversationId, upToSequence);
            if (update.advanced()) {
                outbox.append(new ReadEvent(UUID.randomUUID(), conversationId,
                        conversations.memberIds(conversationId), userId, update.value(), update.unreadCount()));
            }
            return update;
        });
    }

    /** Every member's cursors: what the sender's ticks are computed from. */
    public ReceiptsView receipts(long userId, long conversationId) {
        ConversationEntity conversation = conversations.get(conversationId, userId);
        return new ReceiptsView(conversationId, conversation.getLastSequence(), cursors.memberCursors(conversationId));
    }

    /** The caller's read cursor and unread count in one conversation. Membership is the caller's to check. */
    public ReadState readState(long userId, long conversationId) {
        return cursors.readState(userId, conversationId);
    }

    /** The caller's read state in every conversation that has one; missing means nothing unread. */
    public Map<Long, ReadState> readStates(long userId) {
        return cursors.readStates(userId);
    }

    /**
     * A message was stored: it is unread for everyone else, and its sender has seen the conversation up to it (so
     * the sender's read cursor moves and their unread count drops to what is left after it — 0, since nothing newer
     * can exist while the sending transaction holds the sequence lock).
     * Runs in the sending transaction: if the message rolls back, so does all of this.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void onNewMessage(long senderId, long conversationId, long sequence) {
        cursors.incrementUnread(conversationId, senderId);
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
