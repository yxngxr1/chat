package com.ssau.chat.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ssau.chat.repository.OutboxRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import redis.clients.jedis.JedisPooled;
import redis.clients.jedis.exceptions.JedisException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

@Slf4j
@RequiredArgsConstructor
public class OutboxPublisher {
    private final OutboxRepository outbox;
    private final ObjectMapper json;
    private final ChatTime time;
    private final JedisPooled redis;
    private final String issuer;
    private final String environment;

    @Scheduled(fixedDelay = 500)
    public void publish() throws JsonProcessingException, NoSuchAlgorithmException {
        for (var event : outbox.pending()) {
            var payload = json.writeValueAsString(event);
            try {
                for (String subject : outbox.subjects(event.chatId(), issuer)) {
                    redis.publish(channel(subject), payload);
                }
            } catch (JedisException failure) {
                log.warn("Redis publication pending: {}", failure.getClass().getSimpleName());
                return;
            }
            // Offline users and deleted chats have no listeners. Only command failures need a retry.
            outbox.published(event.eventId(), time.now());
        }
    }

    private String channel(String subject) throws NoSuchAlgorithmException {
        byte[] key = (issuer + '\0' + subject).getBytes(StandardCharsets.UTF_8);
        return "chat:" + environment + ":v1:user:" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(key));
    }
}
