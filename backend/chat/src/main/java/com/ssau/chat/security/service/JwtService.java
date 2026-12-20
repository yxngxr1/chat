package com.ssau.chat.security.service;

import com.ssau.chat.dto.Auth.LoginResponse;
import com.ssau.chat.repository.ProfileRepository;
import com.ssau.chat.security.ChatPrincipal;
import com.ssau.chat.security.TokenVerifier;
import io.jsonwebtoken.*;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.Key;
import java.time.Instant;
import java.util.Date;
import java.util.Set;
import java.util.UUID;

@Service
@Profile("legacy-auth")
public class JwtService implements TokenVerifier {
    private final ProfileRepository profiles;
    private final Key key;
    private final long accessTtl;
    private final long refreshTtl;

    public JwtService(ProfileRepository profiles, @Value("${secure.jwt.secret_key}") String secret,
                      @Value("${security.jwt.access_token_expiration}") long accessTtl,
                      @Value("${security.jwt.refresh_token_expiration}") long refreshTtl) {
        this.profiles = profiles;
        this.key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        this.accessTtl = accessTtl;
        this.refreshTtl = refreshTtl;
    }

    public LoginResponse tokens(long id) {
        return new LoginResponse(issue(id, "access", accessTtl), issue(id, "refresh", refreshTtl));
    }

    private String issue(long id, String type, long seconds) {
        Instant now = Instant.now();
        return Jwts.builder().setIssuer("chat-local-v2").setAudience("chat-api").setSubject(Long.toString(id))
                .setId(UUID.randomUUID().toString()).claim("id", id).claim("type", type)
                .setIssuedAt(Date.from(now)).setExpiration(Date.from(now.plusSeconds(seconds)))
                .signWith(key, SignatureAlgorithm.HS256).compact();
    }

    @Override
    public ChatPrincipal access(String token) {
        return verify(token, "access");
    }

    public ChatPrincipal refresh(String token) {
        return verify(token, "refresh");
    }

    private ChatPrincipal verify(String token, String type) {
        try {
            var signed = Jwts.parserBuilder().setSigningKey(key).requireIssuer("chat-local-v2")
                    .requireAudience("chat-api").require("type", type).build().parseClaimsJws(token);
            Claims claims = signed.getBody();
            long id = Long.parseLong(claims.getSubject());
            if (!"HS256".equals(signed.getHeader().getAlgorithm()) || !Long.valueOf(id).equals(claims.get("id", Long.class))
                    || claims.getExpiration() == null || !Instant.now().isBefore(claims.getExpiration().toInstant())) {
                throw new InvalidBearerTokenException("Invalid credentials");
            }
            return new ChatPrincipal(id, Set.of(profiles.localRole(id)), claims.getExpiration().toInstant());
        } catch (JwtException | IllegalArgumentException error) {
            throw new InvalidBearerTokenException("Invalid credentials");
        }
    }
}
