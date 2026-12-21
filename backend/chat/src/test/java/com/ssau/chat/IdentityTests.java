package com.ssau.chat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ssau.chat.repository.ProfileRepository;
import com.ssau.chat.service.AccountDeletion;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.simp.user.SimpUserRegistry;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.AbstractSubscribableChannel;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.*;
import static org.awaitility.Awaitility.await;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "chat.delete-interval-ms=600000")
@AutoConfigureMockMvc
class IdentityTests extends PostgresTest {
    private static final TestRealm realm = new TestRealm();
    @LocalServerPort int port;
    @Autowired MockMvc mvc;
    @Autowired @Qualifier("clientOutboundChannel") AbstractSubscribableChannel outbound;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate db;
    @Autowired SimpMessagingTemplate broker;
    @Autowired SimpUserRegistry sessions;
    @Autowired AccountDeletion deletion;
    @Autowired ProfileRepository profiles;

    @DynamicPropertySource
    static void oidc(DynamicPropertyRegistry registry) {
        registry.add("chat.keycloak.issuer", () -> TestRealm.ISSUER);
        registry.add("chat.keycloak.realm", () -> "vtelegramme");
        registry.add("chat.keycloak.server", realm::url);
        registry.add("chat.keycloak.client-secret", () -> "test");
    }

    @AfterAll
    static void stop() {
        realm.server.stop(0);
    }

