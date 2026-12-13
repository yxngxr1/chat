package com.ssau.chat.service;

import com.ssau.chat.dto.Message.MessageDTO;
import com.ssau.chat.dto.Message.MessageUpdateRequest;
import com.ssau.chat.entity.MessageContent;
import com.ssau.chat.entity.MessageEntity;
import com.ssau.chat.entity.UserEntity;
import com.ssau.chat.mapper.MessageMapper;
import com.ssau.chat.repository.MessageRepository;
import com.ssau.chat.service.utils.ChatServiceHelper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

@Transactional
@Service
@RequiredArgsConstructor
public class MessageService {

    private final ChatAccessPolicy accessPolicy;
    private final ChatServiceHelper chatServiceHelper;
    private final MessageRepository messageRepository;

    public MessageDTO sendMessage(Long chatId, String content, UserEntity actor) {
        accessPolicy.requireMember(chatId, actor.getId());
        MessageEntity message = MessageEntity.builder()
                .chat(chatServiceHelper.findChatById(chatId))
                .sender(actor)
                .content(new MessageContent(content).value())
                .build();
        return MessageMapper.toDto(messageRepository.save(message));
    }

    public MessageDTO updateMessage(Long chatId, Long msgId, MessageUpdateRequest request, UserEntity actor) {
        MessageEntity message = accessPolicy.requireOwnMessage(chatId, msgId, actor.getId());
        message.setContent(new MessageContent(request.getContent()).value());
        message.setUpdatedAt(LocalDateTime.now());
        return MessageMapper.toDto(message);
    }

    public void deleteMessage(Long chatId, Long msgId, UserEntity actor) {
        messageRepository.delete(accessPolicy.requireOwnMessage(chatId, msgId, actor.getId()));
    }

    public List<MessageDTO> getMessagesByChat(Long chatId, UserEntity actor) {
        accessPolicy.requireMember(chatId, actor.getId());
        return messageRepository.findByChatId(chatId).stream().map(MessageMapper::toDto).toList();
    }

    public List<MessageDTO> getMessagesBefore(Long chatId, LocalDateTime lastSentAt, int size, UserEntity actor) {
        accessPolicy.requireMember(chatId, actor.getId());
        LocalDateTime before = lastSentAt != null ? lastSentAt : LocalDateTime.now();
        return messageRepository.findMessagesUMOM(chatId, before, size).stream().map(MessageMapper::toDto).toList();
    }
}
