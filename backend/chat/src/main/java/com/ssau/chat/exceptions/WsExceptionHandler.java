package com.ssau.chat.exceptions;

import com.ssau.chat.dto.Message.WsMessageErrorResponse;
import com.ssau.chat.entity.MessageContent;
import com.ssau.chat.security.ChatPrincipal;
import jakarta.validation.ConstraintViolationException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.messaging.handler.annotation.MessageExceptionHandler;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.ControllerAdvice;

import java.security.Principal;

@Slf4j
@ControllerAdvice
@RequiredArgsConstructor
public class WsExceptionHandler {

    private final SimpMessagingTemplate messagingTemplate;

    @MessageExceptionHandler({ConstraintViolationException.class, MessageContent.Invalid.class})
    public void handleValidationException(Principal principal) {
        sendError(principal, "Ошибка валидации");
    }

    @MessageExceptionHandler(AccessDeniedException.class)
    public void handleAccessDeniedException(Principal principal) {
        log.warn("STOMP access denied");
        sendError(principal, "Ошибка доступа");
    }

    @MessageExceptionHandler(Exception.class)
    public void handleUnexpectedException(Exception error, Principal principal) {
        log.error("STOMP request failed: {}", error.getClass().getSimpleName());
        sendError(principal, "Ошибка обработки сообщения");
    }

    private void sendError(Principal principal, String error) {
        if (principal instanceof Authentication auth && auth.getPrincipal() instanceof ChatPrincipal actor) {
            messagingTemplate.convertAndSendToUser(actor.getName(), "/queue/messages", new WsMessageErrorResponse(error));
        }
    }
}