    private JsonNode ok(MockHttpServletRequestBuilder request, String jwt) throws Exception {
        return json.readTree(mvc.perform(request.header("Authorization", "Bearer " + jwt))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
    }

    private long me(String jwt) throws Exception {
        return ok(get("/api/users/me"), jwt).required("id").asLong();
    }

    private void rejected(String jwt) throws Exception {
        mvc.perform(get("/api/users/me").header("Authorization", "Bearer " + jwt))
                .andExpect(HttpProblemTests.problem(401, "authentication_required"));
        try (var socket = new StompProbe(port, jwt)) {
            socket.expectClosed();
        }
    }

    @Test
    void rejectsUntrustedAndIncompleteTokensOnBothTransportsBeforeInsert() throws Exception {
        String sub = "invalid";
        for (String name : List.of("iss","sub","exp","iat","aud","azp","typ","realm_access","preferred_username","email")) {
            rejected(realm.token(sub, values -> values.remove(name)));
        }
        var invalid = Map.of("iss", "https://other.invalid", "aud", List.of("delivery-api"), "azp", "other",
                "exp", new Date(), "nbf", Date.from(Instant.now().plusSeconds(120)), "typ", "ID",
                "preferred_username", " ", "email", "x".repeat(256), "realm_access", Map.of("roles", List.of("chat-admin")));
        for (var entry : invalid.entrySet()) {
            rejected(realm.token(sub, values -> values.put(entry.getKey(), entry.getValue())));
        }
        rejected(realm.token(sub, values -> values.put("typ", "Refresh")));
        rejected(realm.token(sub, values -> values.put("iat", Date.from(Instant.now().plusSeconds(30)))));
        rejected(realm.token(sub, values -> values.put("typ", "Offline")));
        String token = realm.token(sub);
        rejected(token.substring(0, token.lastIndexOf('.') + 1) + "AAAA");
        assertThat(db.queryForObject("SELECT count(*) FROM app_user WHERE subject=?", Integer.class, sub)).isZero();
    }

    @Test
    void oneIdentityAcrossRotationRenamesAndConcurrentConnect() throws Exception {
        String first = realm.token("unique");
        var http = CompletableFuture.supplyAsync(() -> {
            try {
                return me(first);
            } catch (Exception e) {
                throw new CompletionException(e);
            }
        });
        try (var socket = new StompProbe(port, first)) {
            assertThat(socket.read()).startsWith("CONNECTED");
            long id = http.get(5, TimeUnit.SECONDS);
            await().until(() -> sessions.getUser(Long.toString(id)) != null);
            realm.key = TestRealm.newKey();
            String newer = realm.token("unique", fields -> {
                fields.put("iat", new Date());
                fields.put("preferred_username", "renamed");
                fields.put("email", "new@example.test");
            });
            assertThat(me(newer)).isEqualTo(id);
            // The previous key was retired. Re-sign stale claims with the current key.
            var profile = ok(get("/api/users/me"), realm.token("unique"));
            assertThat(profile.path("username").asText()).isEqualTo("renamed");
            assertThat(profile.path("email").asText()).isEqualTo("new@example.test");
            assertThat(me(realm.token("another"))).isNotEqualTo(id);
            assertThat(db.queryForObject("SELECT count(*) FROM app_user WHERE subject='unique'", Integer.class)).isOne();
        }
    }

    @Test
    void oidcDoesNotPublishLocalTokenEndpoints() throws Exception {
        String jwt = realm.token("contract");
        var paths = ok(get("/v3/api-docs"), jwt).required("paths");
        int operations = 0;
        for (JsonNode resource : paths) operations += resource.size();
        assertThat(operations).isEqualTo(23);
        assertThat(paths.has("/api/auth/access_token") || paths.has("/api/auth/refresh_token")).isFalse();
        assertThat(paths.required("/api/users").has("post") || paths.required("/api/users").has("put")).isFalse();
        for (var request : List.of(post("/api/auth/access_token"), post("/api/auth/refresh_token"),
                post("/api/users"), put("/api/users"))) {
            mvc.perform(request.header("Authorization", "Bearer " + jwt)).andExpect(status().is4xxClientError());
        }
    }

    private void retry(long id) {
        db.update("UPDATE app_user SET retry_at=now() WHERE state='DELETE_PENDING' AND id=?", id);
        deletion.retry();
    }

    @Test
    void inactiveAdministratorCannotStartAnAlreadyAuthenticatedRequest() throws Exception {
        String token = admin("inactive-admin");
        long actor = me(token);
        long target = me(realm.token("untouched"));
        var authenticated = new com.ssau.chat.security.ChatPrincipal(actor,
                Set.of(com.ssau.chat.entity.enums.Role.ROLE_ADMIN), Instant.now().plusSeconds(60)).authentication();
        ok(delete("/api/users/me"), token);
        int before = realm.deletes.get();
        mvc.perform(delete("/api/users/" + target).with(
                        org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors
                                .authentication(authenticated)))
                .andExpect(HttpProblemTests.problem(401, "authentication_required"));
        assertThat(realm.deletes.get()).isEqualTo(before);
        assertThat(profiles.active(target)).isTrue();
    }

    @Test
    void missingJwksDoesNotEnableLocalAuthentication() throws Exception {
        realm.key = TestRealm.newKey();
        var token = realm.token("keys-down");
        realm.keysUnavailable = true;
        try {
            mvc.perform(get("/api/users/me").header("Authorization", "Bearer " + token))
                    .andExpect(HttpProblemTests.problem(500, "internal_error"));
            try (var socket = new StompProbe(port, token)) {
                socket.expectClosed();
            }
            mvc.perform(post("/api/auth/access_token").contentType(APPLICATION_JSON).content("{}"))
                    .andExpect(status().isUnauthorized());
            assertThat(db.queryForObject("SELECT count(*) FROM app_user WHERE subject='keys-down'", Integer.class)).isZero();
        } finally {
            realm.keysUnavailable = false;
        }
        assertThat(me(token)).isPositive();
    }

    @Test
    void failedRemovalStaysBlockedThroughWrongIssuerForbiddenAndLostResponse() throws Exception {
        String jwt = realm.token("pending");
        long id = me(jwt);
        int before = realm.deletes.get();
        try {
            realm.discovery = "https://wrong.invalid";
            mvc.perform(delete("/api/users/me").header("Authorization", "Bearer " + jwt))
                    .andExpect(HttpProblemTests.problem(500, "internal_error"));
            assertThat(realm.deletes.get()).isEqualTo(before);
            rejected(jwt);
            rejected(realm.token("pending", v -> v.put("iat", new Date())));
            realm.discovery = TestRealm.ISSUER;
            db.update("UPDATE app_user SET issuer='https://wrong.invalid' WHERE id=?", id);
            retry(id);
            assertThat(realm.deletes.get()).isEqualTo(before);
            db.update("UPDATE app_user SET issuer=? WHERE id=?", TestRealm.ISSUER, id);
            for (int failure : List.of(401,403,503,404)) {
                realm.status = failure;
                retry(id);
                assertThat(db.queryForObject("SELECT state FROM app_user WHERE id=?", String.class, id))
                        .isEqualTo("DELETE_PENDING");
            }
            realm.confirmMissing = true;
            retry(id);
            assertThat(db.queryForObject("SELECT state FROM app_user WHERE id=?", String.class, id)).isEqualTo("DELETED");
            rejected(jwt);
        } finally {
            realm.status = 204;
            realm.confirmMissing = false;
            realm.discovery = TestRealm.ISSUER;
        }
    }

    @Test
    void queuedFrameChecksStateImmediatelyBeforeDeliveryAndClosesExpiredSessions() throws Exception {
        String token = realm.token("slow");
        long id = me(token);
        var started = new CountDownLatch(1);
        var proceed = new CountDownLatch(1);
        var gate = new ChannelInterceptor() {
            @Override
            public Message<?> preSend(Message<?> message, MessageChannel channel) {
                started.countDown();
                try {
                    if (!proceed.await(5, TimeUnit.SECONDS)) throw new AssertionError("Deletion timed out");
                } catch (InterruptedException interrupted) {
                    throw new AssertionError(interrupted);
                }
                return message;
            }
        };
        try (var socket = new StompProbe(port, token)) {
            socket.subscribe(id);
            subscribed(id);
            outbound.addInterceptor(0, gate);
            var publish = CompletableFuture.runAsync(() ->
                    broker.convertAndSendToUser(Long.toString(id), "/queue/messages", Map.of("queued", true)));
            assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
            ok(delete("/api/users/me"), token);
            proceed.countDown();
            publish.get(5, TimeUnit.SECONDS);
            socket.expectClosed();
        } finally {
            proceed.countDown();
            outbound.removeInterceptor(gate);
        }
        var expires = Instant.now().plusSeconds(3).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        String shortToken = realm.token("short", v -> v.put("exp", Date.from(expires)));
        long shortId = me(shortToken);
        try (var socket = new StompProbe(port, shortToken)) {
            socket.subscribe(shortId);
            subscribed(shortId);
            await().until(() -> !Instant.now().isBefore(expires));
            broker.convertAndSendToUser(Long.toString(shortId), "/queue/messages", Map.of("late", true));
            socket.expectClosed();
        }
    }

    @Test
    void acceptedDeletionCompletesAfterTheAdministratorsOwnRemoval() throws Exception {
        String privileged = admin("initiator");
        long actor = me(privileged);
        String member = realm.token("target");
        long id = me(member);
        try {
            realm.status = 503;
            mvc.perform(delete("/api/users/" + id).header("Authorization", "Bearer " + privileged))
                    .andExpect(HttpProblemTests.problem(500, "internal_error"));
        } finally {
            realm.status = 204;
        }
        ok(delete("/api/users/me"), privileged);
        assertThat(profiles.active(actor)).isFalse();
        retry(id);
        assertThat(db.queryForObject("SELECT state FROM app_user WHERE id=?", String.class, id)).isEqualTo("DELETED");
        rejected(member);
    }

    private String admin(String subject) throws Exception {
        return realm.token(subject, values -> values.put("realm_access", Map.of("roles", List.of("chat-user","chat-admin"))));
    }

    private void subscribed(long id) {
        await().until(() -> {
            var user = sessions.getUser(Long.toString(id));
            return user != null && user.getSessions().stream().anyMatch(s -> !s.getSubscriptions().isEmpty());
        });
    }

    @Test
    void realDeliveryAndCrossReplicaRevocationPreserveEventAndHistory() throws Exception {
        String owner = realm.token("author");
        String reader = admin("reader");
        long author = me(owner);
        long other = me(reader);
        long chat = ok(post("/api/chats").contentType(APPLICATION_JSON)
                .content("{\"chatType\":\"GROUP\",\"userIds\":[" + other + "]}"), owner).required("id").asLong();
        String path = "/api/messages/chat/" + chat;
        assertThat(ok(post(path).contentType(APPLICATION_JSON).content("{\"content\":\"http\"}"), owner)
                .required("senderId").asLong()).isEqualTo(author);
        mvc.perform(delete("/api/users/" + other).header("Authorization", "Bearer " + owner))
                .andExpect(HttpProblemTests.problem(403, "access_denied"));
        try (var foreign = new StompProbe(port, owner)) {
            foreign.subscribe(other);
            foreign.expectClosed();
        }
        try (var replica = new SpringApplicationBuilder(ChatApplication.class).run("--server.port=0",
                "--spring.datasource.url=" + postgres.getJdbcUrl(), "--spring.datasource.username=" + postgres.getUsername(),
                "--spring.datasource.password=" + postgres.getPassword(), "--chat.keycloak.issuer=" + TestRealm.ISSUER,
                "--chat.keycloak.server=" + realm.url(), "--chat.keycloak.realm=vtelegramme", "--chat.keycloak.client-secret=test");
             var a = new StompProbe(port, owner); var b = new StompProbe(port, reader)) {
            a.subscribe(author);
            b.subscribe(other);
            subscribed(author);
            subscribed(other);
            a.publish(chat, other);
            for (var socket : List.of(a,b)) {
                assertThat(socket.read()).contains("from socket", "\"senderId\":" + author);
            }
            a.publish(Long.MAX_VALUE, other);
            assertThat(a.read()).contains("\"error\"");
            assertThat(db.queryForList("SELECT user_id FROM message WHERE chat_id=?", Long.class, chat))
                    .containsExactly(author, author);
            assertThat(db.queryForObject("""
                    SELECT count(*) FROM message_change JOIN message_outbox USING(event_id,chat_id,position,version)
                    WHERE chat_id=?
                    """, Integer.class, chat)).isEqualTo(2);
            var remote = org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup(
                    (org.springframework.web.context.WebApplicationContext) replica)
                    .apply(org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity()).build();
            for (int attempt=0; attempt<2; attempt++) {
                remote.perform(delete("/api/users/" + author).header("Authorization", "Bearer " + reader))
                        .andExpect(status().isOk());
            }
            for (long user : List.of(author,other)) {
                broker.convertAndSendToUser(Long.toString(user), "/queue/messages", Map.of("probe", true));
            }
            a.expectClosed();
            assertThat(b.read()).contains("\"probe\"");
            rejected(owner);
            assertThat(ok(get(path + "/all"), reader)).hasSize(2);
            assertThat(profiles.active(author)).isFalse();
            assertThat(db.queryForList("SELECT user_id FROM chat_user WHERE chat_id=?", Long.class, chat))
                    .containsExactly(other);
        }
    }
}
