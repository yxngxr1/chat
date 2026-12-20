package com.ssau.chat.security;

public interface TokenVerifier {
    ChatPrincipal access(String token);
}
