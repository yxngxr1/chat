package com.ssau.chat.security;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("chat.keycloak")
public record KeycloakSettings(
        @NotBlank String issuer,
        @NotBlank String server,
        @NotBlank @Pattern(regexp = "[a-zA-Z0-9_-]+") String realm,
        @NotBlank String clientSecret) {

    public String realmUrl() {
        return server + "/realms/" + realm;
    }

    public String protocolUrl() {
        return realmUrl() + "/protocol/openid-connect";
    }

    @Override
    public String toString() {
        return "KeycloakSettings[realm=" + realm + "]";
    }
}
