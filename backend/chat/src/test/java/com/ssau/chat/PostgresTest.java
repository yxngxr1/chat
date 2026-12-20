package com.ssau.chat;

import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Instant;
import java.util.UUID;
import java.util.Set;
import com.ssau.chat.entity.UserEntity;
import com.ssau.chat.security.ChatPrincipal;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;

@Testcontainers
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
public abstract class PostgresTest {
    static final Instant FIXTURE_TIME = Instant.parse("2026-01-01T00:00:00Z");

    static ChatPrincipal principal(UserEntity user) {
        return new ChatPrincipal(user.getId(), Set.of(user.getRole()), Instant.MAX);
    }

    static RequestPostProcessor user(UserEntity user) {
        return authentication(principal(user).authentication());
    }

    @Container
    static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:17.9");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("secure.jwt.secret_key", UUID.randomUUID()::toString);
        registry.add("security.jwt.access_token_expiration", () -> 300);
        registry.add("security.jwt.refresh_token_expiration", () -> 600);
    }
}
