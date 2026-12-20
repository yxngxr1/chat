package com.ssau.chat.service;

import com.ssau.chat.dto.User.UserCreateRequest;
import com.ssau.chat.service.utils.UserServiceHelper;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

@Slf4j
@Profile("dev & legacy-auth")
@Service
@RequiredArgsConstructor
public class UserInitService {

    private final UserServiceHelper userServiceHelper;
    private final AuthService authService;

    @Value("${chat.demo.username:}")
    private String username;
    @Value("${chat.demo.email:}")
    private String email;
    @Value("${chat.demo.password:}")
    private String password;

    @PostConstruct
    public void initDefaultUser() {
        if (username.isBlank() && email.isBlank() && password.isBlank()) {
            return;
        }
        if (username.isBlank() || email.isBlank() || password.isBlank()) {
            throw new IllegalStateException("Set CHAT_DEMO_USERNAME, CHAT_DEMO_EMAIL and CHAT_DEMO_PASSWORD together");
        }
        if (!userServiceHelper.userExistByUsername(username)) {
            authService.createUser(new UserCreateRequest(username, email, password));
            log.info("Demo user created");
        }
    }
}
