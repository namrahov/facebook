package az.facebook.dto.request;

import java.util.Set;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Member ids are strings (Snowflake ids exceed JavaScript's safe integer range). The creator is added automatically. */
public record CreateGroupRequest(
        @NotBlank @Size(max = 100)
        String title,
        @NotEmpty
        Set<@NotNull @Pattern(regexp = "^[1-9][0-9]{0,18}$", message = "must be a positive id") String> memberIds
) {
}
