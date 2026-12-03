package az.facebook.entity;

import java.io.Serializable;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

@Embeddable
public record ConversationMemberId(
        @Column(name = "conversation_id") long conversationId,
        @Column(name = "user_id") long userId) implements Serializable {
}
