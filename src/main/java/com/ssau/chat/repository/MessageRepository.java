package com.ssau.chat.repository;

import com.ssau.chat.entity.MessageEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface MessageRepository extends JpaRepository<MessageEntity, Long> {

    Optional<MessageEntity> findByIdAndChatId(Long id, Long chatId);

    @Query("SELECT m FROM MessageEntity m WHERE m.chat.id = :chatId ORDER BY m.sentAt DESC")
    List<MessageEntity> findByChatId(Long chatId);

    @Query(value = "SELECT * FROM message m WHERE m.chat_id = :chatId AND m.sent_at < :lastSentAt ORDER BY m.sent_at DESC LIMIT :limit", nativeQuery = true)
    List<MessageEntity> findMessagesUMOM(
            @Param("chatId") Long chatId,
            @Param("lastSentAt") LocalDateTime lastSentAt,
            @Param("limit") int limit);
}