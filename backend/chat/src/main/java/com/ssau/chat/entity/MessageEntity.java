package com.ssau.chat.entity;

import jakarta.persistence.*;
import lombok.*;
import java.time.Instant;

@Entity
@Table(name = "message",
    indexes = {
        @Index(name = "idx_message_chat_id_sent_at", columnList = "chat_id, sent_at")
    }
)
@Getter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class MessageEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id")
    private Long id;

    @Column(name = "created_position", nullable = false, updatable = false)
    private long createdPosition;

    @Column(nullable = false)
    private long version;

    @ManyToOne()
    @JoinColumn(name = "chat_id", nullable = false)
    private ChatEntity chat; // Чат, к которому относится сообщение

    @ManyToOne()
    @JoinColumn(name = "user_id", nullable = false)
    private UserEntity sender; // Отправитель сообщения

    @Column(name = "content", nullable = false, length = MessageContent.MAX_LENGTH)
    private String content; // Текст сообщения

    @Column(name = "sent_at", nullable = false, updatable = false)
    private Instant sentAt;

    @Column(name = "updated_at")
    private Instant updatedAt;

    public void edit(MessageContent text, Instant at) {
        content = text.value();
        updatedAt = at;
        version++;
    }
}

