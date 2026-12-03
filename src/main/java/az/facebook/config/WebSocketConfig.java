package az.facebook.config;

import az.facebook.realtime.GatewayHandshakeInterceptor;
import az.facebook.realtime.GatewayWebSocketHandler;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

/** Plain WebSocket (no STOMP): one JSON frame per event, see Frames. */
@Configuration
@EnableWebSocket
public class WebSocketConfig implements WebSocketConfigurer {

    public static final String PATH = "/ws";

    private final GatewayWebSocketHandler handler;
    private final GatewayHandshakeInterceptor handshake;

    public WebSocketConfig(GatewayWebSocketHandler handler, GatewayHandshakeInterceptor handshake) {
        this.handler = handler;
        this.handshake = handshake;
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        // Any origin: development only, so the demo page and local tools can connect.
        registry.addHandler(handler, PATH).addInterceptors(handshake).setAllowedOriginPatterns("*");
    }
}
