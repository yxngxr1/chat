package com.ssau.chat.service;

import com.ssau.chat.dto.Message.MessageDTO;
import com.ssau.chat.dto.Message.WsMessageCreateRequest;
import com.ssau.chat.dto.User.UserDTO;
import com.ssau.chat.entity.UserEntity;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Validator;
import lombok.RequiredArgsConstructor;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;

import java.security.Principal;
import java.util.List;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class WsMessageService {
    private final Validator validator;
    private final ChatUserService chatUserService;
    private final MessageService messageService;
    private final SimpMessagingTemplate messagingTemplate;

    public void processWebSocketMessage(WsMessageCreateRequest request, Principal principal) {
        // Валидация входящего сообщения
        Set<ConstraintViolation<WsMessageCreateRequest>> violations = validator.validate(
                request
        );

        if (!violations.isEmpty()) {
            throw new ConstraintViolationException(violations);
        }

        if (!(principal instanceof Authentication auth) || !(auth.getPrincipal() instanceof UserEntity actor)) {
            throw new AccessDeniedException("Authentication required");
        }
        MessageDTO messageDTO = messageService.sendMessage(request.getChatId(), request.getContent(), actor);

        List<UserDTO> usersInChat = chatUserService.findAllUsersByChatId(request.getChatId());

        usersInChat.forEach(user -> {
            messagingTemplate.convertAndSendToUser(
                    String.valueOf(user.getId()), "/queue/messages", messageDTO
            );
        });
    }
}
