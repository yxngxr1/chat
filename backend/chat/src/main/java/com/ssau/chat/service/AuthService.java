package com.ssau.chat.service;

import com.ssau.chat.dto.Auth.LoginRequest;
import com.ssau.chat.dto.Auth.LoginResponse;
import com.ssau.chat.entity.UserEntity;
import com.ssau.chat.security.service.JwtService;
import io.jsonwebtoken.JwtException;
import lombok.RequiredArgsConstructor;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class AuthService {
    private final JwtService jwtService;
    private final AuthenticationManager authenticationManager;

    public LoginResponse authenticate(LoginRequest loginRequest) {
        var authentication = authenticationManager.authenticate(
                new UsernamePasswordAuthenticationToken(loginRequest.getUsername(), loginRequest.getPassword()));
        return tokens((UserEntity) authentication.getPrincipal());
    }

    public LoginResponse refreshToken(String authorization, UserEntity user) {
        if (user == null || authorization == null || !authorization.startsWith("Bearer ")) {
            throw new InsufficientAuthenticationException("Missing token");
        }
        try {
            if (!jwtService.validate(authorization.substring(7))) {
                throw new InsufficientAuthenticationException("Invalid token");
            }
        } catch (JwtException | IllegalArgumentException ex) {
            throw new InsufficientAuthenticationException("Invalid token");
        }
        return tokens(user);
    }

    private LoginResponse tokens(UserEntity user) {
        return new LoginResponse(jwtService.generateAccessToken(user), jwtService.generateRefreshToken(user));
    }
}
