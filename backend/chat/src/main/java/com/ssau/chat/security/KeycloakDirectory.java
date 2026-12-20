package com.ssau.chat.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.ssau.chat.repository.DeletionRepository.Target;
import com.ssau.chat.service.AccountDeletion;
import org.springframework.context.annotation.Profile;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;

@Component
@Profile("!legacy-auth")
public class KeycloakDirectory implements AccountDeletion.Directory {
    private final KeycloakSettings settings;
    private final RestClient client;

    public KeycloakDirectory(KeycloakSettings settings) {
        this.settings = settings;
        var http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(2))
                .followRedirects(HttpClient.Redirect.NEVER).build();
        var factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(Duration.ofSeconds(3));
        client = RestClient.builder().requestFactory(factory).build();
    }

    @Override
    public void remove(Target target) {
        if (!settings.issuer().equals(target.issuer()) || !target.subject().matches("[a-zA-Z0-9_-]+")) {
            throw new IdentityMismatch();
        }
        var metadata = client.get().uri(settings.realmUrl() + "/.well-known/openid-configuration")
                .retrieve().body(JsonNode.class);
        if (metadata == null || !settings.issuer().equals(metadata.path("issuer").asText())) {
            throw new IdentityMismatch();
        }
        var form = new LinkedMultiValueMap<String, String>();
        form.add("grant_type", "client_credentials");
        form.add("scope", "kc-admin-api");
        form.add("client_id", "chat-deletion");
        form.add("client_secret", settings.clientSecret());
        JsonNode result;
        try {
            result = client.post().uri(settings.protocolUrl() + "/token")
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED).body(form).retrieve().body(JsonNode.class);
        } catch (HttpClientErrorException denied) {
            throw new ClientAuthenticationFailed();
        }
        if (result == null || result.path("access_token").asText("").isBlank()) throw new IllegalStateException();
        String bearer = result.get("access_token").asText();
        String url = settings.server() + "/admin/realms/" + settings.realm() + "/users/" + target.subject();
        try {
            var status = client.delete().uri(url).headers(h -> h.setBearerAuth(bearer))
                    .retrieve().toBodilessEntity().getStatusCode();
            if (status.value() == 204) return;
        } catch (HttpClientErrorException.NotFound missing) {
            try {
                client.get().uri(url).headers(h -> h.setBearerAuth(bearer)).retrieve().toBodilessEntity();
            } catch (HttpClientErrorException.NotFound confirmation) {
                var body = confirmation.getResponseBodyAs(JsonNode.class);
                if (body != null && "User not found".equals(body.path("error").asText())) return;
            }
        }
        throw new IllegalStateException("Unconfirmed removal");
    }

    private static final class ClientAuthenticationFailed extends RuntimeException {}
    private static final class IdentityMismatch extends RuntimeException {}
}
