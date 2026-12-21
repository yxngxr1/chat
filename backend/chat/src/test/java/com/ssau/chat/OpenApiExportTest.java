package com.ssau.chat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.ssau.chat.entity.UserEntity;
import com.ssau.chat.entity.enums.Role;
import com.ssau.chat.repository.UserRepository;
import com.ssau.chat.security.service.JwtService;
import com.ssau.chat.repository.ProfileRepository;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Tag("openapi")
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles({"contract", "legacy-auth"})
class OpenApiExportTest extends PostgresTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired Environment environment;
    @Autowired UserRepository users;
    @Autowired JwtService jwt;
    @MockitoSpyBean ProfileRepository profiles;

    private JsonNode request(MockHttpServletRequestBuilder request) throws Exception {
        byte[] response = mvc.perform(request.contentType(APPLICATION_JSON))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        return json.readTree(response);
    }

    private void sampleError(ArrayNode errors, String operation, MockHttpServletRequestBuilder request,
                             int status, String code) throws Exception {
        var response = mvc.perform(request.contentType(APPLICATION_JSON).accept(APPLICATION_JSON))
                .andExpect(HttpProblemTests.problem(status, code)).andReturn().getResponse();
        errors.addObject().put("operation", operation).put("status", response.getStatus())
                .put("contentType", response.getContentType())
                .set("body", json.readTree(response.getContentAsByteArray()));
    }

    @Test
    void exportPublicApiAndSamples() throws Exception {
        assertThat(environment.matchesProfiles("dev")).isFalse();
        JsonNode spec = request(get("http://localhost:8080/v3/api-docs"));
        assertThat(spec.path("paths").has("/api/createMockData")).isFalse();
        assertThat(spec.path("paths").has("/api/createMockMessages/{chatId}")).isFalse();

        // Capture actual JSON for schema validation, including null vs omitted fields.
        var samples = json.createObjectNode();
        var owner = users.save(UserEntity.builder().createdAt(FIXTURE_TIME).username("owner").email("owner@example.test")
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
        assertThat(request(get(path, chatId).with(auth)
                .param("localDateTime", sent.required("sentAt").textValue())).isEmpty()).isTrue();
        var history = request(get(path, chatId).with(auth));
        assertThat(history.get(0)).isEqualTo(sent);
        samples.set("getMessagesBefore", history);
        var edited = request(put(path + "/msg/{id}", chatId, sent.required("id").asLong())
                .with(auth).content("{\"content\":\"second\"}"));
        assertThat(edited.required("updateAt").isTextual()).isTrue();
        samples.set("updateMessage", edited);

        mvc.perform(put(path + "/read", chatId).with(auth).contentType(APPLICATION_JSON)
                .content("{\"messageId\":" + sent.required("id").asLong() + "}"))
                .andExpect(status().isNoContent());
        samples.set("receipts", request(get(path + "/receipts", chatId).with(auth)));

        var errors = samples.putArray("errors");
        sampleError(errors, "sendMessage", post(path, chatId).with(auth).content("{}"), 400, "invalid_request");
        sampleError(errors, "getMe", get("/api/users/me"), 401, "authentication_required");
        sampleError(errors, "login", post("/api/auth/access_token").content("""
                {"username":"absent","password":"private-marker"}
                """), 403, "invalid_credentials");
        sampleError(errors, "getAllChats", get("/api/chats/all").with(auth), 403, "access_denied");
        sampleError(errors, "getUserById", get("/api/users/{id}", Long.MAX_VALUE).with(auth), 404, "not_found");

        doThrow(new DataAccessResourceFailureException("private-marker"))
                .when(profiles).localRole(owner.getId());
        sampleError(errors, "getMe", get("/api/users/me")
                .header("Authorization", "Bearer " + jwt.tokens(owner.getId()).getAccessToken()), 500, "internal_error");

        Path output = Path.of(System.getProperty("openapi.output"));
        Files.createDirectories(output.getParent());
        json.writeValue(output.toFile(), spec);
        json.writeValue(output.resolveSibling("samples.json").toFile(), samples);
    }
}
