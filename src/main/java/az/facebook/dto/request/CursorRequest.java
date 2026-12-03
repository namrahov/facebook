package az.facebook.dto.request;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

/** Cumulative acknowledgement: "everything up to and including this sequence". */
public record CursorRequest(
        @NotNull @Positive
        Long upToSequence
) {
}
