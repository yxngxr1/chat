package com.ssau.chat;

import com.ssau.chat.dto.Message.MessageUpdateRequest;
import com.ssau.chat.repository.UserRepository;
import com.ssau.chat.service.MessageService;
import com.ssau.chat.service.test.TestDataGeneratorService;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;

class MigrationTests extends PostgresTest {
    private ConfigurableApplicationContext start(String schema) {
        return new SpringApplicationBuilder(ChatApplication.class).run(
                "--server.port=0", "--spring.profiles.active=test,legacy-auth",
                "--spring.datasource.url=" + postgres.getJdbcUrl(),
                "--spring.datasource.hikari.schema=" + schema,
                "--spring.datasource.username=" + postgres.getUsername(),
                "--spring.datasource.password=" + postgres.getPassword(),
                "--secure.jwt.secret_key=" + UUID.randomUUID(),
                "--security.jwt.access_token_expiration=300",
                "--security.jwt.refresh_token_expiration=600");
    }

    @Test
    void migratesOnceAndKeepsCommittedData() {
        String history = "SELECT checksum FROM flyway_schema_history WHERE version = '1' AND success";
        int checksum;
        long id;
        try (var first = start("public")) {
            assertThat(first.getBeansOfType(TestDataGeneratorService.class)).isEmpty();
            assertThat(first.getEnvironment().getProperty("spring.jpa.hibernate.ddl-auto")).isEqualTo("validate");
            var db = first.getBean(JdbcTemplate.class);
            checksum = db.queryForObject(history, Integer.class);
            assertThat(db.queryForList("""
                    SELECT indexname FROM pg_indexes WHERE tablename='app_user' AND schemaname='public'
                    AND indexdef LIKE 'CREATE UNIQUE%WHERE%issuer IS NULL%ACTIVE%'
                    """, String.class)).containsExactlyInAnyOrder("uq_local_username", "uq_local_email");
            for (String invalid : List.of("NULL,NULL,NULL", "'issuer',NULL,1", "NULL,'subject',1")) {
                assertThatThrownBy(() -> db.update("""
                        INSERT INTO app_user(issuer,subject,profile_iat,username,email,created_at)
                        VALUES (%s,'test','test@example.test',now())
                        """.formatted(invalid))).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
            }
            assertThat(db.queryForList("""
                    SELECT table_name || '.' || column_name || ':' || is_nullable FROM information_schema.columns
                    WHERE table_schema = 'public' AND data_type = 'timestamp with time zone' AND datetime_precision = 6
                    """, String.class)).containsExactlyInAnyOrder("app_user.created_at:NO", "app_user.retry_at:YES", "chat.created_at:NO",
                    "chat_user.joined_at:NO", "message.sent_at:NO", "message.updated_at:YES",
                    "message_change.recorded_at:NO", "message_change.sent_at:YES", "message_change.updated_at:YES",
                    "message_outbox.recorded_at:NO", "message_outbox.published_at:YES", "message_outbox.indexed_at:YES");
            assertThat(db.queryForList("""
                    SELECT pg_get_constraintdef(oid) FROM pg_constraint
                    WHERE connamespace = 'public'::regnamespace AND contype IN ('f', 'u', 'p')
                    AND conrelid <> 'flyway_schema_history'::regclass
                    """, String.class)).containsExactlyInAnyOrder(
                    "PRIMARY KEY (id)", "PRIMARY KEY (id)", "PRIMARY KEY (id)", "PRIMARY KEY (chat_id, user_id)",
                    "PRIMARY KEY (event_id)", "PRIMARY KEY (event_id)", "UNIQUE (chat_id, created_position)",
                    "UNIQUE (chat_id, \"position\")", "UNIQUE (message_id, version)",
                    "UNIQUE (issuer, subject)", "FOREIGN KEY (creator_id) REFERENCES app_user(id)",
                    "FOREIGN KEY (chat_id) REFERENCES chat(id)", "FOREIGN KEY (chat_id) REFERENCES chat(id)",
                    "FOREIGN KEY (user_id) REFERENCES app_user(id)", "FOREIGN KEY (user_id) REFERENCES app_user(id)");
            assertThat(db.queryForObject("SELECT pg_get_indexdef('idx_message_chat_id_sent_at'::regclass)", String.class))
                    .endsWith("(chat_id, sent_at)");
            id = db.queryForObject("""
                    INSERT INTO app_user(username, password, email, role, created_at)
                    VALUES ('owner', 'unused', 'owner@example.test', 'ROLE_USER', '2026-01-01T00:00:00Z') RETURNING id
                    """, Long.class);
        }
        try (var second = start("public")) {
            var db = second.getBean(JdbcTemplate.class);
            assertThat(db.queryForList(history, Integer.class)).containsExactly(checksum);
            assertThat(db.queryForObject("SELECT username FROM app_user WHERE id = ?", String.class, id))
                    .isEqualTo("owner");
        }
    }

