package com.ssau.chat.security;

import com.ssau.chat.entity.enums.Role;
import com.ssau.chat.repository.ProfileRepository;
import com.ssau.chat.service.ChatTime;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;

@EnableScheduling
@Configuration
@Profile("!legacy-auth")
@EnableConfigurationProperties(KeycloakSettings.class)
public class KeycloakSecurity {
    @Bean
    JwtDecoder decoder(KeycloakSettings config) {
        var decoder = NimbusJwtDecoder.withJwkSetUri(config.protocolUrl() + "/certs")
                .jwsAlgorithm(SignatureAlgorithm.RS256).build();
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                new JwtIssuerValidator(config.issuer()), new JwtTimestampValidator(Duration.ZERO)));
        return decoder;
    }

    @Bean
    TokenVerifier keycloakVerifier(JwtDecoder decoder, ProfileRepository profiles, ChatTime time) {
        return token -> {
            Jwt jwt = decoder.decode(token);
            if (jwt.getAudience() == null || !jwt.getAudience().contains("chat-api")
                    || !"chat-web".equals(jwt.getClaims().get("azp"))
                    || !"Bearer".equals(jwt.getClaims().get("typ"))
                    || jwt.getIssuedAt() == null || jwt.getExpiresAt() == null
                    || !time.now().isBefore(jwt.getExpiresAt()) || jwt.getIssuedAt().isAfter(time.now().plusSeconds(2))
                    || !jwt.getIssuedAt().isBefore(jwt.getExpiresAt())
                    || !(jwt.getClaims().get("realm_access") instanceof Map<?, ?> realm)
                    || !(realm.get("roles") instanceof List<?> roles) || !roles.contains("chat-user")) {
                throw new InvalidBearerTokenException("Invalid access token");
            }
            var identity = new ProfileRepository.Identity(jwt.getIssuer().toString(), required(jwt, "sub"),
                    jwt.getIssuedAt().getEpochSecond(), required(jwt, "preferred_username"), required(jwt, "email"));
            long id = profiles.resolve(identity, time.now());
            return new ChatPrincipal(id, roles.contains("chat-admin")
                    ? Set.of(Role.ROLE_USER, Role.ROLE_ADMIN) : Set.of(Role.ROLE_USER), jwt.getExpiresAt());
        };
    }

    private String required(Jwt jwt, String name) {
        if (jwt.getClaims().get(name) instanceof String value && !value.isBlank() && value.length() <= 255
                && value.indexOf(0) < 0) return value;
        throw new InvalidBearerTokenException("Invalid profile");
    }
}
