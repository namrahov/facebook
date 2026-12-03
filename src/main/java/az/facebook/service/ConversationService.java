package az.facebook.service;

import az.facebook.entity.ConversationEntity;
import az.facebook.entity.ConversationMemberEntity;
import az.facebook.entity.ConversationMemberId;
import az.facebook.repository.ConversationMemberRepository;
import az.facebook.repository.ConversationRepository;
import az.facebook.util.SnowflakeIdGenerator;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

@Service
public class ConversationService {

    /** Messenger groups are capped at 250 people. */
    public static final int MAX_GROUP_MEMBERS = 250;

    private final ConversationRepository conversations;
    private final ConversationMemberRepository members;
    private final UserService users;
    private final SnowflakeIdGenerator ids;
    private final TransactionTemplate tx;

    public ConversationService(ConversationRepository conversations, ConversationMemberRepository members,
                               UserService users, SnowflakeIdGenerator ids, TransactionTemplate tx) {
        this.conversations = conversations;
        this.members = members;
        this.users = users;
        this.ids = ids;
        this.tx = tx;
    }

    /** Returns the existing 1-to-1 conversation between the two users, creating it on first use. */
    public ConversationEntity getOrCreateDirect(long userId, long peerId) {
        if (userId == peerId) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Cannot start a conversation with yourself");
        }
        users.requireAllExist(Set.of(userId, peerId));
        String directKey = Math.min(userId, peerId) + ":" + Math.max(userId, peerId);
        return conversations.findByDirectKey(directKey).orElseGet(() -> {
            try {
                return tx.execute(status -> {
                    ConversationEntity created = conversations.saveAndFlush(
                            ConversationEntity.direct(ids.nextId(), userId, directKey));
                    members.saveAll(List.of(new ConversationMemberEntity(created.getId(), userId),
                            new ConversationMemberEntity(created.getId(), peerId)));
                    return created;
                });
            } catch (DataIntegrityViolationException e) {
                // Both users opened the chat at the same moment and the other request created it first.
                return conversations.findByDirectKey(directKey).orElseThrow(() -> e);
            }
        });
    }

    public ConversationEntity createGroup(long creatorId, String title, Set<Long> memberIds) {
        Set<Long> all = new LinkedHashSet<>();
        all.add(creatorId);
        all.addAll(memberIds);
        if (all.size() < 2) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A group needs at least one other member");
        }
        if (all.size() > MAX_GROUP_MEMBERS) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "A group can have at most " + MAX_GROUP_MEMBERS + " members");
        }
        users.requireAllExist(all);
        return tx.execute(status -> {
            ConversationEntity created = conversations.saveAndFlush(
                    ConversationEntity.group(ids.nextId(), creatorId, title.strip()));
            members.saveAll(all.stream().map(id -> new ConversationMemberEntity(created.getId(), id)).toList());
            return created;
        });
    }

    public List<ConversationEntity> listForMember(long userId) {
        return conversations.findAllForMember(userId);
    }

    public ConversationEntity get(long conversationId, long userId) {
        requireMember(conversationId, userId);
        return conversations.findById(conversationId).orElseThrow(ConversationService::notFound);
    }

    public List<Long> memberIds(long conversationId) {
        return members.findUserIds(conversationId);
    }

    /** 404 for both "no such conversation" and "not a member", so outsiders cannot probe which ids exist. */
    public void requireMember(long conversationId, long userId) {
        if (!members.existsById(new ConversationMemberId(conversationId, userId))) {
            throw notFound();
        }
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Conversation not found");
    }
}
