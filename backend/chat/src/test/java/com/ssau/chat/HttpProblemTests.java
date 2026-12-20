package com.ssau.chat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ssau.chat.entity.UserEntity;
import com.ssau.chat.entity.enums.Role;
import com.ssau.chat.repository.UserRepository;
import com.ssau.chat.security.service.JwtService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultMatcher;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.HttpHeaders.*;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.http.MediaType.APPLICATION_PROBLEM_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@org.springframework.test.context.ActiveProfiles("legacy-auth")
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class HttpProblemTests extends PostgresTest {
    @Autowired MockMvc mvc;
    @Autowired JwtService jwt;
    @Autowired UserRepository users;
    @Autowired PasswordEncoder encoder;
    @Autowired ObjectMapper json;

    static ResultMatcher problem(int expected, String code) {
        return result -> {
            status().is(expected).match(result);
            content().contentTypeCompatibleWith(APPLICATION_PROBLEM_JSON).match(result);
            var response = result.getResponse();
            var body = new ObjectMapper().readTree(response.getContentAsByteArray());
            assertThat(body.size()).isEqualTo(4);
            assertThat(body.required("type").textValue()).isEqualTo("/problems/" + code);
            assertThat(body.required("code").textValue()).isEqualTo(code);
            assertThat(body.required("status").isInt()).isTrue();
            assertThat(body.required("status").intValue()).isEqualTo(expected);
            assertThat(body.required("title").textValue()).isNotBlank()
                    .doesNotContain("private-marker", "Exception", "reject_member", "chat_user", "Bearer");
            if (expected == 401) header().string(WWW_AUTHENTICATE, "Bearer").match(result);
        };
    }

    @Test
    void rejectsMissingInvalidAndOrphanedCredentials() throws Exception {
        var missing = UserEntity.builder().id(100L).username("private-marker").role(Role.ROLE_USER).build();
        mvc.perform(get("/api/users/me")).andExpect(problem(401, "authentication_required"));
        for (String token : new String[]{"private-marker", jwt.tokens(missing.getId()).getAccessToken()}) {
            mvc.perform(get("/api/users/me").header(AUTHORIZATION, "Bearer " + token).accept(APPLICATION_JSON))
                    .andExpect(problem(401, "authentication_required"));
        }
        mvc.perform(post("/api/auth/refresh_token")).andExpect(problem(401, "authentication_required"));
    }

    @Test
    void sameFailureForUnknownNameAndWrongPasswordAndValidTokensStillWork() throws Exception {
        users.save(UserEntity.builder().createdAt(FIXTURE_TIME).username("existing").password(encoder.encode("correct-password"))
                .email("existing@example.test").role(Role.ROLE_USER).build());
        String login = "/api/auth/access_token";
        String request = "{\"username\":\"%s\",\"password\":\"%s\"}";
        byte[] previous = null;
        for (String name : new String[]{"existing", "private-marker"}) {
            byte[] body = mvc.perform(post(login).contentType(APPLICATION_JSON).accept(APPLICATION_JSON)
                            .content(request.formatted(name, "private-marker")))
                    .andExpect(problem(403, "invalid_credentials")).andReturn().getResponse().getContentAsByteArray();
            if (previous != null) assertThat(body).isEqualTo(previous);
            previous = body;
        }
        var result = mvc.perform(post(login).contentType(APPLICATION_JSON)
                        .content(request.formatted("existing", "correct-password")))
                .andExpect(status().isOk()).andReturn().getResponse();
        var refresh = json.readTree(result.getContentAsByteArray()).required("refreshToken").textValue();
        mvc.perform(post("/api/auth/refresh_token").header(AUTHORIZATION, "Bearer " + refresh))
                .andExpect(status().isOk()).andExpect(jsonPath("$.accessToken").isNotEmpty());
    }

    @Test
    void mapsBindingValidationAndAccessFailuresWithLegacyAccept() throws Exception {
        var actor = user(UserEntity.builder().id(42L).username("member").role(Role.ROLE_USER).build());
        for (String body : new String[]{"{private-marker", "{}"}) {
            mvc.perform(post("/api/auth/access_token").contentType(APPLICATION_JSON).accept(APPLICATION_JSON)
                    .content(body)).andExpect(problem(400, "invalid_request"));
        }
        for (String path : new String[]{"/api/users/private-marker", "/api/users/search",
                "/api/messages/chat/1?size=private-marker"}) {
            mvc.perform(get(path).with(actor)).andExpect(problem(400, "invalid_request"));
        }
        mvc.perform(get("/api/chats/all").with(actor)).andExpect(problem(403, "access_denied"));
        mvc.perform(get("/api/chats/42").with(actor)).andExpect(problem(403, "access_denied"));
        mvc.perform(get("/api/users/9223372036854775807").with(actor)).andExpect(problem(404, "not_found"));
        mvc.perform(get("/api/private-marker").with(actor)).andExpect(problem(404, "not_found"));
    }

    @Test
    void handlesFirewallAndCorsWithoutRelaxingChecks() throws Exception {
        mvc.perform(get("/api/users;private-marker/me")).andExpect(problem(400, "invalid_request"));
        mvc.perform(options("/api/users/me").header(ORIGIN, "https://example.test")
                        .header(ACCESS_CONTROL_REQUEST_METHOD, "GET")).andExpect(problem(403, "access_denied"));
        String origin = "http://localhost:4200";
        mvc.perform(get("/ws/info").header(ORIGIN, "https://example.test"))
                .andExpect(problem(403, "access_denied"));
        mvc.perform(get("/ws/info").header(ORIGIN, origin))
                .andExpect(status().isOk()).andExpect(header().string(ACCESS_CONTROL_ALLOW_CREDENTIALS, "true"));
        mvc.perform(options("/api/users/me").header(ORIGIN, origin).header(ACCESS_CONTROL_REQUEST_METHOD, "PATCH"))
                .andExpect(problem(403, "access_denied")).andExpect(header().doesNotExist(ACCESS_CONTROL_ALLOW_ORIGIN));
        mvc.perform(options("/api/users/me").header(ORIGIN, origin).header(ACCESS_CONTROL_REQUEST_METHOD, "GET"))
                .andExpect(status().isOk()).andExpect(header().string(ACCESS_CONTROL_ALLOW_ORIGIN, origin))
                .andExpect(header().doesNotExist(ACCESS_CONTROL_ALLOW_CREDENTIALS));
    }
}
