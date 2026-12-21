package com.ssau.chat.entity;

import java.time.Instant;
import java.util.UUID;

/** Capture values before the managed entity changes again or is removed. */
public record MessageEvent(Notification notification, Instant recordedAt, Snapshot snapshot) {
    public record Notification(String type, UUID eventId, long chatId, long messageId, long position, long version) implements OutboxNotification {}

    public record Snapshot(long userId, String content, Instant sentAt, Instant updatedAt, long createdPosition) {}

    public static MessageEvent saved(MessageEntity message, long position, Instant now) {
        var type = message.getVersion() == 1 ? "message.created" : "message.updated";
        var snapshot = new Snapshot(message.getSender().getId(), message.getContent(), message.getSentAt(),
                message.getUpdatedAt(), message.getCreatedPosition());
        return new MessageEvent(notification(type, message, position, message.getVersion()), now, snapshot);
    }

    public static MessageEvent deleted(MessageEntity message, long position, Instant now) {
        return new MessageEvent(notification("message.deleted", message, position, message.getVersion() + 1), now, null);
    }

    private static Notification notification(String type, MessageEntity message, long position, long version) {
        return new Notification(type, UUID.randomUUID(), message.getChat().getId(), message.getId(), position, version);
    }
}
