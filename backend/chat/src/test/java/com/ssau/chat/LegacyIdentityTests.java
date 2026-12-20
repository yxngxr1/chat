package com.ssau.chat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ActiveProfiles("legacy-auth")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
class LegacyIdentityTests extends PostgresTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @LocalServerPort int port;

    private JsonNode ok(MockHttpServletRequestBuilder request) throws Exception {
        return json.readTree(mvc.perform(request).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray());
    }

    private JsonNode create(String address) throws Exception {
        return ok(post("/api/users").contentType(APPLICATION_JSON).content("""
                {"username":"member","email":"%s@example.test","password":"random-fixture"}
                """.formatted(address)));
    }

    @Test
    void tokenPurposeAndUserIdSurviveReuseAndRemoval() throws Exception {
        var tokens = create("first");
        String access = tokens.required("accessToken").asText();
        String refresh = tokens.required("refreshToken").asText();
        String bearer = "Bearer " + access;
        String endpoint = "/api/auth/refresh_token";
        long id = ok(get("/api/users/me").header("Authorization", bearer)).required("id").asLong();
        mvc.perform(post(endpoint).header("Authorization", bearer))
                .andExpect(HttpProblemTests.problem(401, "authentication_required"));
        mvc.perform(get("/api/users/me").header("Authorization", "Bearer " + refresh))
                .andExpect(HttpProblemTests.problem(401, "authentication_required"));
        try (var socket = new StompProbe(port, refresh)) {
            socket.expectClosed();
        }
        var changed = ok(put("/api/users").header("Authorization", bearer).contentType(APPLICATION_JSON)
                .content("{\"username\":\"renamed\"}"));
        assertThat(changed.required("accessToken").asText()).isNotEqualTo(access);
        var other = create("second");
        String newOwner = "Bearer " + other.required("accessToken").asText();
        assertThat(ok(get("/api/users/me").header("Authorization", newOwner)).required("id").asLong()).isNotEqualTo(id);
        var current = ok(get("/api/users/me").header("Authorization", bearer));
        assertThat(current.required("id").asLong()).isEqualTo(id);
        assertThat(current.required("username").asText()).isEqualTo("renamed");
        ok(post(endpoint).header("Authorization", "Bearer " + refresh));
        try (var socket = new StompProbe(port, access)) {
            socket.subscribe(id);
            ok(delete("/api/users/me").header("Authorization", bearer));
            socket.publish(1, id);
            socket.expectClosed();
        }
        mvc.perform(post(endpoint).header("Authorization", "Bearer " + refresh))
                .andExpect(HttpProblemTests.problem(401, "authentication_required"));
        mvc.perform(get("/api/users/me").header("Authorization", bearer))
                .andExpect(HttpProblemTests.problem(401, "authentication_required"));
        assertThat(ok(get("/api/users").header("Authorization", newOwner))).hasSize(1);
        assertThat(ok(get("/api/users/search?query=renamed").header("Authorization", newOwner))).isEmpty();
    }
}
