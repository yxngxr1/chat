package com.ssau.chat.repository;

import com.ssau.chat.entity.MessageEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class MessageEventRepository {
    private final JdbcTemplate db;

    // Filter outsiders before taking the lock. Recheck membership after any wait.
    public boolean lockChatForMember(long chatId, long userId) {
        return !db.queryForList("""
                SELECT id FROM chat WHERE id = ?
                  AND EXISTS (SELECT FROM chat_user WHERE chat_id = chat.id AND user_id = ?)
                FOR UPDATE OF chat
                """, Long.class, chatId, userId).isEmpty();
    }

    public long nextPosition(long chatId) {
        return db.queryForObject("""
                UPDATE chat SET last_position = last_position + 1 WHERE id = ? RETURNING last_position
                """, Long.class, chatId);
    }

    public void append(MessageEvent event) {
        var n = event.notification();
        var s = event.snapshot();
        db.update("""
                INSERT INTO message_change
                    (event_id, chat_id, message_id, position, version, type, recorded_at,
                     user_id, content, sent_at, updated_at, created_position)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, n.eventId(), n.chatId(), n.messageId(), n.position(), n.version(), n.type(), utc(event.recordedAt()),
                s == null ? null : s.userId(), s == null ? null : s.content(), s == null ? null : utc(s.sentAt()),
                s == null ? null : utc(s.updatedAt()), s == null ? null : s.createdPosition());
        db.update("""
                INSERT INTO message_outbox (event_id, chat_id, message_id, position, version, type, recorded_at)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """, n.eventId(), n.chatId(), n.messageId(), n.position(), n.version(), n.type(), utc(event.recordedAt()));
    }

    public void removeChatSnapshots(long chatId) {
        db.update("DELETE FROM message_change WHERE chat_id = ? AND type <> 'message.deleted'", chatId);
    }

    private static OffsetDateTime utc(Instant time) {
        return time == null ? null : time.atOffset(ZoneOffset.UTC);
    }
}
