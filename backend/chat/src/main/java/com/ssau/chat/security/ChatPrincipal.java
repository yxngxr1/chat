package com.ssau.chat.security;

import com.ssau.chat.entity.enums.Role;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.security.Principal;
import java.time.Instant;
import java.util.Set;

public record ChatPrincipal(long id, Set<Role> roles, Instant expiresAt) implements Principal {
    public ChatPrincipal {
        roles = Set.copyOf(roles);
    }

    @Override
    public String getName() {
        return Long.toString(id);
    }

    public Authentication authentication() {
        return UsernamePasswordAuthenticationToken.authenticated(this, null, roles.stream()
                .map(role -> new SimpleGrantedAuthority(role.name())).toList());
    }

    public static ChatPrincipal from(Principal principal) {
        if (principal instanceof Authentication auth && auth.isAuthenticated()
                && auth.getPrincipal() instanceof ChatPrincipal actor) return actor;
        throw new org.springframework.security.access.AccessDeniedException("Authentication required");
    }
}
