package com.ssau.chat;

import com.ssau.chat.service.UserInitService;
import com.ssau.chat.service.AuthService;
import com.ssau.chat.service.utils.UserServiceHelper;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class DemoProfileTests {
    private final AuthService users = mock(AuthService.class);
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withBean(AuthService.class, () -> users)
            .withBean(UserServiceHelper.class, () -> mock(UserServiceHelper.class))
            .withUserConfiguration(UserInitService.class);

    @Test
    void keycloakConfigurationIsMandatoryOutsideLegacyProfile() {
        new ApplicationContextRunner().withUserConfiguration(com.ssau.chat.security.KeycloakSecurity.class)
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure()).hasStackTraceContaining("chat.keycloak");
                });
    }

    @Test
    void devAloneNeverEnablesLocalUsers() {
        runner.withPropertyValues("spring.profiles.active=dev").run(context ->
                assertThat(context).doesNotHaveBean(UserInitService.class));
    }

    @Test
    void devWithoutCredentialsSkipsCreation() {
        runner.withPropertyValues("spring.profiles.active=dev,legacy-auth").run(context -> {
            assertThat(context).hasSingleBean(UserInitService.class);
            verifyNoInteractions(users);
        });
    }

    @Test
    void incompleteDevConfigurationFailsBeforeWriting() {
        runner.withPropertyValues("spring.profiles.active=dev,legacy-auth", "chat.demo.username=demo").run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).hasRootCauseInstanceOf(IllegalStateException.class);
            verifyNoInteractions(users);
        });
    }
}
