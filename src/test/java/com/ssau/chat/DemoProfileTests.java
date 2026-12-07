package com.ssau.chat;

import com.ssau.chat.service.UserInitService;
import com.ssau.chat.service.UserService;
import com.ssau.chat.service.utils.UserServiceHelper;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class DemoProfileTests {
    private final UserService users = mock(UserService.class);
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withBean(UserService.class, () -> users)
            .withBean(UserServiceHelper.class, () -> mock(UserServiceHelper.class))
            .withUserConfiguration(UserInitService.class);

    @Test
    void devWithoutCredentialsSkipsCreation() {
        runner.withPropertyValues("spring.profiles.active=dev").run(context -> {
            assertThat(context).hasSingleBean(UserInitService.class);
            verifyNoInteractions(users);
        });
    }

    @Test
    void incompleteDevConfigurationFailsBeforeWriting() {
        runner.withPropertyValues("spring.profiles.active=dev", "chat.demo.username=demo").run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).hasRootCauseInstanceOf(IllegalStateException.class);
            verifyNoInteractions(users);
        });
    }
}
