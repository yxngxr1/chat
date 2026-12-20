package com.ssau.chat.controller;

import com.ssau.chat.dto.Auth.LoginRequest;
import com.ssau.chat.dto.Auth.LoginResponse;
import com.ssau.chat.security.ChatPrincipal;
import com.ssau.chat.security.LegacyCredentials;
import com.ssau.chat.security.service.JwtService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@Profile("legacy-auth")
@RequestMapping("/api/auth")
@RequiredArgsConstructor
@Tag(name = "Аутентификация", description = "API для входа и обновления токена")
public class AuthController {
    private final LegacyCredentials credentials;
    private final JwtService tokens;

    @Operation(summary = "Получение токена", description = "Аутентифицирует пользователя и возвращает токен доступа")
    @PostMapping("/access_token")
    public LoginResponse login(@RequestBody @Valid LoginRequest loginRequest) {
        return tokens.tokens(credentials.authenticate(loginRequest.getUsername(), loginRequest.getPassword()));
    }

    @Operation(summary = "Обновление токена", description = "Обновляет токен доступа по refresh-токену")
    @PostMapping("/refresh_token")
    public LoginResponse refreshToken(@AuthenticationPrincipal ChatPrincipal actor) {
        return tokens.tokens(actor.id());
    }
}
