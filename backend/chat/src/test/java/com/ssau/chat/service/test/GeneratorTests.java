package com.ssau.chat.service.test;

import com.ssau.chat.FixedTime;
import com.ssau.chat.PostgresTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.time.OffsetDateTime;

import static org.assertj.core.api.Assertions.*;

@SpringBootTest(properties = {"CHAT_DEMO_GENERATOR_PASSWORD=unused", "chat.demo.username=",
        "chat.demo.email=", "chat.demo.password="})
@ActiveProfiles("dev")
@Import(FixedTime.class)
class GeneratorTests extends PostgresTest {
    @Autowired TestDataGeneratorService generator;
    @Autowired JdbcTemplate db;

    @Test
    void bothGeneratorsUseUtcAndKeepMicroseconds() {
        assertThatIllegalArgumentException().isThrownBy(() -> generator.generateTestData(4, 1, 1));
        generator.generateTestData(10, 1, 1);
        assertThat(db.queryForList("SELECT created_at FROM app_user", OffsetDateTime.class))
                .hasSize(10).allSatisfy(t -> assertThat(t.toInstant()).isEqualTo(FixedTime.EXPECTED));
        assertThat(db.queryForObject("SELECT created_at FROM chat", OffsetDateTime.class).toInstant())
                .isEqualTo(FixedTime.EXPECTED);
        var members = db.queryForList("SELECT joined_at FROM chat_user", OffsetDateTime.class);
        assertThat(members).hasSizeBetween(5, 9).allSatisfy(t ->
                assertThat(t.toInstant()).isBetween(FixedTime.EXPECTED.minusSeconds(29 * 86400), FixedTime.EXPECTED));
        var member = db.queryForMap("SELECT chat_id, user_id FROM chat_user LIMIT 1");
        generator.generateMessagesForChat((Long) member.get("chat_id"), (Long) member.get("user_id"), 2);
        assertThat(db.queryForList("SELECT sent_at FROM message", OffsetDateTime.class))
                .hasSize(members.size() + 2).allSatisfy(t -> {
                    assertThat(t.getNano()).isEqualTo(FixedTime.EXPECTED.getNano());
                    assertThat(t.toInstant()).isBetween(FixedTime.EXPECTED.minusSeconds(367L * 86400), FixedTime.EXPECTED);
                });
    }
}
