package com.ssau.chat.service.test;

import com.ssau.chat.repository.UserRepository;
import com.ssau.chat.service.ChatTime;
import com.ssau.chat.service.MessageService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

@Profile("dev")
@Service
@RequiredArgsConstructor
public class TestDataGeneratorService {
    private final ChatTime time;
    private final JdbcTemplate db;
    private final PasswordEncoder passwordEncoder;
    private final UserRepository users;
    private final MessageService messages;

    @Value("${CHAT_DEMO_GENERATOR_PASSWORD:}")
    private String generatorPassword;
    @Value("${chat.demo.generator.users:1000000}")
    private int userCount;
    @Value("${chat.demo.generator.chats:100000}")
    private int chatCount;
    @Value("${chat.demo.generator.messages-per-user:100}")
    private int messagesPerUser;

    private static final int MIN_USERS_PER_CHAT = 5;
    private static final int MAX_USERS_PER_CHAT = 10;
    private static final int BATCH_SIZE = 100000;
    private static final String FIXED_TEXT_RU = "Время летит быстро, и каждый день приносит новые возможности для роста и самосовершенствования......";
    private static final String FIXED_TEXT_EN = "Time flies quickly, and each day brings new opportunities for growth and self-improvement...........";

    @Transactional
    public void generateTestData() {
        if (userCount < MAX_USERS_PER_CHAT - 1) {
            throw new IllegalArgumentException("Too few users for a full chat");
        }
        if (generatorPassword.isBlank()) {
            throw new IllegalArgumentException("Set CHAT_DEMO_GENERATOR_PASSWORD to generate users");
        }

        // RETURNING scopes the snapshot to this invocation, even on an already populated database.
        var now = time.now().atOffset(ZoneOffset.UTC);
        var userIds = db.queryForList("""
                INSERT INTO app_user (username, email, password, role, created_at)
                SELECT 'user' || i, 'user' || i || '@example.com', ?, 'ROLE_USER', ?
                FROM generate_series(0, ? - 1) i RETURNING id
                """, Long.class, passwordEncoder.encode(generatorPassword), now, userCount);
        var random = ThreadLocalRandom.current();
        Long[] creators = random.ints(chatCount, 0, userIds.size()).mapToObj(userIds::get).toArray(Long[]::new);
        var chatIds = db.queryForList("""
                INSERT INTO chat (name, description, creator_id, created_at, type)
                SELECT 'Chat #' || (i - 1), 'Description for Chat #' || (i - 1), creator, ?,
                       CASE WHEN random() < 0.5 THEN 'GROUP' ELSE 'PRIVATE' END
                FROM unnest(?::bigint[]) WITH ORDINALITY AS c(creator, i) RETURNING id
                """, Long.class, now, creators);

        var members = new ArrayList<Object[]>();
        var counters = new ArrayList<Object[]>();
        var rows = new ArrayList<Object[]>();
        for (long chatId : chatIds) {
            var participants = new HashSet<Long>();
            int size = random.nextInt(MIN_USERS_PER_CHAT, MAX_USERS_PER_CHAT);
            while (participants.size() < size) {
                participants.add(userIds.get(random.nextInt(userIds.size())));
            }
            var history = new ArrayList<Sample>();
            for (long userId : participants) {
                members.add(new Object[]{chatId, userId, now.minusDays(random.nextInt(30))});
                for (int i = 0; i < messagesPerUser; i++) {
                    history.add(sample(userId));
                }
            }
            // Stable sorting preserves insertion order (identity) on equal dates.
            history.sort(Comparator.comparing(Sample::sentAt));
            long position = 0;
            for (Sample sample : history) {
                rows.add(new Object[]{chatId, sample.userId(), sample.content(), sample.sentAt(), ++position});
            }
            counters.add(new Object[]{position, chatId});
            if (rows.size() >= BATCH_SIZE || members.size() >= BATCH_SIZE) {
                insertSnapshot(members, rows, counters);
            }
        }
        insertSnapshot(members, rows, counters);
    }

    private void insertSnapshot(List<Object[]> members, List<Object[]> rows, List<Object[]> counters) {
        if (counters.isEmpty()) return;
        db.batchUpdate("INSERT INTO chat_user (chat_id, user_id, joined_at) VALUES (?, ?, ?)", members);
        db.batchUpdate("""
                INSERT INTO message (chat_id, user_id, content, sent_at, created_position, version)
                VALUES (?, ?, ?, ?, ?, 1)
                """, rows);
        db.batchUpdate("UPDATE chat SET last_position = ? WHERE id = ?", counters);
        members.clear();
        rows.clear();
        counters.clear();
    }

    @Transactional
    public void generateMessagesForChat(Long chatId, Long userId, int messageCount) {
        var actor = users.getReferenceById(userId);
        for (int i = 0; i < messageCount; i++) {
            var sample = sample(userId);
            messages.sendMessage(chatId, sample.content(), actor, sample.sentAt().toInstant());
        }
    }

    private record Sample(long userId, String content, OffsetDateTime sentAt) {}

    private Sample sample(long userId) {
        var random = ThreadLocalRandom.current();
        var sentAt = time.now().atOffset(ZoneOffset.UTC)
                .minusMonths(random.nextInt(12))
                .minusDays(random.nextInt(30))
                .minusSeconds(random.nextInt(86400));
        return new Sample(userId, random.nextBoolean() ? FIXED_TEXT_RU : FIXED_TEXT_EN, sentAt);
    }
}
