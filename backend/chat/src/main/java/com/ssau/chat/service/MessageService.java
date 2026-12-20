package com.ssau.chat.service;

import com.ssau.chat.dto.Message.MessageDTO;
import com.ssau.chat.dto.Message.MessageUpdateRequest;
import com.ssau.chat.entity.ChatEntity;
import com.ssau.chat.entity.MessageContent;
import com.ssau.chat.entity.MessageEntity;
import com.ssau.chat.entity.MessageEvent;
import com.ssau.chat.repository.UserRepository;
import com.ssau.chat.repository.ProfileRepository;
import com.ssau.chat.mapper.MessageMapper;
import com.ssau.chat.repository.MessageEventRepository;
import com.ssau.chat.repository.MessageRepository;
import com.ssau.chat.service.utils.ChatServiceHelper;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

@Transactional
@Service
@RequiredArgsConstructor
public class MessageService {

    private final ChatTime time;
    private final UserRepository users;
    private final ProfileRepository profiles;

    private final ChatAccessPolicy accessPolicy;
    private final ChatServiceHelper chatServiceHelper;
    private final MessageRepository messageRepository;
    private final MessageEventRepository events;

    public MessageDTO sendMessage(Long chatId, String content, Long actorId) {
        return sendMessage(chatId, content, actorId, null);
    }

    // The dev generator can supply a historical sentAt. It still uses the live chat cursor.
    public MessageDTO sendMessage(Long chatId, String content, Long actorId, Instant sentAt) {
        lockChat(chatId, actorId);
        accessPolicy.requireMember(chatId, actorId);
        var text = new MessageContent(content);
        long position = events.nextPosition(chatId);
        Instant now = time.now();
        MessageEntity message = MessageEntity.builder()
                .chat(chatServiceHelper.findChatById(chatId))
                .sender(users.getReferenceById(actorId))
                .createdPosition(position)
                .version(1)
                .sentAt(sentAt == null ? now : sentAt)
                .content(text.value())
                .build();
        messageRepository.saveAndFlush(message);
        events.append(MessageEvent.saved(message, position, now));
        return MessageMapper.toDto(message);
    }

    public MessageDTO updateMessage(Long chatId, Long msgId, MessageUpdateRequest request, Long actorId) {
        lockChat(chatId, actorId);
        MessageEntity message = accessPolicy.requireOwnMessage(chatId, msgId, actorId);
        var text = new MessageContent(request.getContent());
        long position = events.nextPosition(chatId);
        Instant now = time.now();
        message.edit(text, now);
        messageRepository.flush();
        events.append(MessageEvent.saved(message, position, now));
        return MessageMapper.toDto(message);
    }

    public void deleteMessage(Long chatId, Long msgId, Long actorId) {
        lockChat(chatId, actorId);
        var message = accessPolicy.requireOwnMessage(chatId, msgId, actorId);
        var event = MessageEvent.deleted(message, events.nextPosition(chatId), time.now());
        messageRepository.delete(message);
        messageRepository.flush();
        events.append(event);
    }

    // ChatService already holds the chat lock and has checked the creator.
    void recordChatDeletion(ChatEntity chat) {
        for (var message : chat.getMessages()) {
            events.append(MessageEvent.deleted(message, events.nextPosition(chat.getId()), time.now()));
        }
        events.removeChatSnapshots(chat.getId());
    }

    private void lockChat(long chatId, long userId) {
        if (!events.lockChatForMember(chatId, userId)) {
            throw new AccessDeniedException("You are not in this chat");
        }
        profiles.lockActive(userId, List.of());
    }

    public List<MessageDTO> getMessagesByChat(Long chatId, Long actorId) {
        accessPolicy.requireMember(chatId, actorId);
        return messageRepository.findByChatId(chatId).stream().map(MessageMapper::toDto).toList();
    }

    public List<MessageDTO> getMessagesBefore(Long chatId, Instant before, int size, Long actorId) {
        accessPolicy.requireMember(chatId, actorId);
        var page = before == null
                ? messageRepository.findLatest(chatId, size)
                : messageRepository.findBefore(chatId, before, size);
        return page.stream().map(MessageMapper::toDto).toList();
    }
}
