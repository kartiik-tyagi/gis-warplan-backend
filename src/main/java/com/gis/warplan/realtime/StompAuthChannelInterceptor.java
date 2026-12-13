package com.gis.warplan.realtime;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.stereotype.Component;

import com.gis.warplan.repository.UserSessionRepository;
import com.gis.warplan.security.JwtService;
import com.gis.warplan.security.UserPrincipal;

@Component
public class StompAuthChannelInterceptor implements ChannelInterceptor {

    private final JwtService jwtService;
    private final UserSessionRepository sessions;

    public StompAuthChannelInterceptor(JwtService jwtService, UserSessionRepository sessions) {
        this.jwtService = jwtService;
        this.sessions = sessions;
    }

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        if (accessor == null) {
            return message;
        }
        if (StompCommand.CONNECT.equals(accessor.getCommand())) {
            String token = bearer(accessor);
            if (token == null) {
                Object handshake = accessor.getSessionAttributes() == null ? null
                        : accessor.getSessionAttributes().get("accessToken");
                token = handshake instanceof String text ? text : null;
            }
            Optional<UserPrincipal> principal = jwtService.parse(token);
            if (principal.isEmpty() || !sessionActive(principal.get())) {
                throw new IllegalArgumentException("Authentication is required.");
            }
            accessor.setUser(new StompUser(principal.get()));
        }
        if (StompCommand.SUBSCRIBE.equals(accessor.getCommand())) {
            String destination = accessor.getDestination();
            if (destination == null || !(destination.equals("/user/queue/events")
                    || destination.startsWith("/user/") && destination.endsWith("/queue/events"))) {
                throw new IllegalArgumentException("That destination is not allowed.");
            }
        }
        return message;
    }

    private static String bearer(StompHeaderAccessor accessor) {
        List<String> headers = accessor.getNativeHeader("Authorization");
        if (headers == null || headers.isEmpty()) {
            headers = accessor.getNativeHeader("authorization");
        }
        if (headers == null || headers.isEmpty()) {
            return null;
        }
        String value = headers.get(0);
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return trimmed.substring(7).trim();
        }
        return trimmed;
    }

    private boolean sessionActive(UserPrincipal principal) {
        if (principal.tokenId() == null) {
            return false;
        }
        return sessions.findBySessionTokenId(principal.tokenId())
                .filter(session -> session.getRevokedAt() == null)
                .filter(session -> session.getExpiresAt() != null && session.getExpiresAt().isAfter(Instant.now()))
                .isPresent();
    }
}
