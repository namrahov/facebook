package az.facebook.entity;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * One row per logical message. Two identities with different jobs:
 * <ul>
 *   <li>{@code id} (Snowflake): globally unique, refers to the message from anywhere (events, links, edits).</li>
 *   <li>{@code sequence}: position inside its conversation, 1, 2, 3, ... with no gaps. This is the display order
 *       and what delivery/read cursors point at ("read up to 110").</li>
 * </ul>
 * Snowflake ids are only roughly time-ordered across servers, so ordering always uses {@code sequence}.
 * Insert-only: every column is fixed once written.
 */
@Entity
@Table(name = "messages")
public class MessageEntity extends SnowflakeEntity {

    @Id
    private Long id;

    @Column(name = "conversation_id", nullable = false, updatable = false)
    private long conversationId;

    @Column(nullable = false, updatable = false)
    private long sequence;

    @Column(name = "sender_id", nullable = false, updatable = false)
    private long senderId;

    @Column(name = "client_message_id", nullable = false, updatable = false)
    private UUID clientMessageId;

    @Column(nullable = false, updatable = false)
    private String body;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected MessageEntity() {
    }

    public MessageEntity(long id, long conversationId, long sequence, long senderId, UUID clientMessageId,
                         String body) {
        this.id = id;
        this.conversationId = conversationId;
        this.sequence = sequence;
        this.senderId = senderId;
        this.clientMessageId = clientMessageId;
        this.body = body;
        // Set here, not by a DB default, so it is known right after insert without reading the row back.
        this.createdAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    @Override
    public Long getId() {
        return id;
    }

    public long getConversationId() {
        return conversationId;
    }

    public long getSequence() {
        return sequence;
    }

    public long getSenderId() {
        return senderId;
    }

    public UUID getClientMessageId() {
        return clientMessageId;
    }

    public String getBody() {
        return body;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
