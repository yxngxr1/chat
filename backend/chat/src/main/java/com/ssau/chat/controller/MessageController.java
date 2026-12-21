package com.ssau.chat.controller;

import com.ssau.chat.dto.Message.*;
import com.ssau.chat.security.ChatPrincipal;
import com.ssau.chat.service.MessageService;
import com.ssau.chat.service.ReadService;
import org.springframework.http.HttpStatus;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.List;

import static com.ssau.chat.dto.ApiFormats.UTC_DATE_TIME;

@RestController
@RequestMapping("/api/messages")
@RequiredArgsConstructor
@Validated
@Tag(name = "Сообщения", description = "API для работы с сообщениями чатов")
@SecurityRequirement(name = "bearerAuth")
public class MessageController {

    private final MessageService messageService;
    private final ReadService readService;

    @Operation(summary = "Отметить просмотренное сообщение")
    @PutMapping("/chat/{chatId}/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void markRead(@PathVariable Long chatId, @Valid @RequestBody ReadAck request,
                         @AuthenticationPrincipal ChatPrincipal actor) {
        readService.markRead(chatId, request.messageId(), actor.id());
    }

    @Operation(summary = "Получить состояние прочтения участников чата")
    @GetMapping("/chat/{chatId}/receipts")
    public Receipts receipts(@PathVariable Long chatId, @AuthenticationPrincipal ChatPrincipal actor) {
        return readService.receipts(chatId, actor.id());
    }


    @Operation(summary = "Отправка сообщения", description = "Отправляет новое сообщение в чат")
    @PostMapping("/chat/{chatId}")
    public MessageDTO sendMessage(
            @PathVariable Long chatId,
            @Valid @RequestBody MessageCreateRequest messageCreateRequest,
            @AuthenticationPrincipal ChatPrincipal actor) {
        return messageService.sendMessage(chatId, messageCreateRequest.getContent(), actor.id());
    }

    @Operation(summary = "Обновление сообщения", description = "Обновляет сообщение в чате")
    @PutMapping("/chat/{chatId}/msg/{msgId}")
    public MessageDTO updateMessage(
            @PathVariable Long chatId,
            @PathVariable Long msgId,
            @Valid @RequestBody MessageUpdateRequest messageUpdateRequest,
            @AuthenticationPrincipal ChatPrincipal actor) {
        return messageService.updateMessage(chatId, msgId, messageUpdateRequest, actor.id());
    }

    @Operation(summary = "Получение всех сообщений чата", description = "Возвращает все сообщения для указанного чата")
    @GetMapping("/chat/{chatId}/all")
    public List<MessageDTO> getAllMessagesByChatId(
            @PathVariable Long chatId,
            @AuthenticationPrincipal ChatPrincipal actor) {
        return messageService.getMessagesByChat(chatId, actor.id());
    }

    @Operation(summary = "Порционная выдача сообщений чата", description = "Возвращает сообщения указанного чата по указанному времени")
    @GetMapping("/chat/{chatId}")
    public List<MessageDTO> getMessagesBefore(
            @PathVariable Long chatId,
            @Parameter(description = "Исключающая граница в UTC. Передайте sentAt последнего сообщения страницы без изменений.",
                    schema = @Schema(implementation = String.class, format = "date-time", pattern = UTC_DATE_TIME))
            @RequestParam(required = false) String localDateTime,
            @RequestParam(defaultValue = "100") int size,
            @AuthenticationPrincipal ChatPrincipal actor) {
        return messageService.getMessagesBefore(chatId, parseCursor(localDateTime), size, actor.id());
    }

    private static Instant parseCursor(String value) {
        if (value == null) return null;
        if (!value.matches(UTC_DATE_TIME)) throw new IllegalArgumentException("Invalid UTC cursor");
        try {
            return Instant.parse(value);
        } catch (DateTimeParseException ex) {
            throw new IllegalArgumentException("Invalid UTC cursor", ex);
        }
    }

    @Operation(summary = "Удаление сообщения", description = "Удаляет сообщение из чата")
    @DeleteMapping("/chat/{chatId}/msg/{msgId}")
    public void deleteMessage(
            @PathVariable Long chatId,
            @PathVariable Long msgId,
            @AuthenticationPrincipal ChatPrincipal actor) {
        messageService.deleteMessage(chatId, msgId, actor.id());
    }
}
