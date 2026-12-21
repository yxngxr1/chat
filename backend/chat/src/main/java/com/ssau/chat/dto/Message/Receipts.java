package com.ssau.chat.dto.Message;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

public record Receipts(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long readPosition,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long unreadCount,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<Participant> participants) {
    public record Participant(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "1") long userId,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long readPosition) {}
}
