package az.facebook.dto.request;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

/** {@code peerId} is a string: Snowflake ids exceed JavaScript's 2^53 safe integer range. */
public record CreateDirectConversationRequest(
        @NotNull @Pattern(regexp = "^[1-9][0-9]{0,18}$", message = "must be a positive id")
        String peerId
) {
}
