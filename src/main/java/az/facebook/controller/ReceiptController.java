package az.facebook.controller;

import az.facebook.dto.request.CursorRequest;
import az.facebook.dto.response.CursorResponse;
import az.facebook.dto.response.ReadResponse;
import az.facebook.dto.response.ReceiptsResponse;
import az.facebook.security.CurrentDevice;
import az.facebook.security.CurrentUser;
import az.facebook.service.ReceiptService;

import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** DELIVERED and READ acknowledgements, and the receipts the sender's ticks are computed from. */
@RestController
@RequestMapping("/api/conversations/{conversationId}")
public class ReceiptController {

    private final ReceiptService receipts;

    public ReceiptController(ReceiptService receipts) {
        this.receipts = receipts;
    }

    /**
     * Sent by a device after it has stored the messages (not when the server pushed them): "I have everything up to
     * N". Repeating it, or sending an older N, changes nothing ({@code advanced=false}).
     */
    @PostMapping("/delivered")
    public CursorResponse delivered(@CurrentUser long userId, @CurrentDevice long deviceId,
                                    @PathVariable long conversationId, @Valid @RequestBody CursorRequest request) {
        return CursorResponse.from(conversationId,
                receipts.markDelivered(userId, deviceId, conversationId, request.upToSequence()));
    }

    /**
     * Sent when the user has seen the messages up to N on this device. Also counts as delivered to this device.
     * Returns the unread count left, which stays above 0 if newer messages arrived meanwhile.
     */
    @PostMapping("/read")
    public ReadResponse read(@CurrentUser long userId, @CurrentDevice long deviceId,
                             @PathVariable long conversationId, @Valid @RequestBody CursorRequest request) {
        return ReadResponse.from(conversationId,
                receipts.markRead(userId, deviceId, conversationId, request.upToSequence()));
    }

    @GetMapping("/receipts")
    public ReceiptsResponse receipts(@CurrentUser long userId, @PathVariable long conversationId) {
        return ReceiptsResponse.from(receipts.receipts(userId, conversationId));
    }
}
