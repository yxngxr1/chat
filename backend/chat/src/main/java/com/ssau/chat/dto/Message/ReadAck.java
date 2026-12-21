package com.ssau.chat.dto.Message;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

public record ReadAck(@NotNull @Positive Long messageId) {}
