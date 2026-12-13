package com.ssau.chat.service.test;

import com.ssau.chat.entity.ChatUserId;
import com.ssau.chat.entity.enums.ChatType;
import com.ssau.chat.entity.enums.Role;
import com.ssau.chat.service.ChatTime;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

@Slf4j
@Profile("dev")
@Service
@RequiredArgsConstructor
public class TestDataGeneratorService {

    private final ChatTime time;
    private final JdbcTemplate jdbcTemplate;
    private final PasswordEncoder passwordEncoder;

    @Value("${CHAT_DEMO_GENERATOR_PASSWORD:}")
    private String generatorPassword;

    private static final int USER_COUNT = 1000000;   // Количество пользователей
    private static final int CHAT_COUNT = 100000;    // Количество чатов
    private static final int MIN_USERS_PER_CHAT = 5;
    private static final int MAX_USERS_PER_CHAT = 10;
    private static final int MESSAGES_PER_CHAT_USER = 100;

    private static final int BATCH_SIZE = 100000;
    private static final String FIXED_TEXT_RU = "Время летит быстро, и каждый день приносит новые возможности для роста и самосовершенствования......";
    private static final String FIXED_TEXT_EN = "Time flies quickly, and each day brings new opportunities for growth and self-improvement...........";

    @Transactional
    public void generateTestData() {
        generateTestData(USER_COUNT, CHAT_COUNT, MESSAGES_PER_CHAT_USER);
    }

    void generateTestData(int userCount, int chatCount, int messagesPerUser) {
        if (userCount < MAX_USERS_PER_CHAT - 1) {
            throw new IllegalArgumentException("Too few users for a full chat");
        }
        log.info("Generating test data...");

        if (generatorPassword.isBlank()) {
            throw new IllegalArgumentException("Set CHAT_DEMO_GENERATOR_PASSWORD to generate users");
        }
        List<Long> userIds = generateUsers(passwordEncoder.encode(generatorPassword), userCount);
        List<Long> chatsIds = generateChats(userIds, chatCount);
        List<ChatUserId> chatUsers = generateChatUsers(chatsIds, userIds);

        generateMessages(chatUsers, messagesPerUser);
        log.info("Messages generated in count: {}", chatUsers.size() * messagesPerUser);
    }

    private List<Long> generateUsers(String passwordHash, int userCount) {
        log.info("Starting user generation for {} users", userCount);
        String sql = "INSERT INTO app_user (username, email, password, role, created_at) VALUES (?, ?, ?, ?, ?)";

        List<Object[]> users = new ArrayList<>(BATCH_SIZE);
        int totalCount = 0;
        long startTime = System.currentTimeMillis();
        OffsetDateTime now = time.now().atOffset(ZoneOffset.UTC);

        // Генерация пользователей
        for (int i = 0; i < userCount; i++) {
            users.add(new Object[]{
                    "user" + i,
                    "user" + i + "@example.com",
                    passwordHash,
                    Role.ROLE_USER.name(),
                    now
            });

            if (users.size() >= BATCH_SIZE) {
                totalCount = executeBatchInsert(sql, users, totalCount, startTime);
                users.clear();
            }
        }
        if (!users.isEmpty()) {
            executeBatchInsert(sql, users, totalCount, startTime);
        }

        String selectIdsSql = "SELECT id FROM app_user";
        List<Long> ids = jdbcTemplate.queryForList(selectIdsSql, Long.class);

        log.info("Users generated in count: {}", ids.size());
        return ids;
    }

    private List<Long> generateChats(List<Long> users, int chatCount) {
        log.info("Starting chat generation for {} chats", chatCount);
        String sql = "INSERT INTO chat (name, description, creator_id, created_at, type) VALUES (?, ?, ?, ?, ?)";

        List<Object[]> chats = new ArrayList<>(BATCH_SIZE);
        int totalCount = 0;
        long startTime = System.currentTimeMillis();
        Random random = new Random();
        OffsetDateTime now = time.now().atOffset(ZoneOffset.UTC);

        // Генерация чатов
        for (int i = 0; i < chatCount; i++) {
            // Выбираем случайного пользователя как создателя чата
            Long creator = users.get(random.nextInt(users.size()));

            // Добавляем чат в список для батч-вставки
            chats.add(new Object[]{
                    "Chat #" + i,
                    "Description for Chat #" + i,
                    creator,  // предполагаем, что в creator.getId() возвращается id пользователя
                    now,
                    random.nextBoolean() ? ChatType.GROUP.name() : ChatType.PRIVATE.name()
            });

            // Если размер батча достигает BATCH_SIZE, выполняем вставку
            if (chats.size() >= BATCH_SIZE) {
                totalCount = executeBatchInsert(sql, chats, totalCount, startTime);
                chats.clear();
            }
        }

        // Выполняем вставку для оставшихся чатов
        if (!chats.isEmpty()) {
            executeBatchInsert(sql, chats, totalCount, startTime);
        }

        String selectIdsSql = "SELECT id FROM chat";
        List<Long> ids = jdbcTemplate.queryForList(selectIdsSql, Long.class);

        log.info("Chats generated in count: {}", ids.size());
        return ids;
    }

