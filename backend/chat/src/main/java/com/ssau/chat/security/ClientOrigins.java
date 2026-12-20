package com.ssau.chat.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public record ClientOrigins(@Value("${chat.client-origins:http://localhost:4200,http://127.0.0.1:4200,http://localhost:8081}") List<String> allowed) {
    public ClientOrigins {
        if (allowed.stream().anyMatch(origin -> origin.contains("*"))) {
            throw new IllegalArgumentException("Only explicit client origins are allowed");
        }
        allowed = List.copyOf(allowed);
    }
}
