package com.ssau.chat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ssau.chat.dto.Message.MessageUpdateRequest;
import com.ssau.chat.entity.MessageContent;
import com.ssau.chat.entity.UserEntity;
import com.ssau.chat.entity.enums.Role;
import com.ssau.chat.repository.MessageRepository;
import com.ssau.chat.repository.UserRepository;
import com.ssau.chat.service.MessageService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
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
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// No test transaction. Read the committed state after the request completes.
@SpringBootTest
@AutoConfigureMockMvc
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
        db.execute("TRUNCATE app_user, chat CASCADE");
        owner = account("owner");
        member = account("member");
    }

    private UserEntity account(String name) {
        return users.save(UserEntity.builder().username(name).email(name + "@example.test")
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
        assertThatThrownBy(() -> service.sendMessage(chat, request.getContent(), owner))
                .isInstanceOf(MessageContent.Invalid.class);
        assertThatThrownBy(() -> service.updateMessage(chat, id, request, owner))
                .isInstanceOf(MessageContent.Invalid.class);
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

        var frames = send(chat, body);
        assertThat(frames).extracting(Frame::destination).containsExactlyInAnyOrder(queue(owner), queue(member));
        for (var frame : frames) {
            assertThat(frame.payload().required("content").asText()).isEqualTo(content);
            assertThat(frame.payload().required("sentAt").isTextual()).isTrue();
        }
        assertThat(messages.findByChatId(chat)).extracting(m -> m.getContent()).containsExactly(content, content);
    }

    private String queue(UserEntity user) {
        return "/user/" + user.getId() + "/queue/messages";
    }

    record Frame(String destination, JsonNode payload) {}

    // Dispatch synchronously through @MessageMapping and capture the actual JSON before broker routing.
    private List<Frame> send(long chat, ObjectNode body) throws Exception {
        var headers = StompHeaderAccessor.create(StompCommand.SEND);
        headers.setDestination("/app/chat");
        headers.setSessionId("test");
        headers.setSessionAttributes(new HashMap<>());
        headers.setUser(new UsernamePasswordAuthenticationToken(owner, null, owner.getAuthorities()));
        var payload = body.deepCopy().put("chatId", chat).put("senderId", owner.getId());
        var outbound = new ArrayList<Message<?>>();
        var interceptor = new ChannelInterceptor() {
            @Override
            public Message<?> preSend(Message<?> message, MessageChannel channel) {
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
}