    private List<ChatUserId> generateChatUsers(List<Long> chats, List<Long> users) {
        log.info("Starting chat user generation for {} chats", chats.size() * ((MAX_USERS_PER_CHAT + MIN_USERS_PER_CHAT) / 2));
        String sql = "INSERT INTO chat_user (chat_id, user_id, joined_at) VALUES (?, ?, ?)";

        List<Object[]> chatUsers = new ArrayList<>(BATCH_SIZE);
        int totalCount = 0;
        long startTime = System.currentTimeMillis();
        Random random = new Random();
        OffsetDateTime now = time.now().atOffset(ZoneOffset.UTC);

        for (Long chatId : chats) {
            Set<Long> chatParticipants = new HashSet<>();
            int userCount = random.nextInt(MAX_USERS_PER_CHAT - MIN_USERS_PER_CHAT) + MIN_USERS_PER_CHAT;

            // Выбираем случайных пользователей для чата
            while (chatParticipants.size() < userCount) {
                chatParticipants.add(users.get(random.nextInt(users.size())));
            }

            // Добавляем в список для батч-вставки
            for (Long userId : chatParticipants) {
                chatUsers.add(new Object[]{
                        chatId,
                        userId,
                        now.minusDays(ThreadLocalRandom.current().nextInt(30))
                });

                // Если размер батча достигает BATCH_SIZE, выполняем вставку
                if (chatUsers.size() >= BATCH_SIZE) {
                    totalCount = executeBatchInsert(sql, chatUsers, totalCount, startTime);
                    chatUsers.clear();
                }
            }
        }

        // Выполняем вставку для оставшихся пользователей
        if (!chatUsers.isEmpty()) {
            executeBatchInsert(sql, chatUsers, totalCount, startTime);
        }


        String selectIdsSql = "SELECT chat_id, user_id FROM chat_user";

        List<ChatUserId> chatUserIds = jdbcTemplate.query(selectIdsSql, (rs, rowNum) -> {
            Long chatId = rs.getLong("chat_id");
            Long userId = rs.getLong("user_id");
            return new ChatUserId(chatId, userId);  // Создаем и возвращаем составной идентификатор
        });

        log.info("chat_user records generated in count: {}", chatUserIds.size());

        return chatUserIds;
    }

    public void generateMessagesForChat(Long chatId, Long userId, int messageCount) {
        generateMessages(List.of(new ChatUserId(chatId, userId)), messageCount);
    }

    private void generateMessages(List<ChatUserId> members, int count) {
        String sql = "INSERT INTO message (chat_id, user_id, content, sent_at) VALUES (?, ?, ?, ?)";
        List<Object[]> messages = new ArrayList<>(BATCH_SIZE);
        int totalCount = 0;
        long startTime = System.currentTimeMillis();
        ThreadLocalRandom random = ThreadLocalRandom.current();
        for (ChatUserId member : members) {
            for (int i = 0; i < count; i++) {
                OffsetDateTime sentAt = time.now().atOffset(ZoneOffset.UTC)
                        .minusMonths(random.nextInt(12))
                        .minusDays(random.nextInt(30))
                        .minusSeconds(random.nextInt(86400));
                String text = random.nextBoolean() ? FIXED_TEXT_RU : FIXED_TEXT_EN;
                messages.add(new Object[]{member.getChatId(), member.getUserId(), text, sentAt});
                if (messages.size() >= BATCH_SIZE) {
                    totalCount = executeBatchInsert(sql, messages, totalCount, startTime);
                    messages.clear();
                }
            }
        }
        if (!messages.isEmpty()) {
            executeBatchInsert(sql, messages, totalCount, startTime);
        }
    }

    protected int executeBatchInsert(String sql, List<Object[]> batchArgs, int totalCount, long startTime) {
        jdbcTemplate.batchUpdate(sql, batchArgs);
        totalCount += batchArgs.size();
        long elapsedTime = (System.currentTimeMillis() - startTime) / 1000;
        log.info("Batch saved: {}, Total saved: {} (Elapsed time: {} s)",
                batchArgs.size(), totalCount, elapsedTime);
        return totalCount;
    }
}
