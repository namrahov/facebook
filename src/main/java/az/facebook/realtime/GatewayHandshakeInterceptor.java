package az.facebook.realtime;

import az.facebook.security.HeaderCurrentDeviceProvider;
import az.facebook.security.HeaderCurrentUserProvider;
import az.facebook.service.DeviceService;

import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * Development-only authentication of the WebSocket handshake, same trust model as the REST API: the user and device
 * come from the X-User-Id / X-Device-Id headers, or from {@code ?userId=&deviceId=} because a browser's WebSocket
 * API cannot set headers. A real deployment would validate a token here instead.
 * <p>
 * The device must belong to the user (404 otherwise, as in REST): the socket acknowledges deliveries in its name.
 */
@Component
public class GatewayHandshakeInterceptor implements HandshakeInterceptor {

    static final String USER_ID = "userId";
    static final String DEVICE_ID = "deviceId";

    private final DeviceService devices;

    public GatewayHandshakeInterceptor(DeviceService devices) {
        this.devices = devices;
    }

    @Override
    public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler handler,
                                   Map<String, Object> attributes) {
        var query = UriComponentsBuilder.fromUri(request.getURI()).build().getQueryParams();
        Long userId = parse(request.getHeaders().getFirst(HeaderCurrentUserProvider.HEADER), query.getFirst(USER_ID));
        if (userId == null) {
            response.setStatusCode(HttpStatus.UNAUTHORIZED);
            return false;
        }
        Long deviceId = parse(request.getHeaders().getFirst(HeaderCurrentDeviceProvider.HEADER),
                query.getFirst(DEVICE_ID));
        if (deviceId == null) {
            response.setStatusCode(HttpStatus.BAD_REQUEST);
            return false;
        }
        try {
            devices.requireOwned(deviceId, userId);
        } catch (ResponseStatusException e) {
            response.setStatusCode(e.getStatusCode());
            return false;
        }
        attributes.put(USER_ID, userId);
        attributes.put(DEVICE_ID, deviceId);
        return true;
    }

    @Override
    public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler handler,
                               Exception exception) {
    }

    /** Header first, then query parameter; a positive long or null. */
    private static Long parse(String header, String queryParam) {
        String value = header != null && !header.isBlank() ? header : queryParam;
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            long id = Long.parseLong(value.strip());
            return id > 0 ? id : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
