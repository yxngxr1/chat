package com.ssau.chat.service;

import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

@Component
public record ChatTime(Clock clock) {
    public Instant now() {
        // Match PostgreSQL precision before the same value goes to both JPA and the response.
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
