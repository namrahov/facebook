package az.facebook.security;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * Development-only: trusts the {@value #HEADER} header, the id returned by {@code POST /api/devices}.
 * Like X-User-Id, a real deployment would take it from a validated token.
 */
@Component
public class HeaderCurrentDeviceProvider implements CurrentDeviceProvider {

    public static final String HEADER = "X-Device-Id";

    @Override
    public long requireDeviceId(HttpServletRequest request) {
        String value = request.getHeader(HEADER);
        if (value == null || value.isBlank()) {
            throw badRequest("Missing " + HEADER + " header");
        }
        long deviceId;
        try {
            deviceId = Long.parseLong(value.strip());
        } catch (NumberFormatException e) {
            throw badRequest("Invalid " + HEADER + " header");
        }
        if (deviceId <= 0) {
            throw badRequest("Invalid " + HEADER + " header");
        }
        return deviceId;
    }

    private static ResponseStatusException badRequest(String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }
}
