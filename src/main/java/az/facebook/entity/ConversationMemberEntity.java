package az.facebook.entity;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import org.springframework.data.domain.Persistable;

@Entity
@Table(name = "conversation_members")
public class ConversationMemberEntity implements Persistable<ConversationMemberId> {

    @EmbeddedId
    private ConversationMemberId id;

    @Column(name = "joined_at", insertable = false, updatable = false)
    private Instant joinedAt;

    /** The id is assigned up front, so without this save() would merge() (extra SELECT) instead of persist(). */
    @Transient
    private boolean isNew = true;

    protected ConversationMemberEntity() {
    }

    public ConversationMemberEntity(long conversationId, long userId) {
        this.id = new ConversationMemberId(conversationId, userId);
    }

    @PostPersist
    @PostLoad
    void markNotNew() {
        this.isNew = false;
    }

    @Override
    public ConversationMemberId getId() {
        return id;
    }

    @Override
    public boolean isNew() {
        return isNew;
    }

    public Instant getJoinedAt() {
        return joinedAt;
    }
}
