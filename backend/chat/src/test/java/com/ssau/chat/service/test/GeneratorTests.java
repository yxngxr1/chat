package com.ssau.chat.service.test;

import com.ssau.chat.FixedTime;
import com.ssau.chat.PostgresTest;
import com.ssau.chat.repository.UserRepository;
import com.ssau.chat.service.MessageService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.OffsetDateTime;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.springframework.transaction.support.TransactionTemplate;
import com.ssau.chat.repository.DeletionRepository;
import static org.awaitility.Awaitility.await;

import static org.assertj.core.api.Assertions.*;

@SpringBootTest(properties = {"CHAT_DEMO_GENERATOR_PASSWORD=unused", "chat.demo.username=",
        "chat.demo.email=", "chat.demo.password=", "chat.demo.generator.users=10",
        "chat.demo.generator.chats=1", "chat.demo.generator.messages-per-user=1"})
@ActiveProfiles({"dev", "legacy-auth"})
@Import(FixedTime.class)
class GeneratorTests extends PostgresTest {
    @Autowired TestDataGeneratorService generator;
    @Autowired MessageService messages;
    @Autowired UserRepository users;
    @Autowired JdbcTemplate db;
    @Autowired TransactionTemplate tx;
    @Autowired DeletionRepository deletions;

    @BeforeEach
    void reset() {
        db.execute("TRUNCATE app_user, chat, message_change, message_outbox CASCADE");
    }

    @Test
    void rejectsUndersizedUserPool() {
        ReflectionTestUtils.setField(generator, "userCount", 4);
        try {
            assertThatIllegalArgumentException().isThrownBy(generator::generateTestData);
        } finally {
            ReflectionTestUtils.setField(generator, "userCount", 10);
        }
    }

    @Test
    void bothGeneratorsUseUtcAndKeepMicroseconds() {
        generator.generateTestData();
        assertThat(db.queryForList("SELECT created_at FROM app_user", OffsetDateTime.class))
                .hasSize(10).allSatisfy(t -> assertThat(t.toInstant()).isEqualTo(FixedTime.EXPECTED));
        assertThat(db.queryForObject("SELECT created_at FROM chat", OffsetDateTime.class).toInstant())
                .isEqualTo(FixedTime.EXPECTED);
        var members = db.queryForList("SELECT joined_at FROM chat_user", OffsetDateTime.class);
        assertThat(members).hasSizeBetween(5, 9).allSatisfy(t ->
                assertThat(t.toInstant()).isBetween(FixedTime.EXPECTED.minusSeconds(29 * 86400), FixedTime.EXPECTED));
        assertThat(db.queryForObject("SELECT last_position FROM chat", Long.class)).isEqualTo((long) members.size());
        assertThat(db.queryForList("SELECT created_position FROM message ORDER BY sent_at, id", Long.class))
                .containsExactlyElementsOf(java.util.stream.LongStream.rangeClosed(1, members.size()).boxed().toList());
        assertThat(db.queryForList("SELECT * FROM message_outbox")).isEmpty();
        assertThat(db.queryForList("SELECT * FROM message_change")).isEmpty();
        var member = db.queryForMap("SELECT chat_id, user_id FROM chat_user LIMIT 1");
        generator.generateMessagesForChat((Long) member.get("chat_id"), (Long) member.get("user_id"), 2);
        assertThat(db.queryForList("SELECT position FROM message_change ORDER BY position", Long.class))
                .containsExactly(members.size() + 1L, members.size() + 2L);
        assertThat(db.queryForList("SELECT event_id FROM message_outbox")).hasSize(2);
        assertThat(db.queryForList("SELECT sent_at FROM message", OffsetDateTime.class))
                .hasSize(members.size() + 2).allSatisfy(t -> {
                    assertThat(t.getNano()).isEqualTo(FixedTime.EXPECTED.getNano());
                    assertThat(t.toInstant()).isBetween(FixedTime.EXPECTED.minusSeconds(367L * 86400), FixedTime.EXPECTED);
                });
    }

