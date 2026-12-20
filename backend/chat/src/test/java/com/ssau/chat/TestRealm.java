package com.ssau.chat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.*;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

final class TestRealm {
    static final String ISSUER = "https://auth.localhost:8443/realms/vtelegramme";
    final HttpServer server;
    final AtomicInteger deletes = new AtomicInteger();
    volatile String discovery = ISSUER;
    volatile int status = 204;
    volatile boolean confirmMissing;
    volatile boolean keysUnavailable;
    volatile RSAKey key = newKey();

    TestRealm() {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException error) {
            throw new IllegalStateException(error);
        }
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            int code = 200;
            Object body;
            if (path.endsWith("/certs")) {
                if (keysUnavailable) code = 503;
                body = Map.of("keys", List.of(key.toPublicJWK().toJSONObject()));
            } else if (path.endsWith("/openid-configuration")) {
                body = Map.of("issuer", discovery);
            } else if (path.endsWith("/token")) {
                body = Map.of("access_token", "test-service-token");
            } else if (path.startsWith("/admin/realms/vtelegramme/users/") &&
                    "Bearer test-service-token".equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
                if ("DELETE".equals(exchange.getRequestMethod())) {
                    deletes.incrementAndGet();
                    code = status;
                } else code = 404;
                body = Map.of("error", confirmMissing ? "User not found" : "Proxy error");
            } else {
                code = 403;
                body = Map.of();
            }
            byte[] data = new ObjectMapper().writeValueAsBytes(body);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(code, code == 204 ? -1 : data.length);
            try (var stream = exchange.getResponseBody()) {
                if (code != 204) stream.write(data);
            }
        });
        server.start();
    }

    String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    static RSAKey newKey() {
        try {
            return new RSAKeyGenerator(2048).keyID(UUID.randomUUID().toString()).generate();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }

    String token(String sub) throws JOSEException {
        return token(sub, claims -> {});
    }

    String token(String sub, Consumer<Map<String, Object>> change) throws JOSEException {
        var now = Instant.now();
        var values = new HashMap<String, Object>();
        values.put("iss", ISSUER);
        values.put("aud", List.of("chat-api", "delivery-api"));
        values.put("sub", sub);
        values.put("exp", Date.from(now.plusSeconds(120)));
        values.put("iat", Date.from(now.minusSeconds(30)));
        values.put("azp", "chat-web");
        values.put("typ", "Bearer");
        values.put("preferred_username", "member");
        values.put("email", "member@example.test");
        values.put("realm_access", Map.of("roles", List.of("chat-user")));
        change.accept(values);
        var claims = new JWTClaimsSet.Builder();
        values.forEach(claims::claim);
        var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(), claims.build());
        jwt.sign(new RSASSASigner(key));
        return jwt.serialize();
    }
}
