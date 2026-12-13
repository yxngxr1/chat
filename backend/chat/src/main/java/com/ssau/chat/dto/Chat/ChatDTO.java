package com.ssau.chat.dto.Chat;

import com.ssau.chat.entity.enums.ChatType;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import lombok.*;

import java.time.Instant;

import static com.ssau.chat.dto.ApiFormats.UTC_DATE_TIME;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
@Schema(description = "Информация о чате")
public class ChatDTO {
    @NotBlank
    @Schema(description = "Идентификатор чата", example = "1")
    private Long id;

    @NotBlank
    @Schema(description = "Название чата", example = "Общий чат")
    private String name;

    @Schema(types = {"string", "null"}, requiredMode = Schema.RequiredMode.REQUIRED,
            description = "Описание чата", example = "Чат для обсуждения общих вопросов")
    private String description;

    @NotBlank
    @Schema(description = "Создатель чата", example = "1")
    private Long creatorId;

    @NotBlank
    @Schema(description = "Тип чата")
    private ChatType type;

    @Schema(implementation = String.class, format = "date-time", pattern = UTC_DATE_TIME, requiredMode = Schema.RequiredMode.REQUIRED,
            description = "Дата и время создания чата в UTC (Z), до шести знаков дробной части секунды", example = "2025-03-20T14:30:00Z")
    private Instant createdAt;
}
