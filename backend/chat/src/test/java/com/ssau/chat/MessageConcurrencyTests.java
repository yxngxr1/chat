package com.ssau.chat;

import com.ssau.chat.dto.ChatUser.ChatUserDeleteRequest;
import com.ssau.chat.dto.Message.MessageUpdateRequest;
import com.ssau.chat.entity.ChatEntity;
import com.ssau.chat.entity.ChatUserEntity;
import com.ssau.chat.entity.UserEntity;
import com.ssau.chat.entity.enums.ChatType;
import com.ssau.chat.entity.enums.Role;
import com.ssau.chat.repository.ChatRepository;
import com.ssau.chat.repository.ChatUserRepository;
import com.ssau.chat.repository.UserRepository;
import com.ssau.chat.service.ChatService;
import com.ssau.chat.service.MessageService;
import jakarta.persistence.EntityNotFoundException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import com.ssau.chat.dto.Chat.ChatUpdateRequest;
import com.ssau.chat.dto.ChatUser.ChatUserCreateRequest;
import com.ssau.chat.repository.DeletionRepository;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.*;
import static org.awaitility.Awaitility.await;

@org.springframework.test.context.ActiveProfiles("legacy-auth")
@SpringBootTest
@Import(FixedTime.class)
class MessageConcurrencyTests extends PostgresTest {
    @Autowired JdbcTemplate db;
    @Autowired DeletionRepository deletions;
    @Autowired TransactionTemplate tx;
    @Autowired MessageService messages;
    @Autowired com.ssau.chat.service.ReadService reads;
    @Autowired ChatService chatService;
    @Autowired UserRepository users;
    @Autowired ChatRepository chats;
    @Autowired ChatUserRepository members;

    UserEntity owner, member;
    long chat;

    @BeforeEach
    void prepare() {
        db.execute("TRUNCATE app_user, chat, message_change, message_outbox CASCADE");
        owner = account("owner");
        member = account("member");
        chat = group();
    }

    private UserEntity account(String name) {
        return users.save(UserEntity.builder().createdAt(FIXTURE_TIME).username(name).email(name + "@evt.test")
                .password("unused").role(Role.ROLE_USER).build());
    }

    private long group() {
        var group = chats.save(ChatEntity.builder().name("group").createdAt(FIXTURE_TIME)
                .creator(owner).type(ChatType.GROUP).build());
        members.saveAll(List.of(new ChatUserEntity(group, owner, FIXTURE_TIME),
                new ChatUserEntity(group, member, FIXTURE_TIME)));
        return group.getId();
    }

    private long cursor() {
        return db.queryForObject("SELECT last_position FROM chat WHERE id=?", Long.class, chat);
    }

    private List<String> changesAfter(long position) {
        return db.queryForList("""
                SELECT concat(position, '/', version, '/', type, '/', content)
                FROM message_change JOIN message_outbox USING (event_id, chat_id, position, version, type)
                WHERE chat_id=? AND position > ? ORDER BY position
                """, String.class, chat, position);
    }

