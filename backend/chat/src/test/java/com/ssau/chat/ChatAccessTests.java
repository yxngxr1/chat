package com.ssau.chat;

import com.ssau.chat.entity.*;
import com.ssau.chat.entity.enums.ChatType;
import com.ssau.chat.entity.enums.Role;
import com.ssau.chat.repository.*;
import com.ssau.chat.service.MessageService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class ChatAccessTests extends PostgresTest {
    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired ChatRepository chats;
    @Autowired ChatUserRepository members;
    @Autowired MessageRepository messages;
    @Autowired MessageService messageService;
    @Autowired EntityManager entityManager;

    UserEntity creator, member, outsider, former, admin;
    ChatEntity group, other;
    MessageEntity original;

    @BeforeEach
    void prepareGroup() {
        creator = account("creator", Role.ROLE_USER);
        member = account("member", Role.ROLE_USER);
        outsider = account("outsider", Role.ROLE_USER);
        former = account("former", Role.ROLE_USER);
        admin = account("admin", Role.ROLE_ADMIN);
        group = group("group");
        other = group("other");
        members.save(new ChatUserEntity(group, creator, FIXTURE_TIME));
        members.save(new ChatUserEntity(group, member, FIXTURE_TIME));
        members.save(new ChatUserEntity(other, creator, FIXTURE_TIME));
        members.save(new ChatUserEntity(other, former, FIXTURE_TIME));
        entityManager.flush();
        long id = messageService.sendMessage(group.getId(), "original", member).getId();
        original = messages.findById(id).orElseThrow();
        reload();
    }

    private UserEntity account(String name, Role role) {
        return users.save(UserEntity.builder().createdAt(FIXTURE_TIME).username(name).email(name + "@sec01.invalid")
                .password("unused").role(role).build());
    }

    private ChatEntity group(String name) {
        return chats.save(ChatEntity.builder().createdAt(FIXTURE_TIME).creator(creator).type(ChatType.GROUP)
                .name(name).description("description").build());
    }

    private UserEntity actor(String name) {
        return users.findByUsername(name).orElseThrow();
    }

    private void reload() {
        entityManager.flush();
        entityManager.clear();
    }

    @ParameterizedTest
    @CsvSource({"creator,200", "member,200", "outsider,403", "former,403", "admin,403"})
    void membershipControlsReadsAndSending(String name, int expected) throws Exception {
        var as = user(actor(name));
        Long id = group.getId();
        for (String path : new String[]{"/api/chats/{id}", "/api/users/chat/{id}",
                "/api/messages/chat/{id}/all", "/api/messages/chat/{id}"}) {
            mvc.perform(get(path, id).with(as)).andExpect(status().is(expected));
        }
        mvc.perform(post("/api/messages/chat/{id}", id).with(as).contentType("application/json")
                .content("{\"content\":\"sent\"}")).andExpect(status().is(expected));
        reload();
        assertThat(messages.findByChatId(id)).hasSize(expected == 200 ? 2 : 1);
    }

    @ParameterizedTest
    @CsvSource({"creator,200", "member,403", "former,403", "outsider,403", "admin,403"})
    void renameIsOpenButDescriptionIsProtected(String name, int descriptionStatus) throws Exception {
        var as = user(actor(name));
        for (String request : new String[]{"{\"name\":\"one\"}", "{\"name\":\"two\",\"description\":\"description\"}"}) {
            mvc.perform(put("/api/chats/{id}", group.getId()).with(as).contentType("application/json")
                    .content(request)).andExpect(status().isOk());
        }
        mvc.perform(put("/api/chats/{id}", group.getId()).with(as).contentType("application/json")
                .content("{\"name\":\"three\",\"description\":null}")).andExpect(status().is(descriptionStatus));
        reload();
        ChatEntity saved = chats.findById(group.getId()).orElseThrow();
        assertThat(saved.getName()).isEqualTo(descriptionStatus == 200 ? "three" : "two");
        assertThat(saved.getDescription()).isEqualTo(descriptionStatus == 200 ? null : "description");
    }

    @ParameterizedTest
    @CsvSource({"member,false,200", "creator,false,403", "former,false,403", "outsider,false,403",
            "admin,false,403", "creator,true,404"})
    void editsAndDeletesAreBoundToChatAndAuthor(String name, boolean otherChat, int expected) throws Exception {
        Long chatId = otherChat ? other.getId() : group.getId();
        var as = user(actor(name));
        String path = "/api/messages/chat/{chat}/msg/{msg}";
        mvc.perform(put(path, chatId, original.getId()).with(as).contentType("application/json")
                .content("{\"content\":\"edited\"}")).andExpect(status().is(expected));
        reload();
        assertThat(messages.findById(original.getId()).orElseThrow().getContent())
                .isEqualTo(expected == 200 ? "edited" : "original");
        mvc.perform(delete(path, chatId, original.getId()).with(as)).andExpect(status().is(expected));
        reload();
        assertThat(messages.existsById(original.getId())).isEqualTo(expected != 200);
    }

    @ParameterizedTest
    @CsvSource({"creator,200,200", "member,200,403", "outsider,403,403", "admin,403,403"})
    void groupManagement(String name, int inviteStatus, int deleteStatus) throws Exception {
        var as = user(actor(name));
        mvc.perform(post("/api/chats/{id}/join", group.getId()).with(as).contentType("application/json")
                .content("{\"userIds\":[" + outsider.getId() + "]}")).andExpect(status().is(inviteStatus));
        reload();
        assertThat(members.findByChatId(group.getId())).hasSize(inviteStatus == 200 ? 3 : 2);
        mvc.perform(delete("/api/chats/{id}", group.getId()).with(as)).andExpect(status().is(deleteStatus));
        reload();
        assertThat(chats.existsById(group.getId())).isEqualTo(deleteStatus != 200);
    }

    @Test
    void excludedAuthorLosesAccessAndCreatorCannotBeExcluded() throws Exception {
        var asCreator = user(creator);
        String leave = "/api/chats/{id}/leave";
        mvc.perform(delete(leave, group.getId()).with(asCreator).contentType("application/json")
                .content("{\"userIds\":[" + member.getId() + "," + creator.getId() + "]}")).andExpect(status().isBadRequest());
        reload();
        assertThat(members.findByChatId(group.getId())).hasSize(2);
        mvc.perform(delete(leave, group.getId()).with(asCreator).contentType("application/json")
                .content("{\"userIds\":[" + member.getId() + "]}")).andExpect(status().isOk());
        editsAndDeletesAreBoundToChatAndAuthor("member", false, 403);
    }
}
