package com.ssau.chat.service;

import com.ssau.chat.dto.User.UserDTO;
import com.ssau.chat.entity.UserEntity;
import com.ssau.chat.mapper.UserMapper;
import com.ssau.chat.repository.UserRepository;
import com.ssau.chat.service.utils.UserServiceHelper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class UserService {
    private final ChatUserService chatUserService;
    private final ChatAccessPolicy accessPolicy;
    private final UserServiceHelper userServiceHelper;
    private final UserRepository userRepository;

    public UserDTO getUserById(Long id) {
        UserEntity user = userServiceHelper.findUserById(id);
        return UserMapper.toDto(user);
    }

    public List<UserDTO> getAllUsers() {
        return userRepository
                .findActiveUsers().stream()
                .map(UserMapper::toDto)
                .collect(Collectors.toList());
    }

    public List<UserDTO> searchUsers(String keyword) {
        return userRepository
                .searchByUsername(keyword).stream()
                .map(UserMapper::toDto)
                .collect(Collectors.toList());
    }

    public List<UserDTO> getAllUsersByChatId(Long chatId, long actorId) {
        accessPolicy.requireMember(chatId, actorId);
        return chatUserService.findAllUsersByChatId(chatId);
    }
}
