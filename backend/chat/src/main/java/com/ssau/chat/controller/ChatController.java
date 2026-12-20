package com.ssau.chat.controller;

import com.ssau.chat.dto.Chat.ChatCreateRequest;
import com.ssau.chat.dto.Chat.ChatDTO;
import com.ssau.chat.dto.Chat.ChatUpdateRequest;
import com.ssau.chat.dto.ChatUser.ChatUserCreateRequest;
import com.ssau.chat.dto.ChatUser.ChatUserCreateResponse;
import com.ssau.chat.dto.ChatUser.ChatUserDeleteRequest;
import com.ssau.chat.dto.ChatUser.ChatUserDeleteResponse;
import com.ssau.chat.security.ChatPrincipal;
import com.ssau.chat.service.ChatService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@Slf4j
@RestController
@RequestMapping("/api/chats")
@RequiredArgsConstructor
@Validated
@Tag(name = "Чаты", description = "API для управления чатами")
@SecurityRequirement(name = "bearerAuth")
public class ChatController {

    private final ChatService chatService;

    @Operation(summary = "Создание нового чата", description = "Создает новый чат с участниками")
    @PostMapping
    public ChatDTO createChat(
            @RequestBody @Valid ChatCreateRequest chatCreateRequest,
            @AuthenticationPrincipal ChatPrincipal actor) {
        return chatService.createChatWithUsers(chatCreateRequest, actor.id());
    }

    @Operation(summary = "Обновление чата", description = "Обновляет информацию о чате")
    @PutMapping("/{chatId}")
    public ChatDTO updateChat(
            @PathVariable Long chatId,
            @RequestBody @Valid ChatUpdateRequest chatUpdateRequest,
            @AuthenticationPrincipal ChatPrincipal actor) {
        log.debug("Updating chat with id: {}", chatId);
        return chatService.updateChat(chatId, chatUpdateRequest, actor.id());
    }

    @Operation(summary = "Удаление чата", description = "Удаляет чат по идентификатору")
    @DeleteMapping("/{chatId}")
    public void deleteChat(
            @PathVariable Long chatId,
            @AuthenticationPrincipal ChatPrincipal actor) {
        chatService.deleteChat(chatId, actor.id());
    }

    @Operation(summary = "Получить информацию о чате", description = "Возвращает информацию о чате по его идентификатору")
    @GetMapping("/{chatId}")
    public ChatDTO getChatById(
            @PathVariable Long chatId,
            @AuthenticationPrincipal ChatPrincipal actor) {
        return chatService.getChatById(chatId, actor.id());
    }

    @Operation(summary = "Получить список чатов", description = "Возвращает все чаты")
    @PreAuthorize("hasRole('ADMIN')")
    @GetMapping("/all")
    public List<ChatDTO> getAllChats() {
        return chatService.getAllChats();
    }

    @Operation(summary = "Получить чаты текущего пользователя", description = "Возвращает чаты, в которых участвует текущий пользователь")
    @GetMapping
    public List<ChatDTO> getAllChatsByUser(
            @AuthenticationPrincipal ChatPrincipal actor) {
        return chatService.getAllChatsByUser(actor.id());
    }

    @Operation(summary = "Добавление пользователя в чат", description = "Добавляет пользователя в чат")
    @PostMapping("/{chatId}/join")
    public ChatUserCreateResponse joinUserInChat(
            @PathVariable Long chatId,
            @RequestBody @Valid ChatUserCreateRequest chatUserCreateRequest,
            @AuthenticationPrincipal ChatPrincipal actor) {
        return chatService.addUsersToChat(chatId, chatUserCreateRequest, actor.id());
    }

    @Operation(summary = "Удаление пользователя из чата", description = "Удаляет пользователя из чата")
    @DeleteMapping("/{chatId}/leave")
    public ChatUserDeleteResponse leaveUserFromChat(
            @PathVariable Long chatId,
            @RequestBody @Valid ChatUserDeleteRequest chatUserDeleteRequest,
            @AuthenticationPrincipal ChatPrincipal actor) {
        return chatService.leaveUserFromChat(chatId, chatUserDeleteRequest, actor.id());
    }
}
