package az.facebook.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** {@code name}: what the user sees in their device list, e.g. "iPhone", "Desktop". */
public record RegisterDeviceRequest(
        @NotBlank @Size(max = 50)
        String name
) {
}
