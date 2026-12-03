package az.facebook.controller;

import az.facebook.dto.request.CreateDirectConversationRequest;
import az.facebook.dto.request.CreateGroupRequest;
import az.facebook.dto.response.ConversationResponse;
import az.facebook.entity.ConversationEntity;
import az.facebook.repository.CursorRepository.ReadState;
import az.facebook.security.CurrentUser;
import az.facebook.service.ConversationService;
import az.facebook.service.ReceiptService;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/conversations")
public class ConversationController {

    private final ConversationService conversations;
    private final ReceiptService receipts;

    public ConversationController(ConversationService conversations, ReceiptService receipts) {
        this.conversations = conversations;
        this.receipts = receipts;
    }

    /** Opens the 1-to-1 chat with {@code peerId}; returns the existing one if the two already have a chat. */
    @PostMapping("/direct")
    public ConversationResponse direct(@CurrentUser long userId,
                                       @Valid @RequestBody CreateDirectConversationRequest request) {
        var conversation = conversations.getOrCreateDirect(userId, parseId(request.peerId()));
        return withMembers(userId, conversation);
    }

    @PostMapping("/groups")
    @ResponseStatus(HttpStatus.CREATED)
    public ConversationResponse group(@CurrentUser long userId, @Valid @RequestBody CreateGroupRequest request) {
        var memberIds = request.memberIds().stream().map(ConversationController::parseId).collect(Collectors.toSet());
        var conversation = conversations.createGroup(userId, request.title(), memberIds);
        return withMembers(userId, conversation);
    }

    /**
     * The caller's conversations, newest first, each with the caller's unread badge. Two queries whatever the
     * number of conversations: the badges come from the materialized unread counts, not from counting messages.
     */
    @GetMapping
    public List<ConversationResponse> mine(@CurrentUser long userId) {
        Map<Long, ReadState> reads = receipts.readStates(userId);
        return conversations.listForMember(userId).stream()
                .map(c -> ConversationResponse.from(c, reads.getOrDefault(c.getId(), ReadState.NONE)))
                .toList();
    }

    @GetMapping("/{conversationId}")
    public ConversationResponse get(@CurrentUser long userId, @PathVariable long conversationId) {
        return withMembers(userId, conversations.get(conversationId, userId));
    }

    private ConversationResponse withMembers(long userId, ConversationEntity conversation) {
        return ConversationResponse.from(conversation, receipts.readState(userId, conversation.getId()),
                conversations.memberIds(conversation.getId()));
    }

    /** The pattern allows 19 digits, a few of which overflow a long. */
    private static long parseId(String id) {
        try {
            return Long.parseLong(id);
        } catch (NumberFormatException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid user id: " + id);
        }
    }
}
