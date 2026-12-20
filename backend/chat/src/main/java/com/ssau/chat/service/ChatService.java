package com.ssau.chat.service;

import com.ssau.chat.dto.Chat.ChatCreateRequest;
import com.ssau.chat.dto.Chat.ChatDTO;
import com.ssau.chat.dto.Chat.ChatUpdateRequest;
import com.ssau.chat.dto.ChatUser.ChatUserCreateRequest;
import com.ssau.chat.dto.ChatUser.ChatUserCreateResponse;
import com.ssau.chat.dto.ChatUser.ChatUserDeleteRequest;
import com.ssau.chat.dto.ChatUser.ChatUserDeleteResponse;
import com.ssau.chat.dto.User.UserDTO;
import com.ssau.chat.entity.ChatEntity;
import com.ssau.chat.entity.ChatUserEntity;
import com.ssau.chat.entity.UserEntity;
import com.ssau.chat.entity.enums.ChatType;
import com.ssau.chat.mapper.ChatMapper;
import com.ssau.chat.repository.ChatRepository;
import com.ssau.chat.repository.ChatUserRepository;
import com.ssau.chat.repository.UserRepository;
import com.ssau.chat.service.utils.ChatServiceHelper;
import com.ssau.chat.service.utils.UserServiceHelper;
import jakarta.persistence.EntityNotFoundException;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import com.ssau.chat.repository.ProfileRepository;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class ChatService {

    private final ChatTime time;
    private final ProfileRepository profiles;

    private final ChatAccessPolicy accessPolicy;
    private final MessageService messageService;

    private final UserServiceHelper userServiceHelper;
    private final ChatServiceHelper chatServiceHelper;

    private final ChatRepository chatRepository;
    private final UserRepository userRepository;
    private final ChatUserRepository chatUserRepository;

    @Transactional
    public ChatDTO createChatWithUsers(ChatCreateRequest chatCreateRequest, Long actorId) {
        var members = chatCreateRequest.getChatType() == ChatType.SELF
                ? List.<Long>of() : chatCreateRequest.getUserIds();
        if (members == null || !profiles.lockActive(actorId, members)) {
            throw new IllegalArgumentException("Invalid participants");
        }
        UserEntity creator = userServiceHelper.findUserById(actorId);

        // Добавляем пользователей в чат в зависимости от типа
        ChatDTO chatDTO = switch (chatCreateRequest.getChatType()) {
            case PRIVATE -> createPrivateChat(chatCreateRequest, creator);
            case GROUP -> createGroupChat(chatCreateRequest, creator);
            case SELF -> createSelfChat(chatCreateRequest, creator);
        };

        return chatDTO;
    }

    public ChatDTO getChatById(Long chatId, Long actorId) {
        accessPolicy.requireMember(chatId, actorId);

        ChatEntity chat = chatServiceHelper.findChatById(chatId);

        return ChatMapper.toDto(chat);
    }

    public List<ChatDTO> getAllChats() {
        return chatRepository.findAll()
                .stream()
                .map(ChatMapper::toDto)
                .collect(Collectors.toList());
    }

    private ChatDTO createPrivateChat(ChatCreateRequest chatCreateRequest, UserEntity creator) {
        Long creatorId = creator.getId();
        List<Long> userIds = chatCreateRequest.getUserIds();

        // Проверяем, что у нас ровно один user в списке (кроме создателя)
        if (userIds == null || userIds.size() != 1) {
            throw new IllegalArgumentException("Private chat must have exactly one other user");
        }
        Long secondUserId = userIds.getFirst();

        // не один и тот же челик
        if (creatorId.equals(secondUserId)) {
            throw new IllegalArgumentException("Creator cannot be the same as the user in private chat");
        }

        if (privateChatExists(creatorId, secondUserId)) {
            throw new IllegalArgumentException("Private chat already exists");
        }
        Set<Long> userIdsSet = new HashSet<>(Set.of(creatorId, secondUserId));
        ChatEntity chatEntity = createChat(chatCreateRequest, userIdsSet, creator);
        createChatUsers(chatEntity, userIdsSet);

        return ChatMapper.toDto(chatEntity);
    }

    private ChatDTO createGroupChat(ChatCreateRequest chatCreateRequest, UserEntity creator) {
        Set<Long> userIds = new HashSet<>(chatCreateRequest.getUserIds());
        userIds.add(creator.getId());

        ChatEntity chatEntity = createChat(chatCreateRequest, userIds, creator);
        createChatUsers(chatEntity, userIds);

        return ChatMapper.toDto(chatEntity);
    }

    private ChatDTO createSelfChat(ChatCreateRequest chatCreateRequest, UserEntity creator) {
        Long creatorId = creator.getId();

        if (getSelfChat(creatorId).isPresent()) {
            throw new IllegalArgumentException("Self chat already exists");
        }
        ChatEntity chatEntity = createChat(chatCreateRequest, new HashSet<>(Set.of(creatorId)), creator);
        createChatUsers(chatEntity, new HashSet<>(Set.of(creatorId)));
        return ChatMapper.toDto(chatEntity);
    }

    private ChatEntity createChat(ChatCreateRequest chatCreateRequest, Set<Long> userIds, UserEntity creator) {

        List<UserDTO> users = userServiceHelper.findUsersByIds(userIds);

        String chatName = users.stream()
                .map(UserDTO::getUsername)
                .collect(Collectors.joining(" "));

        if (chatName.length() > 100) {
            chatName = chatName.substring(0, 100);
        }

        ChatEntity chat = ChatEntity.builder()
                .name(chatName)
                .createdAt(time.now())
                .creator(creator)
                .type(chatCreateRequest.getChatType())
                .build();

        return chatRepository.save(chat);
    }

    private List<Long> createChatUsers(ChatEntity chat, Set<Long> userIds) {

        List<UserEntity> users = userRepository.findAllById(userIds);
        if (users.size() != userIds.size()) {
            throw new IllegalArgumentException("Some user IDs are invalid");
        }

        // Получаем уже существующих участников чата
        Set<Long> existingUserIds = chatUserRepository.findByChatId(chat.getId()).stream()
                .map(chatUser -> chatUser.getId().getUserId())
                .collect(Collectors.toSet());

        List<ChatUserEntity> newUsers = new ArrayList<>();
        for (UserEntity user : users) {
            if (!existingUserIds.contains(user.getId())) {
                newUsers.add(new ChatUserEntity(chat, user, time.now()));
            }
        }

        String newUsersS = newUsers.stream()
                .map(chatUserEntity -> chatUserEntity.getId().getUserId())
                .toList()
                .toString();

        if (!newUsers.isEmpty()) {
            chatUserRepository.saveAll(newUsers); // Сохраняем всех за раз
            log.info("Added {} new users to chat {}", newUsersS, chat.getId());
        }

        return newUsers.stream()
                .map(chatUser -> chatUser.getId().getUserId())
                .toList();
    }

    private List<Long> deleteChatUsers(ChatEntity chat, Set<Long> userIds) {

        List<UserEntity> users = userRepository.findAllById(userIds);
        if (users.size() != userIds.size()) {
            throw new IllegalArgumentException("Some user IDs are invalid");
        }

        List<ChatUserEntity> delUsers = chatUserRepository.findByChatId(chat.getId()).stream()
                .filter(member -> userIds.contains(member.getId().getUserId()))
                .toList();

        String delUsersS = delUsers.stream()
                .map(chatUserEntity -> chatUserEntity.getId().getUserId())
                .toList()
                .toString();
        if (!delUsers.isEmpty()) {
            chatUserRepository.deleteAll(delUsers);
            log.info("Deleted {} users from chat {}", delUsersS, chat.getId());
        }

        return delUsers.stream()
                .map(chatUser -> chatUser.getId().getUserId())
                .toList();
    }


    public boolean privateChatExists(Long userId1, Long userId2) {
        Optional<ChatEntity> chat = chatUserRepository.findPrivateChatBetweenUsers(userId1, userId2); // или Ordered, или JPQL версия
        return chat.isPresent();
    }

    public Optional<ChatEntity> getSelfChat(Long userId) {
        return chatUserRepository.findSelfChat(userId);
    }

    @Transactional
    public ChatUserCreateResponse addUsersToChat(Long chatId, ChatUserCreateRequest chatUserCreateRequest, Long actorId) {
        ChatEntity chat = chatForUpdate(chatId);
        if (chatUserCreateRequest.getUserIds() == null || !profiles.lockActive(actorId, chatUserCreateRequest.getUserIds())) {
            throw new IllegalArgumentException("Invalid participants");
        }
        accessPolicy.requireMember(chatId, actorId);

        if (chat.getType() != ChatType.GROUP) {
            throw new IllegalArgumentException(String.format("Chat type %s is not supported adding users", chat.getType()));
        }

        List<Long> newUsers = createChatUsers(chat, new HashSet<>(chatUserCreateRequest.getUserIds()));

        ChatUserCreateResponse chatUserCreateResponse = ChatUserCreateResponse.builder()
                .chatId(chatId)
                .userIds(newUsers)
                .build();

        return chatUserCreateResponse;
    }

    @Transactional
    public ChatUserDeleteResponse leaveUserFromChat(Long chatId, ChatUserDeleteRequest chatUserDeleteRequest, Long actorId) {
        ChatEntity chat = chatForUpdate(chatId);
        profiles.lockActive(actorId, List.of());
        accessPolicy.requireCreator(chat, actorId);

        if (chat.getType() != ChatType.GROUP) {
            throw new IllegalArgumentException(String.format("Chat type %s is not supported deleting users", chat.getType()));
        }

        if (chatUserDeleteRequest.getUserIds().contains(chat.getCreator().getId())) {
            throw new IllegalArgumentException("The creator must remain in the group");
        }

        List<Long> newUsers = deleteChatUsers(chat, new HashSet<>(chatUserDeleteRequest.getUserIds()));

        ChatUserDeleteResponse chatUserDeleteResponse = ChatUserDeleteResponse.builder()
                .chatId(chatId)
                .userIds(newUsers)
                .build();

        return chatUserDeleteResponse;
    }

    @Transactional
    public void deleteChat(Long chatId, Long actorId) {
        ChatEntity chat = chatForUpdate(chatId);
        profiles.lockActive(actorId, List.of());
        accessPolicy.requireCreator(chat, actorId);

        messageService.recordChatDeletion(chat);
        chatRepository.delete(chat);

    }

    public List<ChatDTO> getAllChatsByUser(Long actorId) {
        return chatUserRepository.findAllChatsByUserId(actorId)
                .stream()
                .map(ChatMapper::toDto)
                .collect(Collectors.toList());
    }

    @Transactional
    public ChatDTO updateChat(Long chatId, ChatUpdateRequest request, Long actorId) {
        ChatEntity chat = chatForUpdate(chatId);
        profiles.lockActive(actorId, List.of());
        if (request.hasDescription() && !Objects.equals(request.getDescription(), chat.getDescription())) {
            accessPolicy.requireCreator(chat, actorId);
            chat.setDescription(request.getDescription());
        }
        if (request.getName() != null) {
            chat.setName(request.getName());
        }
        return ChatMapper.toDto(chat);
    }

    private ChatEntity chatForUpdate(Long chatId) {
        return chatRepository.findForUpdate(chatId)
                .orElseThrow(() -> new EntityNotFoundException("Chat not found"));
    }
}
