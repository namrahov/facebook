package az.facebook.security;

import jakarta.servlet.http.HttpServletRequest;

/**
 * Resolves which of the user's devices is making the request. Delivery is tracked per device. Like
 * {@link CurrentUserProvider}, business code does not depend on how this is done.
 */
public interface CurrentDeviceProvider {

    /** @throws org.springframework.web.server.ResponseStatusException with 400 if missing or malformed */
    long requireDeviceId(HttpServletRequest request);
}
