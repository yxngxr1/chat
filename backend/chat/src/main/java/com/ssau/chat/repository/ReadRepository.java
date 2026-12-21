package com.ssau.chat.repository;

import com.ssau.chat.dto.Message.Receipts;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class ReadRepository {
    private final JdbcTemplate db;

    public void advance(long chatId, long userId, long position, Instant now) {
        int changed = db.update("""
                UPDATE chat_user SET read_position = ?
                WHERE chat_id = ? AND user_id = ? AND read_position < ?
                """, position, chatId, userId, position);
        if (changed == 0) return;
        db.update("""
                INSERT INTO message_outbox(event_id, chat_id, type, read_position, recorded_at)
                VALUES (?, ?, 'read', ?, ?)
                """, UUID.randomUUID(), chatId, position, now.atOffset(ZoneOffset.UTC));
    }

    public Receipts receipts(long chatId, long userId) {
        var participants = db.query("""
                SELECT user_id, read_position FROM chat_user WHERE chat_id = ? ORDER BY user_id
                """, (rs, row) -> new Receipts.Participant(rs.getLong(1), rs.getLong(2)), chatId);
        long position = participants.stream().filter(p -> p.userId() == userId).findFirst().orElseThrow().readPosition();
        long unread = db.queryForObject("""
                SELECT count(*) FROM message WHERE chat_id = ? AND user_id <> ? AND created_position > ?
                """, Long.class, chatId, userId, position);
        return new Receipts(position, unread, participants);
    }
}
