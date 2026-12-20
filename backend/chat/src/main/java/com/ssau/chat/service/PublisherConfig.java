package com.ssau.chat.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ssau.chat.repository.OutboxRepository;
import com.ssau.chat.security.KeycloakSettings;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import redis.clients.jedis.DefaultJedisClientConfig;
import redis.clients.jedis.HostAndPort;
import redis.clients.jedis.JedisPooled;

@Configuration(proxyBeanMethods = false)
@Profile("!legacy-auth")
@ConditionalOnProperty("chat.publisher.host")
class PublisherConfig {
    @Bean
    JedisPooled publisherRedis(@Value("${chat.publisher.host}") String host,
                               @Value("${chat.publisher.password}") String password) {
        return new JedisPooled(new HostAndPort(host, 6379),
                DefaultJedisClientConfig.builder().password(password).timeoutMillis(2000).build());
    }

    @Bean
    OutboxPublisher outboxPublisher(OutboxRepository outbox, ObjectMapper json, ChatTime time, JedisPooled redis,
                                    KeycloakSettings settings, @Value("${chat.publisher.environment}") String environment) {
        return new OutboxPublisher(outbox, json, time, redis, settings.issuer(), environment);
    }
}
