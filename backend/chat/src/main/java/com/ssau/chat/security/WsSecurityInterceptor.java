package com.ssau.chat.security;

import com.ssau.chat.entity.UserEntity;
import com.ssau.chat.security.service.JwtService;
import io.jsonwebtoken.JwtException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;

@Slf4j
@RequiredArgsConstructor
public class WsSecurityInterceptor implements ChannelInterceptor {

    private final JwtService jwtService;
    private final UserDetailsService userDetailsService;

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);

        if (accessor == null || accessor.getCommand() == null) {
            return message;
        }
        switch (accessor.getCommand()) {
            case CONNECT, STOMP -> authenticate(accessor);
            case SEND, SUBSCRIBE -> checkDestination(accessor);
            case UNSUBSCRIBE, DISCONNECT, ACK, NACK -> { }
            default -> throw new AccessDeniedException("Unsupported client command");
        }
        return message;
    }

    private void authenticate(StompHeaderAccessor accessor) {
        String authorizationHeader = accessor.getFirstNativeHeader("Authorization");

        if (authorizationHeader == null || !authorizationHeader.startsWith("Bearer ")) {
            log.warn("Missing or invalid Authorization header");
            throw new AccessDeniedException("Authorization header is missing or invalid");
        }

        String token = authorizationHeader.substring(7);
        String username;
        try {
            username = jwtService.extractUsername(token);
        } catch (JwtException | IllegalArgumentException e) {
            throw new AccessDeniedException("Invalid JWT token");
        }

        if (username == null) {
            log.warn("Invalid JWT token, username not found");
            throw new AccessDeniedException("Invalid JWT token");
        }

        UserDetails userDetails = userDetailsService.loadUserByUsername(username);
        UsernamePasswordAuthenticationToken authenticationToken =
                new UsernamePasswordAuthenticationToken(userDetails, null, userDetails.getAuthorities());

        accessor.setUser(authenticationToken);
    }

    private void checkDestination(StompHeaderAccessor accessor) {
        if (!(accessor.getUser() instanceof Authentication auth) || !auth.isAuthenticated()
                || !(auth.getPrincipal() instanceof UserEntity actor)) {
            throw new AccessDeniedException("Authentication required");
        }
        String allowed = accessor.getCommand() == StompCommand.SEND
                ? "/app/chat" : "/user/" + actor.getId() + "/queue/messages";
        if (!allowed.equals(accessor.getDestination())) {
            throw new AccessDeniedException("Destination not allowed");
        }
    }
}
