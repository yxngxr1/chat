package com.ssau.chat.controller;

import com.ssau.chat.dto.Auth.LoginResponse;
import com.ssau.chat.dto.User.UserCreateRequest;
import com.ssau.chat.dto.User.UserUpdateRequest;
import com.ssau.chat.security.ChatPrincipal;
import com.ssau.chat.service.AuthService;
import com.ssau.chat.security.service.JwtService;
import org.springframework.context.annotation.Profile;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

@RestController
@Profile("legacy-auth")
@RequestMapping("/api/users")
@RequiredArgsConstructor
@Validated
@Tag(name = "Пользователи", description = "API для управления пользователями")
public class LegacyUserController {

    private final AuthService auth;
    private final JwtService tokens;

    @Operation(summary = "Создание нового пользователя", description = "Создает нового пользователя и возвращает ответ с токеном")
    @PostMapping
    public LoginResponse createUser(
            @RequestBody @Valid UserCreateRequest userCreateRequest) {
        return tokens.tokens(auth.createUser(userCreateRequest));
    }

    @Operation(summary = "Обновление данных пользователя", description = "Обновляет информацию о пользователе")
    @SecurityRequirement(name = "bearerAuth")
    @PutMapping
    public LoginResponse updateUser(
            @RequestBody @Valid UserUpdateRequest userUpdateRequest,
            @AuthenticationPrincipal ChatPrincipal actor) {
        return tokens.tokens(auth.updateUser(userUpdateRequest, actor.id()));
    }
}
