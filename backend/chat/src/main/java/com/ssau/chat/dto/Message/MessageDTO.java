package com.ssau.chat.dto.Message;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import lombok.*;

import java.time.Instant;

import static com.ssau.chat.dto.ApiFormats.UTC_DATE_TIME;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
@Schema(description = "Представление сообщения в чате, включая ID, чат, отправителя, текст и время отправки")
public class MessageDTO {
    @NotBlank
    @Schema(description = "Идентификатор сообщения", example = "1")
    private Long id;

    @Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "1", description = "Неизменная позиция создания сообщения в чате")
    private long createdPosition;

    @NotBlank
    @Schema(description = "Идентификатор чата, в котором находится сообщение", example = "1")
    private Long chatId;    // ID чата

    @NotBlank
    @Schema(description = "Идентификатор отправителя сообщения", example = "123")
    private Long senderId;  // ID отправителя

    @NotBlank
    @Schema(description = "Текст сообщения", example = "Привет, как дела?")
    private String content; // Текст сообщения

    @Schema(implementation = String.class, format = "date-time", pattern = UTC_DATE_TIME, requiredMode = Schema.RequiredMode.REQUIRED,
            description = "Дата и время отправки сообщения в UTC (Z), до шести знаков дробной части секунды", example = "2025-03-20T14:30:00Z")
    private Instant sentAt; // Время отправки

    @Schema(implementation = String.class, format = "date-time", pattern = UTC_DATE_TIME, requiredMode = Schema.RequiredMode.REQUIRED,
            types = {"string", "null"}, description = "Дата и время изменения сообщения в UTC (Z), до шести знаков дробной части секунды", example = "2025-03-20T14:30:00Z")
    private Instant updateAt; // Время последнего изменения
}

