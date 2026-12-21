package com.ssau.chat.entity;

import java.util.UUID;

public interface OutboxNotification {
    UUID eventId();
    long chatId();

    record Read(String type, UUID eventId, long chatId, long readPosition) implements OutboxNotification {}
}
