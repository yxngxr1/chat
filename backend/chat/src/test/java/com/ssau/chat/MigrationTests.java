package com.ssau.chat;

import com.ssau.chat.service.test.TestDataGeneratorService;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.UUID;

import static org.assertj.core.api.Assertions.*;

class MigrationTests extends PostgresTest {
    private ConfigurableApplicationContext start(String schema) {
        return new SpringApplicationBuilder(ChatApplication.class).run(
                "--server.port=0", "--spring.profiles.active=test",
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
                    SELECT table_name || '.' || column_name || ':' || is_nullable FROM information_schema.columns
                    WHERE table_schema = 'public' AND data_type = 'timestamp with time zone' AND datetime_precision = 6
                    """, String.class)).containsExactlyInAnyOrder("app_user.created_at:NO", "chat.created_at:NO",
                    "chat_user.joined_at:NO", "message.sent_at:NO", "message.updated_at:YES");
            assertThat(db.queryForList("""
                    SELECT pg_get_constraintdef(oid) FROM pg_constraint
                    WHERE connamespace = 'public'::regnamespace AND contype IN ('f', 'u', 'p')
                    AND conrelid <> 'flyway_schema_history'::regclass
                    """, String.class)).containsExactlyInAnyOrder(
                    "PRIMARY KEY (id)", "PRIMARY KEY (id)", "PRIMARY KEY (id)", "PRIMARY KEY (chat_id, user_id)",
                    "UNIQUE (username)", "UNIQUE (email)", "FOREIGN KEY (creator_id) REFERENCES app_user(id)",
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
