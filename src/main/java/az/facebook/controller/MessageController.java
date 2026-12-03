package az.facebook.controller;

import az.facebook.dto.request.SendMessageRequest;
import az.facebook.dto.response.CursorPageResponse;
import az.facebook.dto.response.MessageResponse;
import az.facebook.security.CurrentUser;
import az.facebook.service.MessageService;

import java.util.List;

import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/conversations/{conversationId}/messages")
public class MessageController {

    private final MessageService messages;

    public MessageController(MessageService messages) {
        this.messages = messages;
    }

    /** 201 when stored now, 200 when this was a retry of an already stored message (same id and sequence). */
    @PostMapping
    public ResponseEntity<MessageResponse> send(@CurrentUser long userId, @PathVariable long conversationId,
                                                @Valid @RequestBody SendMessageRequest request) {
        var result = messages.send(userId, conversationId, request.clientMessageId(), request.body());
        return ResponseEntity.status(result.duplicate() ? HttpStatus.OK : HttpStatus.CREATED)
                .body(MessageResponse.from(result.message()));
    }

    /** Messages with sequence > {@code afterSequence}, oldest first. Next page: afterSequence = last one received. */
    @GetMapping
    public List<MessageResponse> after(@CurrentUser long userId, @PathVariable long conversationId,
                                       @RequestParam(defaultValue = "0") long afterSequence,
                                       @RequestParam(defaultValue = "50") int limit) {
        return messages.after(userId, conversationId, afterSequence, limit).stream()
                .map(MessageResponse::from)
                .toList();
    }

    /**
     * History, newest first, with cursor pagination (scrolling up in a chat):
     * <pre>
     *   GET .../messages/history?size=20                → newest 20 + nextCursor
     *   GET .../messages/history?size=20&amp;cursor=eyJj... → the 20 before those + nextCursor
     *   ...                                              → last page: nextCursor null, hasNext false
     * </pre>
     * Messages that arrive while the user scrolls do not shift the pages.
     */
    @GetMapping("/history")
    public CursorPageResponse<MessageResponse> history(@CurrentUser long userId, @PathVariable long conversationId,
                                                       @RequestParam(required = false) String cursor,
                                                       @RequestParam(defaultValue = "20") int size) {
        var page = messages.history(userId, conversationId, cursor, size);
        return new CursorPageResponse<>(page.items(), page.nextCursor(), page.hasNext()).map(MessageResponse::from);
    }
}
