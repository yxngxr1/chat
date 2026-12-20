package com.ssau.chat.service;

import com.ssau.chat.dto.User.UserCreateRequest;
import com.ssau.chat.dto.User.UserUpdateRequest;
import com.ssau.chat.entity.UserEntity;
import com.ssau.chat.entity.enums.Role;
import com.ssau.chat.repository.UserRepository;
import com.ssau.chat.service.utils.UserServiceHelper;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import com.ssau.chat.repository.ProfileRepository;
import org.springframework.context.annotation.Profile;
import org.springframework.transaction.annotation.Transactional;

@Service
@Profile("legacy-auth")
@Transactional
@RequiredArgsConstructor
public class AuthService {
    private final ChatTime time;
    private final PasswordEncoder passwordEncoder;
    private final UserServiceHelper userServiceHelper;
    private final UserRepository userRepository;

    public long createUser(UserCreateRequest userCreateRequest) {

        if (userServiceHelper.userExistByUsername(userCreateRequest.getUsername())) {
            throw new IllegalArgumentException("Username is already taken");
        }

        if (userServiceHelper.userExistByEmail(userCreateRequest.getEmail())) {
            throw new IllegalArgumentException("Email is already taken");
        }

        UserEntity userEntity = UserEntity.builder()
                .username(userCreateRequest.getUsername())
                .email(userCreateRequest.getEmail())
                .role(Role.ROLE_USER)
                .password(passwordEncoder.encode(userCreateRequest.getPassword()))
                .createdAt(time.now())
                .build();

        return userRepository.save(userEntity).getId();
    }

    public long updateUser(UserUpdateRequest userUpdateRequest, long actorId) {
        UserEntity user = userRepository.lockLocal(actorId).orElseThrow(ProfileRepository::inactive);

        if (userUpdateRequest.getUsername() != null &&
                !userUpdateRequest.getUsername().equals(user.getUsername())) {
            if (userServiceHelper.userExistByUsername(userUpdateRequest.getUsername())) {
                throw new IllegalArgumentException("Username is already taken");
            }
            user.setUsername(userUpdateRequest.getUsername());
        }

        if (userUpdateRequest.getEmail() != null &&
                !userUpdateRequest.getEmail().equals(user.getEmail())) {
            if (userServiceHelper.userExistByEmail(userUpdateRequest.getEmail())) {
                throw new IllegalArgumentException("Email is already taken");
            }
            user.setEmail(userUpdateRequest.getEmail());
        }

        if (userUpdateRequest.getPassword() != null) {
            user.setPassword(passwordEncoder.encode(userUpdateRequest.getPassword()));
        }

        return user.getId();
    }
}
