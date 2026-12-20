package com.ssau.chat.security;

import com.ssau.chat.repository.ProfileRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageHandler;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.ExecutorChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketSession;

import java.io.IOException;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;

@Component
@RequiredArgsConstructor
public class WsSecurityInterceptor implements ChannelInterceptor {
    private final TokenVerifier verifier;
    private final ProfileRepository profiles;
    private final ConcurrentHashMap<String, WebSocketSession> sockets = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, ChatPrincipal> actors = new ConcurrentHashMap<>();

    public void opened(WebSocketSession socket) {
        sockets.put(socket.getId(), socket);
    }

    public void closed(WebSocketSession socket) {
        sockets.remove(socket.getId(), socket);
        actors.remove(socket.getId());
    }

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        var headers = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        if (headers == null || headers.getCommand() == null) return message;
        String id = headers.getSessionId();
        if (id == null) throw new AccessDeniedException("Session required");
        try {
            switch (headers.getCommand()) {
                case CONNECT, STOMP -> {
                    String bearer = headers.getFirstNativeHeader("Authorization");
                    headers.removeNativeHeader("Authorization");
                    if (bearer == null || !bearer.startsWith("Bearer ")) throw denied();
                    var actor = verifier.access(bearer.substring(7));
                    if (!sockets.containsKey(id) || actors.putIfAbsent(id, actor) != null) throw denied();
                    headers.setUser(actor.authentication());
                }
                case SEND, SUBSCRIBE -> {
                    var actor = ChatPrincipal.from(headers.getUser());
                    if (!actor.equals(actors.get(id)) || !valid(actor)) throw denied();
                    if (headers.getCommand() == StompCommand.SEND) {
                        if (!"/app/chat".equals(headers.getDestination())) throw denied();
                    } else {
                        if (!("/user/" + actor.id() + "/queue/messages").equals(headers.getDestination())) throw denied();
                        headers.setDestination("/user/queue/messages");
                    }
                }
                case DISCONNECT -> actors.remove(id);
                case UNSUBSCRIBE, ACK, NACK -> { }
                default -> throw denied();
            }
            return message;
        } catch (RuntimeException refused) {
            close(id);
            throw denied();
        }
    }

    public ExecutorChannelInterceptor outbound() {
        return new ExecutorChannelInterceptor() {
            @Override
            public Message<?> beforeHandle(Message<?> message, MessageChannel channel, MessageHandler handler) {
                if (SimpMessageHeaderAccessor.getMessageType(message.getHeaders()) != SimpMessageType.MESSAGE) {
                    return message;
                }
                String id = SimpMessageHeaderAccessor.getSessionId(message.getHeaders());
                if (id == null) return null;
                if (valid(actors.get(id))) return message;
                close(id);
                return null;
            }
        };
    }

    private boolean valid(ChatPrincipal actor) {
        try {
            return actor != null && Instant.now().isBefore(actor.expiresAt()) && profiles.active(actor.id())
                    && Instant.now().isBefore(actor.expiresAt());
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    private void close(String id) {
        actors.remove(id);
        var socket = sockets.remove(id);
        if (socket != null) {
            try {
                socket.close(CloseStatus.POLICY_VIOLATION);
            } catch (IOException ignored) {
                // Both directions already reject this session.
            }
        }
    }

    private static AccessDeniedException denied() {
        return new AccessDeniedException("STOMP access denied");
    }
}