    // Hold A's real service transaction open until PostgreSQL confirms that B is waiting for it.
    private void race(Runnable a, Runnable b, Runnable whileBlocked, boolean rollback) throws Exception {
        var ready = new CompletableFuture<Integer>();
        var waiting = new CompletableFuture<Integer>();
        var finish = new CompletableFuture<Void>();
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> tx.executeWithoutResult(status -> {
                a.run();
                ready.complete(db.queryForObject("SELECT pg_backend_pid()", Integer.class));
                finish.orTimeout(20, TimeUnit.SECONDS).join();
                if (rollback) status.setRollbackOnly();
            }));
            try {
                int pidA = ready.get(10, TimeUnit.SECONDS);
                var second = pool.submit(() -> tx.executeWithoutResult(status -> {
                    waiting.complete(db.queryForObject("SELECT pg_backend_pid()", Integer.class));
                    b.run();
                }));
                int pidB = waiting.get(5, TimeUnit.SECONDS);
                await().atMost(Duration.ofSeconds(5)).until(() ->
                        db.queryForObject("SELECT ? = ANY(pg_blocking_pids(?))", Boolean.class, pidA, pidB));
                whileBlocked.run();
                finish.complete(null);
                first.get(5, TimeUnit.SECONDS);
                second.get(5, TimeUnit.SECONDS);
            } finally {
                finish.complete(null);
            }
        }
    }

    @Test
    void deletionWaitsForSendAndNeverLeavesMembership() throws Exception {
        long id = member.getId();
        race(() -> messages.sendMessage(chat, "accepted", id), () -> deletions.begin(id, false, id),
                () -> assertThat(cursor()).isZero(), false);
        assertThat(changesAfter(0)).hasSize(1);
        assertThat(deletions.completed(id)).isTrue();
        assertThat(db.queryForObject("SELECT count(*) FROM chat_user WHERE user_id=?", Integer.class, id)).isZero();
        assertThatThrownBy(() -> messages.sendMessage(chat, "after", id)).isInstanceOf(AccessDeniedException.class);
        assertThat(cursor()).isOne();
    }

    @Test
    void deletionFirstBlocksSendAfterTheChatLock() {
        long id = member.getId();
        assertThatThrownBy(() -> race(() -> deletions.begin(id, false, id),
                () -> messages.sendMessage(chat, "late", id), () -> assertThat(cursor()).isZero(), false))
                .hasRootCauseInstanceOf(InsufficientAuthenticationException.class);
        assertThat(changesAfter(0)).isEmpty();
    }

    @Test
    void cannotInviteAnAccountDeletedWhileWaiting() {
        long target = account("third").getId();
        var request = new ChatUserCreateRequest(List.of(target));
        assertThatThrownBy(() -> race(() -> deletions.begin(target, false, target),
                () -> chatService.addUsersToChat(chat, request, owner.getId()), () -> {}, false))
                .hasRootCauseInstanceOf(IllegalArgumentException.class);
        assertThat(db.queryForObject("SELECT count(*) FROM chat_user WHERE user_id=?", Integer.class, target)).isZero();
    }

    @Test
    void openRenameStillChecksActivityAfterWaiting() throws Exception {
        long outsider = account("outsider").getId();
        var rename = new ChatUpdateRequest();
        rename.setName("new");
        assertThatThrownBy(() -> race(() -> deletions.begin(outsider, false, outsider),
                () -> chatService.updateChat(chat, rename, outsider), () -> {}, false))
                .hasRootCauseInstanceOf(InsufficientAuthenticationException.class);
        assertThat(chats.findById(chat).orElseThrow().getName()).isEqualTo("group");
        long second = account("second").getId();
        race(() -> chatService.updateChat(chat, rename, second),
                () -> deletions.begin(second, false, second), () -> {}, false);
        assertThat(chats.findById(chat).orElseThrow().getName()).isEqualTo("new");
    }

    @Test
    void opposingAdminsUseOneOrderAndRecheckTheCaller() {
        long a = owner.getId(), b = member.getId();
        db.update("UPDATE app_user SET role='ROLE_ADMIN'");
        assertThatThrownBy(() -> race(() -> deletions.begin(a, true, b),
                () -> deletions.begin(b, true, a), () -> {}, false))
                .hasRootCauseInstanceOf(InsufficientAuthenticationException.class);
        assertThat(deletions.completed(a)).isFalse();
        assertThat(deletions.completed(b)).isTrue();
        assertThat(db.queryForList("SELECT user_id FROM chat_user", Long.class)).containsExactly(a);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void sameChatWaitsButAnotherChatAndReaderCanProceed(boolean rollback) throws Exception {
        long other = group();
        messages.sendMessage(chat, "initial", owner.getId());
        race(() -> messages.sendMessage(chat, "A", owner.getId()),
                () -> messages.sendMessage(chat, "B", member.getId(), FIXTURE_TIME),
                () -> {
                    assertThat(cursor()).isOne();
                    assertThat(changesAfter(1)).isEmpty();
                    tx.executeWithoutResult(status -> {
                        db.execute("SET LOCAL lock_timeout='2s'");
                        messages.sendMessage(other, "C", owner.getId());
                    });
                    assertThat(db.queryForObject("SELECT position FROM message_change WHERE chat_id=?",
                            Long.class, other)).isOne();
                }, rollback);
        if (rollback) {
            assertThat(cursor()).isEqualTo(2);
            assertThat(changesAfter(1)).containsExactly("2/1/message.created/B");
        } else {
            assertThat(cursor()).isEqualTo(3);
            assertThat(changesAfter(1)).containsExactly("2/1/message.created/A", "3/1/message.created/B");
        }
        // B is older by timestamp and newest by its creation cursor.
        assertThat(db.queryForObject("""
                SELECT content FROM message WHERE chat_id=? ORDER BY created_position DESC LIMIT 1
                """, String.class, chat)).isEqualTo("B");
    }

    private void edit(long id, String content) {
        var request = new MessageUpdateRequest();
        request.setContent(content);
        messages.updateMessage(chat, id, request, owner.getId());
    }

    @Test
    void editsReadTheVersionAfterWaiting() throws Exception {
        long id = messages.sendMessage(chat, "initial", owner.getId()).getId();
        race(() -> edit(id, "A"), () -> edit(id, "B"), () -> assertThat(cursor()).isOne(), false);
        assertThat(changesAfter(1)).containsExactly("2/2/message.updated/A", "3/3/message.updated/B");
        assertThat(db.queryForObject("SELECT created_position FROM message WHERE id=?", Long.class, id)).isOne();
    }

    @Test
    void lateEditCannotResurrectDeletedMessage() {
        long id = messages.sendMessage(chat, "initial", owner.getId()).getId();
        assertThatThrownBy(() -> race(() -> messages.deleteMessage(chat, id, owner.getId()),
                () -> edit(id, "late"), () -> assertThat(cursor()).isOne(), false))
                .hasRootCauseInstanceOf(EntityNotFoundException.class);
        assertThat(changesAfter(1)).containsExactly("2/2/message.deleted/");
        assertThat(db.queryForList("SELECT * FROM message")).isEmpty();
        assertThat(cursor()).isEqualTo(2);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void concurrentReadsKeepTheMaximumAndEmitOnlyAdvances(boolean newerFirst) throws Exception {
        var older = messages.sendMessage(chat, "older", owner.getId());
        var newer = messages.sendMessage(chat, "newer", owner.getId());
        long a = newerFirst ? newer.getId() : older.getId();
        long b = newerFirst ? older.getId() : newer.getId();
        race(() -> reads.markRead(chat, a, member.getId()), () -> reads.markRead(chat, b, member.getId()),
                () -> assertThat(db.queryForObject("SELECT count(*) FROM message_outbox WHERE type='read'", Integer.class)).isZero(), false);
        assertThat(reads.receipts(chat, member.getId()).readPosition()).isEqualTo(newer.getCreatedPosition());
        assertThat(db.queryForObject("SELECT count(*) FROM message_outbox WHERE type='read'", Integer.class))
                .isEqualTo(newerFirst ? 1 : 2);
    }

    @Test
    void readRechecksMembershipAfterRemoval() {
        var message = messages.sendMessage(chat, "stored", owner.getId());
        var removal = new ChatUserDeleteRequest(List.of(member.getId()));
        assertThatThrownBy(() -> race(() -> chatService.leaveUserFromChat(chat, removal, owner.getId()),
                () -> reads.markRead(chat, message.getId(), member.getId()), () -> {}, false))
                .hasRootCauseInstanceOf(AccessDeniedException.class);
        assertThat(db.queryForList("SELECT * FROM message_outbox WHERE type='read'")).isEmpty();
    }

    @Test
    void membershipIsRecheckedAfterWaitingForRemoval() {
        var removal = new ChatUserDeleteRequest(List.of(member.getId()));
        assertThatThrownBy(() -> race(() -> chatService.leaveUserFromChat(chat, removal, owner.getId()),
                () -> messages.sendMessage(chat, "late", member.getId()), () -> assertThat(cursor()).isZero(), false))
                .hasRootCauseInstanceOf(AccessDeniedException.class);
        assertThat(cursor()).isZero();
        assertThat(changesAfter(0)).isEmpty();
    }
}
