package com.ssau.chat;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

@TestConfiguration
public class FixedTime {
    public static final Instant EXPECTED = Instant.parse("2026-12-13T23:59:59.123456Z");

    @Bean
    @Primary
    Clock fixedClock() {
        return Clock.fixed(Instant.parse("2026-12-13T23:59:59.123456789Z"), ZoneOffset.UTC);
    }
}
