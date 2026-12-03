package az.facebook.controller;

import az.facebook.dto.request.CreateDirectConversationRequest;
import az.facebook.dto.request.CreateGroupRequest;
import az.facebook.dto.response.ConversationResponse;
import az.facebook.security.CurrentUser;
import az.facebook.service.ConversationService;

import java.util.List;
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

    public ConversationController(ConversationService conversations) {
        this.conversations = conversations;
    }

    /** Opens the 1-to-1 chat with {@code peerId}; returns the existing one if the two already have a chat. */
    @PostMapping("/direct")
    public ConversationResponse direct(@CurrentUser long userId,
                                       @Valid @RequestBody CreateDirectConversationRequest request) {
        var conversation = conversations.getOrCreateDirect(userId, parseId(request.peerId()));
        return ConversationResponse.from(conversation, conversations.memberIds(conversation.getId()));
    }

    @PostMapping("/groups")
    @ResponseStatus(HttpStatus.CREATED)
    public ConversationResponse group(@CurrentUser long userId, @Valid @RequestBody CreateGroupRequest request) {
        var memberIds = request.memberIds().stream().map(ConversationController::parseId).collect(Collectors.toSet());
        var conversation = conversations.createGroup(userId, request.title(), memberIds);
        return ConversationResponse.from(conversation, conversations.memberIds(conversation.getId()));
    }

    /** The caller's conversations, newest first. */
    @GetMapping
    public List<ConversationResponse> mine(@CurrentUser long userId) {
        return conversations.listForMember(userId).stream().map(ConversationResponse::from).toList();
    }

    @GetMapping("/{conversationId}")
    public ConversationResponse get(@CurrentUser long userId, @PathVariable long conversationId) {
        var conversation = conversations.get(conversationId, userId);
        return ConversationResponse.from(conversation, conversations.memberIds(conversationId));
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
