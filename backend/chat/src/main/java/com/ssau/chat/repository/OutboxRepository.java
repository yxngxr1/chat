package com.ssau.chat.repository;

import com.ssau.chat.entity.MessageEvent.Notification;
import com.ssau.chat.entity.OutboxNotification;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class OutboxRepository {
    private final JdbcTemplate db;

    public List<OutboxNotification> pending() {
        return db.query("""
                SELECT type, event_id, chat_id, message_id, position, version, read_position
                FROM message_outbox WHERE published_at IS NULL
                ORDER BY recorded_at, chat_id, position LIMIT 50
                """, (rs, row) -> rs.getString("type").equals("read")
                ? new OutboxNotification.Read("read", rs.getObject("event_id", UUID.class), rs.getLong("chat_id"), rs.getLong("read_position"))
                : new Notification(rs.getString("type"), rs.getObject("event_id", UUID.class),
                rs.getLong("chat_id"), rs.getLong("message_id"), rs.getLong("position"), rs.getLong("version")));
    }

    public List<String> subjects(long chatId, String issuer) {
        return db.queryForList("""
                SELECT u.subject FROM chat_user m JOIN app_user u ON u.id = m.user_id
                WHERE m.chat_id = ? AND u.state = 'ACTIVE' AND u.issuer = ?
                ORDER BY u.id
                """, String.class, chatId, issuer);
    }

    public void published(UUID id, Instant now) {
        db.update("UPDATE message_outbox SET published_at = ? WHERE event_id = ? AND published_at IS NULL",
                now.atOffset(ZoneOffset.UTC), id);
    }
}