    @Test
    void upgradesAnExistingSnapshotAndRecoversFromFailedDdl() throws Exception {
        String schema = "upgrade";
        var config = Flyway.configure().dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .schemas(schema);
        config.target("1").load().migrate();
        int v1;
        try (var connection = postgres.createConnection(""); var sql = connection.createStatement()) {
            connection.setSchema(schema);
            sql.execute("""
                    INSERT INTO app_user(username,password,email,role,created_at)
                    VALUES ('owner','unused','owner@example.test','ROLE_USER',now());
                    INSERT INTO chat(name, creator_id, created_at, type)
                    SELECT i::text,1,now(),'GROUP' FROM generate_series(1,3) i;
                    INSERT INTO chat_user SELECT id,1,now() FROM chat;
                    INSERT INTO message(chat_id,user_id,content,sent_at,updated_at) VALUES
                      (1,1,'edited','2026-03-02 00:00:00.123456Z','2026-03-04 00:00:00Z'),
                      (2,1,'other','2026-04-01 00:00:00Z',NULL),
                      (1,1,'tie','2026-03-02 00:00:00.123456Z',NULL),
                      (1,1,'earlier','2026-03-01 00:00:00Z',NULL);
                    CREATE TABLE message_outbox (unexpected int)
                    """);
            try (var rows = sql.executeQuery("SELECT checksum FROM flyway_schema_history WHERE version='1'")) {
                assertThat(rows.next()).isTrue();
                v1 = rows.getInt(1);
            }
            // Conflict on the final CREATE TABLE must roll back the preceding changes and backfill.
            assertThatThrownBy(() -> config.target("2").load().migrate()).isInstanceOf(FlywayException.class)
                    .hasStackTraceContaining("message_outbox");
            try (var rows = sql.executeQuery("""
                    SELECT count(*) FROM information_schema.columns WHERE table_schema = 'upgrade'
                      AND column_name IN ('last_position','created_position','version') AND table_name IN ('chat','message')
                    """)) {
                assertThat(rows.next()).isTrue();
                assertThat(rows.getInt(1)).isZero();
            }
            sql.execute("DROP TABLE message_outbox");
        }

        String history = "SELECT version,checksum FROM flyway_schema_history WHERE success AND version IN ('1','2','3','4') ORDER BY version";
        List<Map<String, Object>> checksums;
        try (var first = start(schema)) {
            var db = first.getBean(JdbcTemplate.class);
            checksums = db.queryForList(history);
            assertThat(checksums).hasSize(4);
            assertThat(db.queryForList("SELECT read_position FROM chat_user", Long.class)).containsOnly(0L);
            assertThat(checksums.getFirst()).containsEntry("checksum", v1);
            assertThat(db.queryForList("SELECT last_position FROM chat ORDER BY id", Long.class)).containsExactly(3L, 1L, 0L);
            assertThat(db.queryForList("SELECT created_position FROM message ORDER BY id", Long.class))
                    .containsExactly(2L, 1L, 3L, 1L);
            assertThat(db.queryForList("SELECT version FROM message", Long.class)).containsOnly(1L);
            assertThat(db.queryForObject("""
                    SELECT content='edited' AND user_id=1 AND chat_id=1 AND sent_at='2026-03-02 00:00:00.123456Z'
                        AND updated_at='2026-03-04 00:00:00Z' FROM message WHERE id=1
                    """, Boolean.class)).isTrue();
            assertThat(db.queryForList("SELECT * FROM message_change")).isEmpty();
            assertThat(db.queryForList("SELECT * FROM message_outbox")).isEmpty();
            var owner = first.getBean(UserRepository.class).findById(1L).orElseThrow();
            var service = first.getBean(MessageService.class);
            var edit = new MessageUpdateRequest();
            edit.setContent("after");
            service.updateMessage(1L, 1L, edit, owner.getId());
            service.sendMessage(1L, "new", owner.getId());
            service.sendMessage(3L, "first", owner.getId());
            first.getBean(com.ssau.chat.service.ReadService.class).markRead(1L, 1L, owner.getId());
        }
        try (var restart = start(schema)) {
            var db = restart.getBean(JdbcTemplate.class);
            assertThat(db.queryForList(history)).isEqualTo(checksums);
            assertThat(restart.getBean(com.ssau.chat.service.ReadService.class).receipts(1L, 1L).readPosition()).isEqualTo(2);
            assertThat(db.queryForObject("SELECT count(*) FROM message_outbox WHERE type='read'", Integer.class)).isOne();
            assertThat(db.queryForList("SELECT last_position FROM chat ORDER BY id", Long.class)).containsExactly(5L, 1L, 1L);
            assertThat(db.queryForList("""
                    SELECT concat(chat_id, '/', position, '/', version, '/', created_position)
                    FROM message_change JOIN message_outbox USING (event_id, chat_id, position, version)
                    ORDER BY chat_id, position
                    """, String.class)).containsExactly("1/4/2/2", "1/5/1/5", "3/1/1/1");
        }
    }

    @Test
    void refusesToBaselineLegacySchema() throws Exception {
        try (var connection = postgres.createConnection(""); var sql = connection.createStatement()) {
            sql.execute("CREATE SCHEMA legacy");
            sql.execute("CREATE TABLE legacy.chat (created_at timestamp)");
            sql.execute("INSERT INTO legacy.chat VALUES ('2026-01-01 11:00')");
            assertThatThrownBy(() -> {
                try (var ignored = start("legacy")) {
                    fail("Unexpected startup on a non-empty schema");
                }
            }).hasRootCauseInstanceOf(FlywayException.class).hasStackTraceContaining("non-empty schema");
            try (var rows = sql.executeQuery("SELECT created_at FROM legacy.chat")) {
                assertThat(rows.next()).isTrue();
                assertThat(rows.getString(1)).isEqualTo("2026-01-01 11:00:00");
            }
        }
    }
}
