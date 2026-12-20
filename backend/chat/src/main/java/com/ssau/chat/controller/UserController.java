package com.ssau.chat.controller;

import com.ssau.chat.dto.User.UserDTO;
import com.ssau.chat.security.ChatPrincipal;
import com.ssau.chat.service.UserService;
import com.ssau.chat.service.AccountDeletion;
import com.ssau.chat.entity.enums.Role;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/users")
@RequiredArgsConstructor
@Validated
@Tag(name = "Пользователи", description = "API для управления пользователями")
public class UserController {

    private final UserService userService;

    private final AccountDeletion deletion;

    @Operation(summary = "Удаление пользователя", description = "Удаляет пользователя по ID")
    @SecurityRequirement(name = "bearerAuth")
    @PreAuthorize("hasRole('ADMIN')")
    @DeleteMapping("/{userId}")
    public void deleteUser(
            @PathVariable Long userId, @AuthenticationPrincipal ChatPrincipal actor) {
        deletion.delete(actor.id(), actor.roles().contains(Role.ROLE_ADMIN), userId);
    }

    @Operation(summary = "Удаление пользователя (себя)", description = "Удаляет пользователя по контексту")
    @SecurityRequirement(name = "bearerAuth")
    @DeleteMapping("/me")
    public void deleteUser(
            @AuthenticationPrincipal ChatPrincipal actor) {
        deletion.delete(actor.id(), false, actor.id());
    }

    @Operation(summary = "Получение информации о пользователе", description = "Возвращает информацию о пользователе по его ID")
    @SecurityRequirement(name = "bearerAuth")
    @GetMapping("/{userId}")
    public UserDTO getUserById(
            @PathVariable Long userId) {
        return userService.getUserById(userId);
    }

    @Operation(summary = "Получение информации о себе", description = "Возвращает информацию о пользователе по его токену")
    @SecurityRequirement(name = "bearerAuth")
    @GetMapping("/me")
    public UserDTO getMe(
            @AuthenticationPrincipal ChatPrincipal actor) {
        return userService.getUserById(actor.id());
    }

    @Operation(summary = "Получение всех пользователей", description = "Возвращает список всех пользователей")
    @SecurityRequirement(name = "bearerAuth")
    @GetMapping
    public List<UserDTO> getAllUsers() {
        return userService.getAllUsers();
    }

    @Operation( summary = "Поиск пользователей по имени", description = "Выполняет поиск пользователей, чьё имя содержит указанную подстроку (без учёта регистра)")
    @GetMapping("/search")
    public List<UserDTO> searchUsers(
            @Parameter(description = "Подстрока имени пользователя для поиска", example = "uti")
            @RequestParam("query") String query
    ) {
        return userService.searchUsers(query);
    }

    @Operation(summary = "Получить список пользователей чата", description = "Возвращает список пользователей, которые состоят в чате")
    @SecurityRequirement(name = "bearerAuth")
    @GetMapping("/chat/{chatId}")
    public List<UserDTO> getUsersByChatId(
            @PathVariable Long chatId,
            @AuthenticationPrincipal ChatPrincipal actor) {
        return userService.getAllUsersByChatId(chatId, actor.id());
    }

    @Operation(summary = "Получить мою роль", description = "Возвращает роль пользователя в системе")
    @SecurityRequirement(name = "bearerAuth")
    @GetMapping("/my_role")
    public List<String> getUserRoles(
            @AuthenticationPrincipal ChatPrincipal actor) {
        return actor.roles()
                .stream()
                .map(Role::name)
                .collect(Collectors.toList());
    }
}
