package com.ssau.chat.service;

import com.ssau.chat.dto.Message.Receipts;
import com.ssau.chat.repository.MessageEventRepository;
import com.ssau.chat.repository.MessageRepository;
import com.ssau.chat.repository.ProfileRepository;
import com.ssau.chat.repository.ReadRepository;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@Transactional
@RequiredArgsConstructor
public class ReadService {
    private final MessageEventRepository events;
    private final ProfileRepository profiles;
    private final ChatAccessPolicy access;
    private final MessageRepository messages;
    private final ReadRepository reads;
    private final ChatTime time;

    private void lock(long chatId, long actorId) {
        if (!events.lockChatForMember(chatId, actorId)) {
            throw new AccessDeniedException("You are not in this chat");
        }
        profiles.lockActive(actorId, List.of());
        access.requireMember(chatId, actorId);
    }

    public void markRead(long chatId, long messageId, long actorId) {
        lock(chatId, actorId);
        var message = messages.findByIdAndChatId(messageId, chatId)
                .orElseThrow(() -> new EntityNotFoundException("Message not found in this chat"));
        reads.advance(chatId, actorId, message.getCreatedPosition(), time.now());
    }

    public Receipts receipts(long chatId, long actorId) {
        // Share the existing chat lock to return a coherent state even during membership changes.
        lock(chatId, actorId);
        return reads.receipts(chatId, actorId);
    }
}
