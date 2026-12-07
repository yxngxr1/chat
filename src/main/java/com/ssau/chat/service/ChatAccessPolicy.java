package com.ssau.chat.service;

import com.ssau.chat.entity.ChatEntity;
import com.ssau.chat.entity.MessageEntity;
import com.ssau.chat.repository.ChatUserRepository;
import com.ssau.chat.repository.MessageRepository;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional
public class ChatAccessPolicy {
    private final ChatUserRepository members;
    private final MessageRepository messages;

    public void requireMember(Long chatId, Long userId) {
        if (members.findByChatIdAndUserId(chatId, userId).isEmpty()) {
            throw new AccessDeniedException("You are not in this chat");
        }
    }

    public void requireCreator(ChatEntity chat, Long userId) {
        requireMember(chat.getId(), userId);
        if (!chat.getCreator().getId().equals(userId)) {
            throw new AccessDeniedException("Only the chat creator can perform this action");
        }
    }

    public MessageEntity requireOwnMessage(Long chatId, Long messageId, Long userId) {
        requireMember(chatId, userId);
        MessageEntity message = messages.findByIdAndChatId(messageId, chatId)
                .orElseThrow(() -> new EntityNotFoundException("Message not found in this chat"));
        if (!message.getSender().getId().equals(userId)) {
            throw new AccessDeniedException("Only the sender can change this message");
        }
        return message;
    }
}
