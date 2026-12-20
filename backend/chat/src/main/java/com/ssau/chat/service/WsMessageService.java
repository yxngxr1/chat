package com.ssau.chat.service;

import com.ssau.chat.dto.Message.MessageDTO;
import com.ssau.chat.dto.Message.WsMessageCreateRequest;
import com.ssau.chat.dto.User.UserDTO;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Validator;
import lombok.RequiredArgsConstructor;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class WsMessageService {
    private final Validator validator;
    private final ChatUserService chatUserService;
    private final MessageService messageService;
    private final SimpMessagingTemplate messagingTemplate;

    public void processWebSocketMessage(WsMessageCreateRequest request, long actorId) {
        // Валидация входящего сообщения
        Set<ConstraintViolation<WsMessageCreateRequest>> violations = validator.validate(
                request
        );

        if (!violations.isEmpty()) {
            throw new ConstraintViolationException(violations);
        }

        MessageDTO messageDTO = messageService.sendMessage(request.getChatId(), request.getContent(), actorId);

        List<UserDTO> usersInChat = chatUserService.findAllUsersByChatId(request.getChatId());

        usersInChat.forEach(user -> {
            messagingTemplate.convertAndSendToUser(
                    String.valueOf(user.getId()), "/queue/messages", messageDTO
            );
        });
    }
}
