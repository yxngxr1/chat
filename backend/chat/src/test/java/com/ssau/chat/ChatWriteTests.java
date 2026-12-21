package com.ssau.chat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ssau.chat.dto.Message.MessageUpdateRequest;
import com.ssau.chat.entity.MessageContent;
import com.ssau.chat.entity.MessageEvent;
import com.ssau.chat.entity.UserEntity;
import com.ssau.chat.entity.enums.Role;
import com.ssau.chat.repository.MessageRepository;
import com.ssau.chat.repository.OutboxRepository;
import com.ssau.chat.repository.UserRepository;
import com.ssau.chat.service.ChatTime;
import com.ssau.chat.service.MessageService;
import com.ssau.chat.service.OutboxPublisher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.annotation.Import;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.annotation.support.SimpAnnotationMethodMessageHandler;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.AbstractMessageChannel;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import redis.clients.jedis.JedisPooled;
import redis.clients.jedis.exceptions.JedisConnectionException;

import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// No test transaction. Read the committed state after the request completes.
@org.springframework.test.context.ActiveProfiles("legacy-auth")
@SpringBootTest
@AutoConfigureMockMvc
@Import(FixedTime.class)
class ChatWriteTests extends PostgresTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate db;
    @Autowired UserRepository users;
    @Autowired ObjectMapper json;
    @Autowired MessageRepository messages;
    @Autowired MessageService service;
    @Autowired SimpAnnotationMethodMessageHandler handler;
    @Autowired @Qualifier("brokerChannel") AbstractMessageChannel broker;

    UserEntity owner, member;

    @BeforeEach
    void prepare() {
        db.execute("TRUNCATE app_user, chat, message_change, message_outbox CASCADE");
        owner = account("owner");
        member = account("member");
    }

    private UserEntity account(String name) {
        return users.save(UserEntity.builder().createdAt(FIXTURE_TIME).username(name).email(name + "@example.test")
                .password("unused").role(Role.ROLE_USER).build());
    }

    private ResultActions createGroup(long memberId) throws Exception {
        return mvc.perform(post("/api/chats").with(user(owner)).contentType(APPLICATION_JSON).content("""
                {"chatType":"GROUP","userIds":[%d]}
                """.formatted(memberId)));
    }

    private void assertNoChat() {
        assertThat(db.queryForList("SELECT id FROM chat")).isEmpty();
        assertThat(db.queryForList("SELECT chat_id FROM chat_user")).isEmpty();
    }

    @Test
    void unknownMemberRollsBackGroup() throws Exception {
        createGroup(Long.MAX_VALUE).andExpect(HttpProblemTests.problem(400, "invalid_request"));
        assertNoChat();
    }

    @Test
    void membershipInsertFailureRollsBackGroup() throws Exception {
        db.execute("ALTER TABLE chat_user ADD CONSTRAINT reject_member CHECK (user_id <> " + member.getId() + ")");
        try {
            createGroup(member.getId()).andExpect(HttpProblemTests.problem(500, "internal_error"));
            assertNoChat();
        } finally {
            db.execute("ALTER TABLE chat_user DROP CONSTRAINT reject_member");
        }
    }

    @Test
    void successfulGroupIncludesOwnerAndMember() throws Exception {
        long id = groupId();
        assertThat(db.queryForList("SELECT id FROM chat", Long.class)).containsExactly(id);
        assertThat(db.queryForList("SELECT user_id FROM chat_user WHERE chat_id = ?", Long.class, id))
                .containsExactlyInAnyOrder(owner.getId(), member.getId());
    }

    private long groupId() throws Exception {
        var response = createGroup(member.getId()).andExpect(status().isOk()).andReturn().getResponse();
        return json.readTree(response.getContentAsByteArray()).required("id").asLong();
    }

    private JsonNode body(ResultActions result) throws Exception {
        return json.readTree(result.andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
    }

    @Test
    void committedTimesMatchRestAndStomp() throws Exception {
        String expected = FixedTime.EXPECTED.toString();
        var registration = body(mvc.perform(post("/api/users").contentType(APPLICATION_JSON).content("""
                {"username":"newcomer","email":"new@example.test","password":"random-fixture"}
                """)));
        var me = body(mvc.perform(get("/api/users/me")
                .header("Authorization", "Bearer " + registration.required("accessToken").asText())));
        assertThat(me.required("createdAt").asText()).isEqualTo(expected);
        assertThat(db.queryForObject("SELECT created_at FROM app_user WHERE username='newcomer'",
                OffsetDateTime.class).toInstant()).isEqualTo(FixedTime.EXPECTED);

        var group = body(createGroup(member.getId()));
        long chat = group.required("id").asLong();
        assertThat(group.required("createdAt").asText()).isEqualTo(expected);
        assertThat(db.queryForObject("SELECT created_at FROM chat", OffsetDateTime.class).toInstant())
                .isEqualTo(FixedTime.EXPECTED);
        assertThat(db.queryForList("SELECT joined_at FROM chat_user", OffsetDateTime.class))
                .hasSize(2).allSatisfy(t -> assertThat(t.toInstant()).isEqualTo(FixedTime.EXPECTED));

        String path = "/api/messages/chat/" + chat;
        var frames = send(chat, json.createObjectNode().put("content", "first"));
        var history = body(mvc.perform(get(path).with(user(owner))));
        assertThat(history.size()).isOne();
        assertThat(frames).hasSize(2).allSatisfy(frame -> assertThat(frame.payload()).isEqualTo(history.get(0)));
        assertThat(history.get(0).required("sentAt").asText()).isEqualTo(expected);
        long id = history.get(0).required("id").asLong();
        assertThat(db.queryForObject("SELECT sent_at FROM message WHERE id=?", OffsetDateTime.class, id).toInstant())
                .isEqualTo(FixedTime.EXPECTED);

        var sent = body(mvc.perform(post(path).with(user(owner)).contentType(APPLICATION_JSON)
                .content("{\"content\":\"second\"}")));
        assertThat(sent.required("sentAt").asText()).isEqualTo(expected);
        assertThat(sent.required("updateAt").isNull()).isTrue();
        long second = sent.required("id").asLong();
        db.update("UPDATE message SET sent_at=sent_at - interval '1 microsecond' WHERE id=?", second);
        var edited = body(mvc.perform(put(path + "/msg/" + second).with(user(owner)).contentType(APPLICATION_JSON)
                .content("{\"content\":\"edited\"}")));
        assertThat(edited.required("sentAt").asText()).isEqualTo("2026-12-13T23:59:59.123455Z");
        assertThat(edited.required("updateAt").asText()).isEqualTo(expected);
        var older = body(mvc.perform(get(path).with(user(owner)).param("localDateTime", expected)));
        assertThat(older.size()).isOne();
        assertThat(older.get(0)).isEqualTo(edited);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "2026-01-01T10:00:00", "2026-01-01T10:00:00+00:00", "1234",
            "Sun, 13 Dec 2026 10:00:00 GMT", "2026-02-30T00:00:00Z", "2026-01-01T10:00:00.1234567Z"})
    void invalidCursorIsNotTheFirstPage(String cursor) throws Exception {
        mvc.perform(get("/api/messages/chat/{id}", groupId()).with(user(owner)).param("localDateTime", cursor))
                .andExpect(HttpProblemTests.problem(400, "invalid_request"));
    }

    static Stream<String> invalidText() {
        return Stream.of(null, "", "   ", "\t\n", "\u2003", "\u00a0", "x".repeat(10001), "😀".repeat(5000) + "x");
    }

    static Stream<String> validText() {
        return Stream.of("  текст\n ", "x".repeat(10000), "😀".repeat(5000));
    }

    @ParameterizedTest(name = "invalid content {index}")
    @MethodSource("invalidText")
    void rejectsInvalidContent(String content) throws Exception {
        assertRejected(json.createObjectNode().put("content", content));
    }

    @Test
    void rejectsMissingContent() throws Exception {
        assertRejected(json.createObjectNode());
    }

    private void assertRejected(ObjectNode body) throws Exception {
        long chat = groupId();
        String path = "/api/messages/chat/" + chat;
        var original = mvc.perform(post(path).with(user(owner)).contentType(APPLICATION_JSON)
                        .content("{\"content\":\"before\"}"))
                .andExpect(status().isOk()).andReturn().getResponse();
        long id = json.readTree(original.getContentAsByteArray()).required("id").asLong();
        String edit = path + "/msg/" + id;
        mvc.perform(put(edit).with(user(owner)).contentType(APPLICATION_JSON).content("{\"content\":\"after\"}"))
                .andExpect(status().isOk());
        var timestamp = messages.findById(id).orElseThrow().getUpdatedAt();
        assertThat(timestamp).isNotNull();
        var before = state();

        mvc.perform(post(path).with(user(owner)).contentType(APPLICATION_JSON).content(body.toString()))
                .andExpect(HttpProblemTests.problem(400, "invalid_request"));
        mvc.perform(put(edit).with(user(owner)).contentType(APPLICATION_JSON).content(body.toString()))
                .andExpect(HttpProblemTests.problem(400, "invalid_request"));
        assertThat(send(chat, body)).singleElement().satisfies(frame -> {
            assertThat(frame.destination()).isEqualTo(queue(owner));
            assertThat(frame.payload().required("error").asText()).isEqualTo("Ошибка валидации");
            assertThat(frame.payload().has("content")).isFalse();
        });
        var request = new MessageUpdateRequest();
        request.setContent(body.path("content").textValue());
        assertThatThrownBy(() -> service.sendMessage(chat, request.getContent(), owner.getId()))
                .isInstanceOf(MessageContent.Invalid.class);
        assertThatThrownBy(() -> service.updateMessage(chat, id, request, owner.getId()))
                .isInstanceOf(MessageContent.Invalid.class);
        assertThat(state()).isEqualTo(before);
        assertThat(messages.findByChatId(chat)).singleElement().satisfies(message -> {
            assertThat(message.getId()).isEqualTo(id);
            assertThat(message.getContent()).isEqualTo("after");
            assertThat(message.getUpdatedAt()).isEqualTo(timestamp);
        });
    }

    @ParameterizedTest(name = "valid content {index}")
    @MethodSource("validText")
    void preservesValidContent(String content) throws Exception {
        long chat = groupId();
        String path = "/api/messages/chat/" + chat;
        var body = json.createObjectNode().put("content", content);
        var response = mvc.perform(post(path).with(user(owner)).contentType(APPLICATION_JSON).content(body.toString()))
                .andExpect(status().isOk()).andReturn().getResponse();
        long id = json.readTree(response.getContentAsByteArray()).required("id").asLong();
        assertThat(messages.findById(id).orElseThrow().getContent()).isEqualTo(content);
        mvc.perform(put(path + "/msg/" + id).with(user(owner)).contentType(APPLICATION_JSON).content(body.toString()))
                .andExpect(status().isOk());
        var edited = messages.findById(id).orElseThrow();
        assertThat(edited.getContent()).isEqualTo(content);
        assertThat(edited.getUpdatedAt()).isNotNull();
        assertThat(edited.getVersion()).isEqualTo(2);

        var frames = send(chat, body);
        assertThat(frames).extracting(Frame::destination).containsExactlyInAnyOrder(queue(owner), queue(member));
        for (var frame : frames) {
            assertThat(frame.payload().required("content").asText()).isEqualTo(content);
            assertThat(frame.payload().required("sentAt").isTextual()).isTrue();
        }
        assertThat(messages.findByChatId(chat)).extracting(m -> m.getContent()).containsExactly(content, content);
    }

    private List<?> state() {
        return List.of(
                db.queryForList("SELECT * FROM chat ORDER BY id"),
                db.queryForList("SELECT * FROM chat_user ORDER BY chat_id, user_id"),
                db.queryForList("SELECT * FROM message ORDER BY id"),
                db.queryForList("SELECT * FROM message_change ORDER BY chat_id, position"),
                db.queryForList("SELECT * FROM message_outbox ORDER BY chat_id, position"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void allWritesRollBackOnOutboxOrCommitFailure(boolean atCommit) throws Exception {
        long chat = groupId();
        String path = "/api/messages/chat/" + chat;
        long id = service.sendMessage(chat, "initial", owner.getId()).getId();
        String edit = path + "/msg/" + id;
        var before = state();
        var request = json.createObjectNode().put("content", "fail");
        if (atCommit) {
            db.execute("CREATE TABLE allowed_event (id uuid PRIMARY KEY)");
            db.execute("""
                    ALTER TABLE message_outbox ADD CONSTRAINT reject_event
                    FOREIGN KEY (event_id) REFERENCES allowed_event(id) DEFERRABLE INITIALLY DEFERRED NOT VALID
                    """);
        } else {
            db.execute("ALTER TABLE message_outbox ADD CONSTRAINT reject_event CHECK (false) NOT VALID");
        }
        try {
            for (var write : List.of(post(path), put(edit), delete(edit))) {
                mvc.perform(write.with(user(owner)).contentType(APPLICATION_JSON).content(request.toString()))
                        .andExpect(HttpProblemTests.problem(500, "internal_error"));
                assertThat(state()).isEqualTo(before);
            }
            assertThat(send(chat, request)).singleElement().satisfies(frame -> {
                assertThat(frame.destination()).isEqualTo(queue(owner));
                assertThat(frame.payload().has("error")).isTrue();
                assertThat(frame.payload().has("content")).isFalse();
            });
            assertThat(state()).isEqualTo(before);
        } finally {
            db.execute("ALTER TABLE message_outbox DROP CONSTRAINT reject_event");
            if (atCommit) db.execute("DROP TABLE allowed_event");
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2})
    void brokerFailureDoesNotRepeatOrRollBackSend(int failAt) throws Exception {
        var frames = send(groupId(), json.createObjectNode().put("content", "stored"), failAt);
        assertThat(frames.stream().filter(f -> f.payload().has("content"))).hasSize(failAt - 1);
        assertThat(frames.stream().filter(f -> f.payload().has("error")))
                .singleElement().satisfies(frame -> assertThat(frame.destination()).isEqualTo(queue(owner)));
        assertThat(db.queryForList("SELECT * FROM message")).hasSize(1);
        assertPairs(1);
    }

    private void assertPairs(int count) {
        assertThat(db.queryForObject("SELECT count(*) FROM message_change", Integer.class)).isEqualTo(count);
        assertThat(db.queryForObject("SELECT count(*) FROM message_outbox", Integer.class)).isEqualTo(count);
        assertThat(db.queryForObject("""
                SELECT count(*) FROM message_change JOIN message_outbox
                USING (event_id, chat_id, message_id, position, version, type, recorded_at)
                WHERE published_at IS NULL AND indexed_at IS NULL
                """, Integer.class)).isEqualTo(count);
    }

    @Test
    void restDoesNotFanOutToTheLegacyBroker() throws Exception {
        var frames = new ArrayList<Message<?>>();
        var interceptor = new ChannelInterceptor() {
            @Override
            public Message<?> preSend(Message<?> message, MessageChannel channel) {
                frames.add(message);
                return message;
            }
        };
        String path = "/api/messages/chat/" + groupId();
        broker.addInterceptor(interceptor);
        try {
            var sent = body(mvc.perform(post(path).with(user(owner)).contentType(APPLICATION_JSON)
                    .content("{\"content\":\"one\"}")));
            String edit = path + "/msg/" + sent.required("id").asLong();
            body(mvc.perform(put(edit).with(user(owner)).contentType(APPLICATION_JSON)
                    .content("{\"content\":\"two\"}")));
            mvc.perform(delete(edit).with(user(owner))).andExpect(status().isOk());
        } finally {
            broker.removeInterceptor(interceptor);
        }
        assertThat(frames).isEmpty();
        assertPairs(3);
    }

    @Test
    void restAndStompReplayTheExactVersionsAfterPhysicalDeletion() throws Exception {
        long chat = groupId();
        db.update("UPDATE chat SET last_position=120 WHERE id=?", chat);
        String path = "/api/messages/chat/" + chat;
        var first = body(mvc.perform(post(path).with(user(owner)).contentType(APPLICATION_JSON)
                .content("{\"content\":\"Привет\"}")));
        long id = first.required("id").asLong();
        var frames = send(chat, json.createObjectNode().put("content", "Второе").put("senderId", member.getId()));
        assertThat(frames).extracting(Frame::destination).containsExactlyInAnyOrder(queue(owner), queue(member));
        var second = frames.getFirst().payload();
        assertThat(second.required("senderId").asLong()).isEqualTo(owner.getId());
        assertThat(db.queryForList("SELECT user_id FROM message", Long.class)).containsExactly(owner.getId(), owner.getId());
        String edit = path + "/msg/" + id;
        body(mvc.perform(put(edit).with(user(owner)).contentType(APPLICATION_JSON)
                .content("{\"content\":\"Привет!\"}")));
        assertThat(messages.findById(id).orElseThrow().getCreatedPosition()).isEqualTo(121);
        mvc.perform(delete(edit).with(user(owner))).andExpect(status().isOk());
        for (String endpoint : List.of(path, path + "/all")) {
            assertThat(body(mvc.perform(get(endpoint).with(user(owner))))).isEqualTo(json.createArrayNode().add(second));
        }
        assertPairs(4);
        assertThat(db.queryForList("""
                SELECT concat(position,'/',type,'/',version,'/',created_position,'/',content)
                FROM message_change WHERE chat_id=? AND position > ? ORDER BY position
                """, String.class, chat, 120)).containsExactly("121/message.created/1/121/Привет",
                "122/message.created/1/122/Второе", "123/message.updated/2/121/Привет!", "124/message.deleted/3//");
        assertThat(db.queryForList("SELECT message_id FROM message_change ORDER BY position", Long.class))
                .containsExactly(id, second.required("id").asLong(), id, id);
        assertThat(db.queryForList("SELECT user_id FROM message_change ORDER BY position", Long.class))
                .containsExactly(owner.getId(), owner.getId(), owner.getId(), null);
        assertThat(db.queryForList("""
                SELECT column_name FROM information_schema.columns WHERE table_name='message_outbox'
                """, String.class)).containsExactlyInAnyOrder("event_id", "chat_id", "message_id", "position",
                "version", "type", "recorded_at", "published_at", "indexed_at", "read_position");
        var event = MessageEvent.saved(messages.findById(second.required("id").asLong()).orElseThrow(), 122, FIXTURE_TIME);
        var notification = json.valueToTree(event.notification());
        assertThat(notification.fieldNames()).toIterable()
                .containsExactlyInAnyOrder("type", "eventId", "chatId", "messageId", "position", "version");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void partialPublishRetriesTheSameEventForCurrentRecipients(boolean read,
            @Autowired com.ssau.chat.service.ReadService reads,
            @Autowired OutboxRepository outbox, @Autowired ChatTime time) throws Exception {
        var example = json.readTree(Path.of("../contracts/examples/redis.json").toFile());
        String issuer = example.required("issuer").asText();
        long chat = groupId();
        var message = service.sendMessage(chat, "stored", owner.getId());
        if (read) {
            db.update("UPDATE message_outbox SET published_at=now()");
            reads.markRead(chat, message.getId(), member.getId());
        }
        db.update("""
                UPDATE app_user SET issuer=?, subject=CASE WHEN id=? THEN ? ELSE username END,
                    profile_iat=1, password=NULL, role=NULL
                """, issuer, owner.getId(), example.required("subject").asText());
        var event = outbox.pending().getFirst();
        String payload = json.writeValueAsString(event);
        var redis = mock(JedisPooled.class);
        when(redis.publish(anyString(), anyString())).thenReturn(1L)
                .thenThrow(new JedisConnectionException("offline")).thenReturn(0L);
        var publisher = new OutboxPublisher(outbox, json, time, redis, issuer, example.required("environment").asText());
        publisher.publish();
        if (read) {
            assertThat(json.readTree(payload)).isEqualTo(json.readTree("""
                    {"type":"read","eventId":"%s","chatId":%d,"readPosition":1}
                    """.formatted(event.eventId(), chat)));
        } else assertPairs(1);
        assertThat(outbox.pending()).containsExactly(event);

        db.update("UPDATE app_user SET state='DELETED', username=NULL, email=NULL WHERE id=?", member.getId());
        publisher.publish();
        verify(redis, times(3)).publish(anyString(), eq(payload));
        verify(redis, times(2)).publish(example.required("channel").asText(), payload);
        assertThat(db.queryForObject("SELECT published_at FROM message_outbox WHERE event_id=? AND indexed_at IS NULL",
                OffsetDateTime.class, event.eventId()).toInstant()).isEqualTo(FixedTime.EXPECTED);
        assertThat(outbox.pending()).isEmpty();
    }

    private ResultActions markRead(long chat, long message, UserEntity actor) throws Exception {
        return mvc.perform(put("/api/messages/chat/{chat}/read", chat).with(user(actor))
                .contentType(APPLICATION_JSON).content("{\"messageId\":" + message + "}"));
    }

    private JsonNode receipts(long chat, UserEntity actor) throws Exception {
        return body(mvc.perform(get("/api/messages/chat/{chat}/receipts", chat).with(user(actor))));
    }

    @Test
    void readPositionUsesCreationOrderAndOnlyAdvances() throws Exception {
        long chat = groupId();
        var first = service.sendMessage(chat, "first", owner.getId());
        var second = service.sendMessage(chat, "second", owner.getId());
        service.sendMessage(chat, "own", member.getId());
        assertThat(receipts(chat, member).required("readPosition").asLong()).isZero();
        assertThat(receipts(chat, member).required("unreadCount").asLong()).isEqualTo(2);
        markRead(chat, second.getId(), member).andExpect(status().isNoContent());
        var edit = new MessageUpdateRequest();
        edit.setContent("edited later");
        var edited = service.updateMessage(chat, first.getId(), edit, owner.getId());
        assertThat(edited.getCreatedPosition()).isEqualTo(first.getCreatedPosition());
        markRead(chat, first.getId(), member).andExpect(status().isNoContent());
        markRead(chat, second.getId(), member).andExpect(status().isNoContent());
        var state = receipts(chat, member);
        assertThat(state.required("readPosition").asLong()).isEqualTo(second.getCreatedPosition());
        assertThat(state.required("unreadCount").asLong()).isZero();
        assertThat(receipts(chat, owner).required("participants")).isEqualTo(state.required("participants"));
        assertThat(db.queryForList("SELECT read_position FROM message_outbox WHERE type='read'", Long.class))
                .containsExactly(second.getCreatedPosition());
        assertThat(db.queryForObject("SELECT last_position FROM chat WHERE id=?", Long.class, chat)).isEqualTo(4);
        assertThat(db.queryForObject("SELECT count(*) FROM message_change", Long.class)).isEqualTo(4);
    }

    @Test
    void readRequiresMembershipAndMessageInTheSameChatAndRollsBackOnOutboxFailure() throws Exception {
        long chat = groupId();
        long otherChat = groupId();
        long message = service.sendMessage(chat, "first", owner.getId()).getId();
        long otherMessage = service.sendMessage(otherChat, "other", owner.getId()).getId();
        var outsider = account("outsider");
        markRead(chat, message, outsider).andExpect(HttpProblemTests.problem(403, "access_denied"));
        mvc.perform(get("/api/messages/chat/{chat}/receipts", chat).with(user(outsider)))
                .andExpect(HttpProblemTests.problem(403, "access_denied"));
        markRead(chat, otherMessage, member).andExpect(HttpProblemTests.problem(404, "not_found"));
        markRead(chat, Long.MAX_VALUE, member).andExpect(HttpProblemTests.problem(404, "not_found"));
        for (String invalid : List.of("{}", "{\"messageId\":0}", "{\"messageId\":null}")) {
            mvc.perform(put("/api/messages/chat/{chat}/read", chat).with(user(member))
                    .contentType(APPLICATION_JSON).content(invalid)).andExpect(HttpProblemTests.problem(400, "invalid_request"));
        }
        mvc.perform(get("/api/messages/chat/{chat}/receipts", chat))
                .andExpect(HttpProblemTests.problem(401, "authentication_required"));
        mvc.perform(put("/api/messages/chat/{chat}/read", chat).contentType(APPLICATION_JSON)
                .content("{\"messageId\":" + message + "}"))
                .andExpect(HttpProblemTests.problem(401, "authentication_required"));
        assertThat(receipts(chat, member).required("readPosition").asLong()).isZero();
        assertThat(db.queryForList("SELECT * FROM message_outbox WHERE type='read'")).isEmpty();
        db.execute("ALTER TABLE message_outbox ADD CONSTRAINT reject_read CHECK (type <> 'read')");
        try {
            markRead(chat, message, member).andExpect(HttpProblemTests.problem(500, "internal_error"));
            assertThat(receipts(chat, member).required("readPosition").asLong()).isZero();
            assertThat(db.queryForList("SELECT * FROM message_outbox WHERE type='read'")).isEmpty();
        } finally {
            db.execute("ALTER TABLE message_outbox DROP CONSTRAINT reject_read");
        }
        markRead(chat, message, member).andExpect(status().isNoContent());
        assertThat(receipts(chat, member).required("readPosition").asLong()).isPositive();
    }

    @Test
    void progressAndRetentionAreIndependent() throws Exception {
        long chat = groupId();
        service.sendMessage(chat, "one", owner.getId());
        service.sendMessage(chat, "two", owner.getId());
        String pending = "SELECT event_id FROM message_outbox WHERE published_at IS NULL ORDER BY position";
        var firstAttempt = db.queryForList(pending, UUID.class);
        assertThat(firstAttempt).hasSize(2);
        // No acknowledgement on the first attempt.
        assertThat(db.queryForList(pending, UUID.class)).isEqualTo(firstAttempt);
        db.update("UPDATE message_outbox SET published_at=now() WHERE position=1");
        db.update("UPDATE message_outbox SET indexed_at=now() WHERE position=2");
        assertThat(db.queryForList(pending, UUID.class)).containsExactly(firstAttempt.getLast());
        assertThat(db.queryForList("SELECT event_id FROM message_outbox WHERE indexed_at IS NULL", UUID.class))
                .containsExactly(firstAttempt.getFirst());
        String purge = "DELETE FROM message_outbox WHERE published_at IS NOT NULL AND indexed_at IS NOT NULL";
        assertThat(db.update(purge)).isZero();
        db.update("DELETE FROM message_change WHERE position=1");
        db.update("UPDATE message_outbox SET published_at=now() WHERE position=2");
        assertThat(db.update(purge)).isOne();
        assertThat(db.queryForList("SELECT event_id FROM message_outbox", UUID.class))
                .containsExactly(firstAttempt.getFirst());
        assertThat(db.queryForList("SELECT event_id FROM message_change", UUID.class)).containsExactly(firstAttempt.getLast());
    }

    @Test
    void accessDenialsDoNotConsumePositionsOrVersions() throws Exception {
        long chat = groupId();
        long other = groupId();
        long id = service.sendMessage(chat, "member's", member.getId()).getId();
        String path = "/api/messages/chat/" + chat + "/msg/" + id;
        var before = state();
        for (var write : List.of(put(path), delete(path))) {
            mvc.perform(write.with(user(owner)).contentType(APPLICATION_JSON).content("{\"content\":\"x\"}"))
                    .andExpect(status().isForbidden());
        }
        mvc.perform(delete("/api/messages/chat/{chat}/msg/{id}", other, id).with(user(member)))
                .andExpect(status().isNotFound());
        assertThat(state()).isEqualTo(before);
        db.update("DELETE FROM chat_user WHERE chat_id=? AND user_id=?", chat, member.getId());
        before = state();
        for (var write : List.of(post("/api/messages/chat/" + chat), put(path), delete(path))) {
            mvc.perform(write.with(user(member)).contentType(APPLICATION_JSON).content("{\"content\":\"x\"}"))
                    .andExpect(status().isForbidden());
        }
        assertThat(state()).isEqualTo(before);
        db.update("DELETE FROM chat_user WHERE chat_id=? AND user_id=?", chat, owner.getId());
        before = state();
        assertThat(send(chat, json.createObjectNode().put("content", "no access"))).singleElement()
                .satisfies(frame -> assertThat(frame.payload().has("error")).isTrue());
        assertThat(state()).isEqualTo(before);
    }

    @Test
    void chatDeletionIsAtomicAndKeepsOnlyTombstonesAndPendingOutbox() throws Exception {
        long chat = groupId();
        long first = service.sendMessage(chat, "private", owner.getId()).getId();
        long second = service.sendMessage(chat, "other", member.getId()).getId();
        var edit = new MessageUpdateRequest();
        edit.setContent("edited");
        service.updateMessage(chat, first, edit, owner.getId());
        String path = "/api/chats/" + chat;
        var before = state();
        mvc.perform(delete(path).with(user(member))).andExpect(status().isForbidden());
        assertThat(state()).isEqualTo(before);
        db.execute("ALTER TABLE message_outbox ADD CONSTRAINT stop_delete CHECK (position < 5)");
        try {
            mvc.perform(delete(path).with(user(owner))).andExpect(status().isInternalServerError());
            assertThat(state()).isEqualTo(before);
        } finally {
            db.execute("ALTER TABLE message_outbox DROP CONSTRAINT stop_delete");
        }
        mvc.perform(delete(path).with(user(owner))).andExpect(status().isOk());
        assertNoChat();
        assertThat(db.queryForList("SELECT * FROM message")).isEmpty();
        assertThat(db.queryForList("SELECT concat(message_id,'/',version) FROM message_change ORDER BY message_id", String.class))
                .containsExactly(first + "/3", second + "/2");
        assertThat(db.queryForList("""
                SELECT position FROM message_change JOIN message_outbox USING (event_id, position)
                WHERE message_change.type='message.deleted' AND content IS NULL ORDER BY position
                """, Long.class)).containsExactly(4L, 5L);
        assertThat(db.queryForList("SELECT * FROM message_outbox")).hasSize(5);
    }

    private String queue(UserEntity user) {
        return "/user/" + user.getId() + "/queue/messages";
    }

    record Frame(String destination, JsonNode payload) {}

    // Dispatch synchronously through @MessageMapping and capture the actual JSON before broker routing.
    private List<Frame> send(long chat, ObjectNode body) throws Exception {
        return send(chat, body, 0);
    }

    private List<Frame> send(long chat, ObjectNode body, int failAt) throws Exception {
        var headers = StompHeaderAccessor.create(StompCommand.SEND);
        headers.setDestination("/app/chat");
        headers.setSessionId("test");
        headers.setSessionAttributes(new HashMap<>());
        headers.setUser(principal(owner).authentication());
        var payload = body.deepCopy().put("chatId", chat);
        if (!payload.has("senderId")) payload.put("senderId", owner.getId());
        var outbound = new ArrayList<Message<?>>();
        var interceptor = new ChannelInterceptor() {
            int attempts;

            @Override
            public Message<?> preSend(Message<?> message, MessageChannel channel) {
                try {
                    var dto = json.readTree((byte[]) message.getPayload());
                    if (dto.has("content")) {
                        assertCommitted(dto.required("id").asLong());
                        if (++attempts == failAt) throw new IllegalStateException("Simulated broker failure");
                    }
                } catch (java.io.IOException e) {
                    throw new AssertionError(e);
                }
                outbound.add(message);
                return message;
            }
        };
        broker.addInterceptor(interceptor);
        try {
            handler.handleMessage(MessageBuilder.createMessage(json.writeValueAsBytes(payload), headers.getMessageHeaders()));
        } finally {
            broker.removeInterceptor(interceptor);
        }
        var frames = new ArrayList<Frame>();
        for (var message : outbound) {
            frames.add(new Frame(StompHeaderAccessor.getDestination(message.getHeaders()),
                    json.readTree((byte[]) message.getPayload())));
        }
        return frames;
    }

    private void assertCommitted(long id) {
        try (var connection = db.getDataSource().getConnection();
             var statement = connection.prepareStatement("""
                     SELECT count(*) FROM message m
                     JOIN message_change c ON c.message_id=m.id AND c.version=m.version
                     JOIN message_outbox o ON o.event_id=c.event_id
                     WHERE m.id=?
                     """)) {
            statement.setLong(1, id);
            try (var rows = statement.executeQuery()) {
                assertThat(rows.next()).isTrue();
                assertThat(rows.getInt(1)).isOne();
            }
        } catch (java.sql.SQLException e) {
            throw new AssertionError(e);
        }
    }
}
