package com.ssau.chat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ssau.chat.entity.UserEntity;
import com.ssau.chat.entity.enums.Role;
import com.ssau.chat.repository.UserRepository;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Tag("openapi")
@Testcontainers
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("contract")
class OpenApiExportTest {
    @Container
    static final PostgreSQLContainer<?> db = new PostgreSQLContainer<>("postgres:17.9");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", db::getJdbcUrl);
        registry.add("spring.datasource.username", db::getUsername);
        registry.add("spring.datasource.password", db::getPassword);
        registry.add("secure.jwt.secret_key", UUID.randomUUID()::toString);
        registry.add("security.jwt.access_token_expiration", () -> 300);
        registry.add("security.jwt.refresh_token_expiration", () -> 600);
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired Environment environment;
    @Autowired UserRepository users;

    private JsonNode request(MockHttpServletRequestBuilder request) throws Exception {
        byte[] response = mvc.perform(request.contentType(APPLICATION_JSON))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        return json.readTree(response);
    }

    @Test
    void exportPublicApiAndSamples() throws Exception {
        assertThat(environment.matchesProfiles("dev")).isFalse();
        JsonNode spec = request(get("http://localhost:8080/v3/api-docs"));
        assertThat(spec.path("paths").has("/api/createMockData")).isFalse();
        assertThat(spec.path("paths").has("/api/createMockMessages/{chatId}")).isFalse();

        // Capture actual JSON for schema validation, including null vs omitted fields.
        var samples = json.createObjectNode();
        var owner = users.save(UserEntity.builder().username("owner").email("owner@example.test")
                .password("unused").role(Role.ROLE_USER).build());
        var auth = user(owner);
        samples.set("getMe", request(get("/api/users/me").with(auth)));
        var chat = request(post("/api/chats").with(auth).content("""
                {"chatType":"SELF","userIds":[]}
                """));
        samples.set("createChat", chat);
        long chatId = chat.required("id").asLong();
        String chatPath = "/api/chats/{chatId}";
        request(put(chatPath, chatId).with(auth).content("{\"description\":\"keep\"}"));
        var renamed = request(put(chatPath, chatId).with(auth).content("{\"name\":\"saved\"}"));
        assertThat(renamed.required("description").textValue()).isEqualTo("keep");
        var cleared = request(put(chatPath, chatId).with(auth).content("{\"description\":null}"));
        assertThat(cleared.required("description").isNull()).isTrue();
        samples.set("updateChat", cleared);

        String path = "/api/messages/chat/{chatId}";
        var sent = request(post(path, chatId).with(auth).content("{\"content\":\"first\"}"));
        assertThat(sent.required("updateAt").isNull()).isTrue();
        samples.set("sendMessage", sent);
        samples.set("getMessagesBefore", request(get(path, chatId).with(auth)
                .param("localDateTime", sent.required("sentAt").textValue())));
        var edited = request(put(path + "/msg/{id}", chatId, sent.required("id").asLong())
                .with(auth).content("{\"content\":\"second\"}"));
        assertThat(edited.required("updateAt").isTextual()).isTrue();
        samples.set("updateMessage", edited);

        Path output = Path.of(System.getProperty("openapi.output"));
        Files.createDirectories(output.getParent());
        json.writeValue(output.toFile(), spec);
        json.writeValue(output.resolveSibling("samples.json").toFile(), samples);
    }
}
