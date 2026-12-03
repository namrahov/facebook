package az.facebook.entity;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.Generated;

@Entity
@Table(name = "conversations")
public class ConversationEntity extends SnowflakeEntity {

    @Id
    private Long id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 10)
    private ConversationType type;

    @Column(length = 100, updatable = false)
    private String title;

    @Column(name = "direct_key", length = 41, updatable = false)
    private String directKey;

    /**
     * Sequence of the newest message. JPA never writes it: only {@code ConversationSequenceRepository} moves it,
     * with an atomic UPDATE, so a stale entity can never overwrite the counter.
     */
    @Column(name = "last_sequence", insertable = false, updatable = false)
    private long lastSequence;

    @Column(name = "created_by", nullable = false, updatable = false)
    private long createdBy;

    @Generated
    @Column(name = "created_at", insertable = false, updatable = false)
    private Instant createdAt;

    protected ConversationEntity() {
    }

    private ConversationEntity(long id, ConversationType type, String title, String directKey, long createdBy) {
        this.id = id;
        this.type = type;
        this.title = title;
        this.directKey = directKey;
        this.createdBy = createdBy;
    }

    public static ConversationEntity direct(long id, long createdBy, String directKey) {
        return new ConversationEntity(id, ConversationType.DIRECT, null, directKey, createdBy);
    }

    public static ConversationEntity group(long id, long createdBy, String title) {
        return new ConversationEntity(id, ConversationType.GROUP, title, null, createdBy);
    }

    @Override
    public Long getId() {
        return id;
    }

    public ConversationType getType() {
        return type;
    }

    public String getTitle() {
        return title;
    }

    public String getDirectKey() {
        return directKey;
    }

    public long getLastSequence() {
        return lastSequence;
    }

    public long getCreatedBy() {
        return createdBy;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