    @Test
    void snapshotLeavesExistingConversationsIntactAndNextSendAdvancesCursor() {
        db.execute("""
                INSERT INTO app_user(username,password,email,role,created_at)
                VALUES ('existing','unused','existing@test.invalid','ROLE_USER',now());
                INSERT INTO chat(name,creator_id,created_at,type)
                SELECT 'existing',id,now(),'SELF' FROM app_user;
                INSERT INTO chat_user SELECT id,creator_id,now() FROM chat
                """);
        long oldChat = db.queryForObject("SELECT id FROM chat", Long.class);
        messages.sendMessage(oldChat, "existing", users.findByUsername("existing").orElseThrow().getId());
        generator.generateTestData();
        assertThat(db.queryForObject("SELECT count(*) FROM chat_user WHERE chat_id=?", Integer.class, oldChat)).isOne();
        assertThat(db.queryForObject("SELECT last_position FROM chat WHERE id=?", Long.class, oldChat)).isOne();
        assertThat(db.queryForList("SELECT content FROM message WHERE chat_id=?", String.class, oldChat))
                .containsExactly("existing");
        var row = db.queryForMap("SELECT chat_id,user_id FROM chat_user WHERE chat_id<>? LIMIT 1", oldChat);
        long chat = (Long) row.get("chat_id");
        long n = db.queryForObject("SELECT last_position FROM chat WHERE id=?", Long.class, chat);
        messages.sendMessage(chat, "next", users.findById((Long) row.get("user_id")).orElseThrow().getId());
        assertThat(db.queryForObject("SELECT position FROM message_outbox WHERE chat_id=?", Long.class, chat))
                .isEqualTo(n + 1);
    }

    @Test
    void deletionDuringGenerationCannotRestorePreviousMembership() throws Exception {
        long id = db.queryForObject("""
                INSERT INTO app_user(username,password,email,role,created_at)
                VALUES ('prior','unused','prior@test.invalid','ROLE_USER',now()) RETURNING id
                """, Long.class);
        long chat = db.queryForObject("""
                INSERT INTO chat(name,creator_id,created_at,type) VALUES ('old',?,now(),'SELF') RETURNING id
                """, Long.class, id);
        db.update("INSERT INTO chat_user VALUES (?,?,now())", chat, id);
        db.execute("""
                CREATE FUNCTION pause_snapshot() RETURNS trigger LANGUAGE plpgsql AS $gate$
                BEGIN PERFORM pg_advisory_xact_lock(1902); RETURN NEW; END; $gate$;
                CREATE TRIGGER pause_snapshot BEFORE INSERT ON chat
                FOR EACH ROW EXECUTE FUNCTION pause_snapshot()
                """);
        try {
            var generated = tx.execute(status -> {
                db.execute("SELECT pg_advisory_xact_lock(1902)");
                var task = CompletableFuture.runAsync(generator::generateTestData);
                await().until(() -> db.queryForObject("""
                        SELECT EXISTS(SELECT FROM pg_locks WHERE locktype='advisory' AND objid=1902 AND NOT granted)
                        """, Boolean.class));
                deletions.begin(id, false, id);
                return task;
            });
            generated.get(5, TimeUnit.SECONDS);
            assertThat(deletions.completed(id)).isTrue();
            assertThat(db.queryForList("SELECT user_id FROM chat_user WHERE user_id=?", Long.class, id)).isEmpty();
            assertThat(db.queryForList("SELECT user_id FROM message WHERE user_id=?", Long.class, id)).isEmpty();
            assertThat(db.queryForObject("SELECT count(*) FROM message", Integer.class)).isPositive();
        } finally {
            db.execute("DROP TRIGGER pause_snapshot ON chat; DROP FUNCTION pause_snapshot()");
        }
    }

    @Test
    void snapshotFailureRollsBackUsersChatsAndMessages() {
        // The counter update runs after the first message batch.
        db.execute("ALTER TABLE chat ADD CONSTRAINT reject_snapshot CHECK (last_position = 0)");
        try {
            assertThatThrownBy(generator::generateTestData).hasStackTraceContaining("reject_snapshot");
            for (String table : new String[]{"app_user", "chat", "chat_user", "message", "message_change", "message_outbox"}) {
                assertThat(db.queryForList("SELECT * FROM " + table)).isEmpty();
            }
        } finally {
            db.execute("ALTER TABLE chat DROP CONSTRAINT reject_snapshot");
        }
    }

    @Test
    void failureOnSecondLiveEventRollsBackTheWholeBatch() {
        generator.generateTestData();
        var member = db.queryForMap("SELECT chat_id, user_id FROM chat_user LIMIT 1");
        long position = db.queryForObject("SELECT last_position FROM chat", Long.class);
        db.execute("ALTER TABLE message_outbox ADD CONSTRAINT reject_second CHECK (position <= " + (position + 1) + ")");
        try {
            assertThatThrownBy(() -> generator.generateMessagesForChat(
                    (Long) member.get("chat_id"), (Long) member.get("user_id"), 2))
                    .hasStackTraceContaining("reject_second");
            assertThat(db.queryForObject("SELECT last_position FROM chat", Long.class)).isEqualTo(position);
            assertThat(db.queryForObject("SELECT count(*) FROM message", Long.class)).isEqualTo(position);
            assertThat(db.queryForList("SELECT * FROM message_change")).isEmpty();
            assertThat(db.queryForList("SELECT * FROM message_outbox")).isEmpty();
        } finally {
            db.execute("ALTER TABLE message_outbox DROP CONSTRAINT reject_second");
        }
    }
}
