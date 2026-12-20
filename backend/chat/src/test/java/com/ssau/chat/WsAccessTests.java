package com.ssau.chat;

import com.ssau.chat.dto.Message.WsMessageCreateRequest;
import com.ssau.chat.entity.UserEntity;
import com.ssau.chat.entity.enums.Role;
import com.ssau.chat.security.WsSecurityInterceptor;
import com.ssau.chat.service.ChatUserService;
import com.ssau.chat.service.MessageService;
import com.ssau.chat.service.WsMessageService;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.messaging.Message;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.security.access.AccessDeniedException;
import com.ssau.chat.repository.ProfileRepository;
import org.springframework.web.socket.WebSocketSession;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class WsAccessTests {
    private final UserEntity actor = UserEntity.builder().id(17L).username("member").role(Role.ROLE_USER).build();

    @ParameterizedTest
    @CsvSource({"SUBSCRIBE,/user/17/queue/messages,true", "SUBSCRIBE,/user/18/queue/messages,false",
            "SEND,/app/chat,true", "SEND,/user/17/queue/messages,false", "MESSAGE,/app/chat,false"})
    void checksClientDestination(StompCommand command, String destination, boolean allowed) {
        var profiles = mock(ProfileRepository.class);
        when(profiles.active(17L)).thenReturn(true);
        var interceptor = new WsSecurityInterceptor(token -> PostgresTest.principal(actor), profiles);
        var socket = mock(WebSocketSession.class);
        when(socket.getId()).thenReturn("session");
        interceptor.opened(socket);
        var connect = StompHeaderAccessor.create(StompCommand.CONNECT);
        connect.setSessionId("session");
        connect.setNativeHeader("Authorization", "Bearer test");
        connect.setLeaveMutable(true);
        interceptor.preSend(MessageBuilder.createMessage(new byte[0], connect.getMessageHeaders()), null);
        var headers = StompHeaderAccessor.create(command);
        headers.setUser(connect.getUser());
        headers.setSessionId("session");
        headers.setLeaveMutable(true);
        headers.setDestination(destination);
        Message<byte[]> frame = MessageBuilder.createMessage(new byte[0], headers.getMessageHeaders());
        if (allowed) {
            assertThat(interceptor.preSend(frame, null)).isSameAs(frame);
        } else {
            assertThatThrownBy(() -> interceptor.preSend(frame, null)).isInstanceOf(AccessDeniedException.class);
        }
    }

    @Test
    void senderComesFromTheSession() {
        var messages = mock(MessageService.class);
        var service = new WsMessageService(mock(Validator.class), mock(ChatUserService.class),
                messages, mock(SimpMessagingTemplate.class));
        var request = new WsMessageCreateRequest();
        request.setChatId(4L);
        request.setSenderId(18L);
        request.setContent("test");
        service.processWebSocketMessage(request, 17L);
        verify(messages).sendMessage(4L, "test", 17L);
    }
}
