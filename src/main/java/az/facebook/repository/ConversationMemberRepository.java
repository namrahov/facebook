package az.facebook.repository;

import az.facebook.entity.ConversationMemberEntity;
import az.facebook.entity.ConversationMemberId;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface ConversationMemberRepository extends JpaRepository<ConversationMemberEntity, ConversationMemberId> {

    @Query("SELECT m.id.userId FROM ConversationMemberEntity m WHERE m.id.conversationId = :conversationId ORDER BY m.id.userId")
    List<Long> findUserIds(long conversationId);
}
